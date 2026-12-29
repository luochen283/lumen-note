package dev.lumen.note.core.data

import android.content.ContentResolver
import android.net.Uri
import androidx.room.withTransaction
import dev.lumen.note.core.model.BoxColors
import dev.lumen.note.core.model.CaptureState
import dev.lumen.note.core.model.Ids
import dev.lumen.note.core.model.ItemKind
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.time.Instant

/**
 * 2.0 · B1：备份导入引擎（四阶段：A 读取校验 → B 预演 → C 分批写入 → D 收尾）。
 *
 * 这是**纯逻辑 + Room** 的一层，不碰 UI / SAF。SettingsViewModel 的调用顺序：
 *
 * ```
 * val text = resolver.openInputStream(uri)!!.bufferedReader(Charsets.UTF_8).use { it.readText() }
 * val preview = importService.preview(text)                    // A + B（只读，不写库）
 * if (preview.canImport) importService.confirm(preview, uri.toString(), now)   // C + D
 * val job = importService.findResumable()                       // 启动时查有没有 RUNNING 的作业
 * importService.resume(job.id, text, now)                       // 断点续作
 * importService.abandon(job.id)                                 // 放弃并清理（删 import_jobs 行）
 * importService.cancel(job.id)                                  // 取消（置 ABANDONED，留审计行）
 * ```
 *
 * 三件事要特别读：
 *
 * 1. **A 阶段只读不写库**：`preview()` 不发任何 insert/update，所有恶意输入都在这里被拒。
 * 2. **认的是 `sha256` 不是 `counts`**：篡改 payload 一个字节 → sha256 过不了 → 整份拒绝。
 * 3. **冲突默认 SKIP**：同 id 的行已存在时跳过（不覆盖）。`categories.name` 是 UNIQUE：
 *    payload 的盒子 name 与库里另一个 id 的盒子撞名时**不 ABORT**——跳过该盒子并记原因；
 *    引用它的 item 的 `categoryId` 置 null（变成未分类），item 照常入库。见
 *    [buildPreview] 里对 `nameConflictedCategoryIds` 的处理与注释。
 */

/** 导入验证的硬上限（自定，合理即可；都是防「一把把内存吃光」的闸）。 */
object BackupImportLimits {
    /** 整份文本上限：32 MiB（超过直接拒，连 JSON 都不解）。 */
    const val MAX_DOCUMENT_CHARS = 32 * 1024 * 1024

    /** JSON 嵌套深度上限（`[[[]]]` 这种恶意深嵌套，先数深度再 parse，来不及栈溢出）。 */
    const val MAX_JSON_DEPTH = 32

    /** 每批事务 200 条，提交后写一行 import_batches checkpoint。 */
    const val BATCH_SIZE = 200

    const val MAX_ID_CHARS = 64
    const val MAX_TITLE_CHARS = 1_000
    const val MAX_BODY_CHARS = 1_048_576
    const val MAX_URL_CHARS = 2_048
    const val MAX_EXCERPT_CHARS = 2_000
    const val MAX_FIELD_CHARS = 1_000
    const val MAX_NAME_CHARS = 30
    const val MAX_PATTERN_CHARS = 200
}

/** 冲突策略。2.0 默认（也是唯一实现）[SKIP]：同 id 的已存在行 → 跳过，不覆盖。 */
enum class ImportConflictStrategy { SKIP, OVERWRITE }

/** B 阶段：预演结果。**不写库**。`canImport == false` 时 [fatal] / [reasons] 说明原因。 */
class ImportPreview internal constructor(
    val schema: Int,
    val exportedAt: String,
    val sha256: String,
    /** 这份文件一共多少行（categories + classifierRules + items）。 */
    val total: Int,
    val added: Int,
    val overwritten: Int,
    val skipped: Int,
    val rejected: Int,
    val reasons: List<String>,
    /** 整份文件级拒收原因（schema 不对、sha 不过、深嵌套…）；null 表示没有。 */
    val fatal: String?,
    val conflictStrategy: ImportConflictStrategy,
    /** 2.0 回收站检测：payload 里 deletedAt 非空（来自回收站）的条目数；导入后仍留在回收站，不进时光流。 */
    val trashIncoming: Int = 0,
    /** 2.0 回收站检测：与当前库回收站中的条目 id 冲突、被跳过的条数。 */
    val trashConflicts: Int = 0,
    internal val plan: ImportPlan? = null,
    internal val fileSha256: String = "",
    internal val document: ExportDocument? = null,
) {
    /** 只有预演通过（无 fatal、无 rejected 行）才能 confirm。 */
    val canImport: Boolean get() = fatal == null && rejected == 0 && plan != null
}

/** C + D 的返回：一次 confirm / resume 的结果。 */
data class ImportOutcome(
    val ok: Boolean,
    val jobId: String?,
    val status: String?,
    val inserted: Int,
    val skipped: Int = 0,
    val message: String? = null,
)

/** 写入顺序：categories → classifierRules → items（先父表后子表，FK 才不会炸）。 */
internal sealed interface ImportStep {
    data class Category(val value: ExportCategory) : ImportStep
    data class Rule(val value: ExportRule) : ImportStep
    data class Item(val value: ExportItem) : ImportStep
}

/** 预演得到的执行计划：steps 的顺序就是写入顺序（也是 resume 的 done 游标口径）。 */
internal data class ImportPlan(
    val document: ExportDocument,
    val steps: List<ImportStep>,
    val added: Int,
    val skipped: Int,
)

private class ImportReject(message: String) : Exception(message)

private val strictImportJson = Json { ignoreUnknownKeys = false }

private val ALLOWED_KINDS: Set<String> = ItemKind.entries.map { it.name }.toSet()
private val ALLOWED_CAPTURE_STATES: Set<String> = CaptureState.entries.map { it.name }.toSet()
private val ALLOWED_MATCHERS: Set<String> = setOf("HOST_SUFFIX", "KEYWORD", "URL_CONTAINS")
private val SNAPSHOT_FILE_REGEX = Regex("^[0-9a-f-]{36}\\.(html|md)$")
private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")

/**
 * 导入引擎。无状态（除了 db），`suspend` 方法在调用方线程跑，调用方放 Dispatchers.IO。
 */
class BackupImportService(private val db: ShiguangDatabase) {

    // ------------------------------------------------------------ A + B 预演（只读）

    /**
     * A 读取校验 → B 预演。**只读不写库**。
     *
     * 任何恶意输入（schema 1、深嵌套、超长字段、类型错、`../` snapshotFile、重复 key）
     * 都在这里被挡住：整份级问题放 [ImportPreview.fatal]，行级问题计入 rejected + reasons。
     */
    suspend fun preview(text: String): ImportPreview {
        val document = try {
            readDocument(text)
        } catch (e: ImportReject) {
            return fatalPreview(e.message ?: "导入文件不合法")
        } catch (e: Exception) {
            return fatalPreview("导入文件无法解析：${brief(e)}")
        }
        return buildPreview(document, ExportJson.sha256Hex(text))
    }

    private fun fatalPreview(message: String): ImportPreview = ImportPreview(
        schema = 0,
        exportedAt = "",
        sha256 = "",
        total = 0,
        added = 0,
        overwritten = 0,
        skipped = 0,
        rejected = 0,
        reasons = listOf(message),
        fatal = message,
        conflictStrategy = ImportConflictStrategy.SKIP,
    )

    // ------------------------------------------------------------ B 确认 → C 分批 → D 收尾

    /**
     * 用户确认预演结果后调用：落 import_jobs 一行 → 每 200 条一个事务 → 收尾写 DONE。
     *
     * `preview.canImport == false` 时**一行都不写**（返回 ok=false）。`uri` 是 SAF 的
     * `content://…`，只当字符串存，不拿它拼路径。
     */
    suspend fun confirm(
        preview: ImportPreview,
        uri: String,
        now: Long = System.currentTimeMillis(),
    ): ImportOutcome {
        val plan = preview.plan
        if (!preview.canImport || plan == null) {
            return ImportOutcome(
                ok = false,
                jobId = null,
                status = ImportJobStatus.FAILED,
                inserted = 0,
                message = preview.fatal ?: "预演未通过：有 ${preview.rejected} 条被拒绝",
            )
        }
        val jobId = Ids.newItemId()
        val job = ImportJobEntity(
            id = jobId,
            uri = uri,
            sha256 = preview.fileSha256,
            schema = ExportJson.SCHEMA_VERSION,
            total = plan.steps.size,
            done = 0,
            status = ImportJobStatus.RUNNING,
            createdAt = now,
            updatedAt = now,
        )
        db.importJobDao().upsert(job)
        return runJob(job, plan, now)
    }

    // ------------------------------------------------------------ 断点续作

    /** 启动时调用：有没有还没收尾（RUNNING）的作业。null = 没有。 */
    suspend fun findResumable(): ImportJobEntity? =
        db.importJobDao().latestWithStatus(ImportJobStatus.RUNNING)

    /**
     * 断点续作：从 `import_jobs.done` 继续，**跳过已提交的前 done 行，不重复**。
     *
     * 先验 `job.sha256` 与这次读到的文本是否一致（防「同一个 uri 换了文件」）；
     * 再用同一份文本重建计划（`steps` 是「全量有效行」的确定性顺序，与已写多少无关），
     * 从 `done` 下标继续，每 200 条一个事务。
     */
    suspend fun resume(
        jobId: String,
        text: String,
        now: Long = System.currentTimeMillis(),
    ): ImportOutcome {
        val job = db.importJobDao().find(jobId)
            ?: return ImportOutcome(false, jobId, null, 0, message = "找不到导入作业")
        if (job.status != ImportJobStatus.RUNNING) {
            return ImportOutcome(false, jobId, job.status, 0, message = "导入作业不在 RUNNING 状态（${job.status}）")
        }
        if (ExportJson.sha256Hex(text) != job.sha256) {
            db.importJobDao().updateStatus(jobId, ImportJobStatus.FAILED, now)
            return ImportOutcome(false, jobId, ImportJobStatus.FAILED, 0, message = "文件已变化：sha256 与作业记录不一致")
        }
        val document = try {
            readDocument(text)
        } catch (e: ImportReject) {
            db.importJobDao().updateStatus(jobId, ImportJobStatus.FAILED, now)
            return ImportOutcome(false, jobId, ImportJobStatus.FAILED, 0, message = e.message)
        }
        val refreshed = buildPreview(document, job.sha256)
        val plan = refreshed.plan
        if (plan == null || refreshed.fatal != null) {
            db.importJobDao().updateStatus(jobId, ImportJobStatus.FAILED, now)
            return ImportOutcome(false, jobId, ImportJobStatus.FAILED, 0, message = refreshed.fatal ?: "续作校验失败")
        }
        if (job.total != plan.steps.size) {
            db.importJobDao().updateStatus(jobId, ImportJobStatus.FAILED, now)
            return ImportOutcome(false, jobId, ImportJobStatus.FAILED, 0, message = "作业 total 与文件不符（${job.total} ≠ ${plan.steps.size}）")
        }
        return runJob(job, plan, now)
    }

    /** 取消：置 ABANDONED（保留审计行）。 */
    suspend fun cancel(jobId: String, now: Long = System.currentTimeMillis()): Boolean =
        db.importJobDao().updateStatus(jobId, ImportJobStatus.ABANDONED, now) > 0

    /** 放弃并清理：删 import_jobs 行（import_batches 由 FK CASCADE 跟着走）。 */
    suspend fun abandon(jobId: String): Boolean = db.importJobDao().delete(jobId) > 0

    // ------------------------------------------------------------ C 写批 + D 收尾

    private suspend fun runJob(job: ImportJobEntity, plan: ImportPlan, now: Long): ImportOutcome {
        var cursor = job.done.coerceIn(0, plan.steps.size)
        var inserted = 0
        var skipped = 0
        try {
            val existingBatches = db.importBatchDao().allFor(job.id)
            var batchIndex = existingBatches.maxOfOrNull { it.batchIndex }?.plus(1)
                ?: (job.done / BackupImportLimits.BATCH_SIZE)
            while (cursor < plan.steps.size) {
                val end = minOf(cursor + BackupImportLimits.BATCH_SIZE, plan.steps.size)
                var batchInserted = 0
                var batchSkipped = 0
                db.withTransaction {
                    for (k in cursor until end) {
                        if (applyStep(plan.steps[k])) batchInserted++ else batchSkipped++
                    }
                    // 提交后写 import_batches 一行 + 更新 import_jobs.done（同一个事务，原子）。
                    db.importBatchDao().insert(
                        ImportBatchEntity(
                            jobId = job.id,
                            batchIndex = batchIndex,
                            rowCount = end - cursor,
                            committedAt = now,
                        )
                    )
                    db.importJobDao().updateProgress(job.id, end, now)
                }
                inserted += batchInserted
                skipped += batchSkipped
                cursor = end
                batchIndex++
            }
            // D 收尾：比对 counts 与实际行数。
            val mismatch = verifyCounts(plan.document)
            if (mismatch != null) {
                db.importJobDao().updateStatus(job.id, ImportJobStatus.FAILED, now)
                return ImportOutcome(false, job.id, ImportJobStatus.FAILED, inserted, skipped, mismatch)
            }
            db.importJobDao().updateStatus(job.id, ImportJobStatus.DONE, now)
            return ImportOutcome(true, job.id, ImportJobStatus.DONE, inserted, skipped)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching { db.importJobDao().updateStatus(job.id, ImportJobStatus.FAILED, now) }
            return ImportOutcome(false, job.id, ImportJobStatus.FAILED, inserted, skipped, brief(e))
        }
    }

    /**
     * 写一行（幂等）：id 已存在 → 跳过（默认 SKIP）；name 撞名 → 跳过（不 ABORT）。
     *
     * 返回 true = 这一行确实插进去了。事务由 [runJob] 的 `withTransaction` 包着。
     */
    internal suspend fun applyStep(step: ImportStep): Boolean = when (step) {
        is ImportStep.Category -> {
            val c = step.value
            if (db.categoryDao().find(c.id) != null) {
                false
            } else if (db.categoryDao().countByName(c.name) > 0) {
                // UNIQUE(name) 撞了不能 ABORT：跳过该盒子（预览里已把引用它的 item categoryId 置 null）。
                false
            } else {
                db.categoryDao().insert(
                    CategoryEntity(
                        id = c.id,
                        name = c.name,
                        colorKey = c.colorKey,
                        sortOrder = c.sortOrder,
                        createdAt = c.createdAt,
                    )
                )
                true
            }
        }
        is ImportStep.Rule -> {
            val r = step.value
            if (db.classifierRuleDao().find(r.id) != null) {
                false
            } else {
                db.classifierRuleDao().insert(
                    ClassifierRuleEntity(
                        id = r.id,
                        matcher = r.matcher,
                        pattern = r.pattern,
                        categoryId = r.categoryId,
                        priority = r.priority,
                        enabled = r.enabled,
                        createdAt = r.createdAt,
                    )
                )
                true
            }
        }
        is ImportStep.Item -> {
            val i = step.value
            if (db.itemDao().find(i.id) != null) {
                false
            } else {
                db.itemDao().insert(i.toItemEntity())
                true
            }
        }
    }

    /** D：counts 与 payload 实际行数对账。返回 null = 对得上；非 null = 失败原因。 */
    private fun verifyCounts(document: ExportDocument): String? {
        val actual = document.payload.toCounts()
        if (actual != document.counts) {
            return "收尾比对失败：counts 与 payload 实际行数不一致（counts=${document.counts}，payload=$actual）"
        }
        return null
    }

    // ------------------------------------------------------------ buildPreview

    private suspend fun buildPreview(document: ExportDocument, fileSha256: String): ImportPreview {
        val payload = document.payload
        val reasons = mutableListOf<String>()
        var rejected = 0

        // 1) 单行字段校验（类型/长度/枚举/控制字符/snapshotFile 正则）
        val validCategories = ArrayList<ExportCategory>()
        payload.categories.forEachIndexed { i, c ->
            val errs = validateCategory(c)
            if (errs.isEmpty()) validCategories += c else {
                rejected++
                reasons += "categories[$i]（${c.id.take(20)}）：${errs.joinToString("；")}"
            }
        }
        val validRules = ArrayList<ExportRule>()
        payload.classifierRules.forEachIndexed { i, r ->
            val errs = validateRule(r)
            if (errs.isEmpty()) validRules += r else {
                rejected++
                reasons += "classifierRules[$i]（${r.id.take(20)}）：${errs.joinToString("；")}"
            }
        }
        val validItems = ArrayList<ExportItem>()
        payload.items.forEachIndexed { i, item ->
            val errs = validateItem(item)
            if (errs.isEmpty()) validItems += item else {
                rejected++
                reasons += "items[$i]（${item.id.take(20)}）：${errs.joinToString("；")}"
            }
        }

        // 2) 读现库的 id/name 快照（只读）
        val existingCategories = db.categoryDao().all()
        val existingCategoryIds = existingCategories.mapTo(HashSet()) { it.id }
        val existingCategoryNames = existingCategories.mapTo(HashSet()) { it.name }
        val existingRuleIds = db.classifierRuleDao().all().mapTo(HashSet()) { it.id }
        val existingItems = db.itemDao().allForExport(Int.MAX_VALUE)
        val existingItemIds = existingItems.mapTo(HashSet()) { it.id }
        val existingTrashedIds = existingItems.filter { it.deletedAt != null }.mapTo(HashSet()) { it.id }

        val usableCategoryIds = HashSet(existingCategoryIds)
        val nameConflictedCategoryIds = HashSet<String>()
        val steps = ArrayList<ImportStep>()
        var added = 0
        var skipped = 0
        var trashIncoming = 0
        var trashConflicts = 0

        // 3) categories：id 冲突 SKIP；name 冲突（UNIQUE）→ 跳过该盒子 + 记原因。
        val seenCategoryIds = HashSet<String>()
        val seenCategoryNames = HashSet<String>()
        validCategories.forEachIndexed { i, c ->
            if (!seenCategoryIds.add(c.id)) {
                rejected++
                reasons += "categories[$i]：payload 内 id 重复（${c.id}）"
                return@forEachIndexed
            }
            if (c.id in existingCategoryIds) {
                steps += ImportStep.Category(c)
                skipped++
                reasons += "categories[$i]：id 已存在，跳过（${c.id}）"
                return@forEachIndexed
            }
            if (c.name in existingCategoryNames || c.name in seenCategoryNames) {
                // 到这里绝不 ABORT：跳过这个盒子；引用它的 item 在下面被置 categoryId=null。
                steps += ImportStep.Category(c)
                skipped++
                nameConflictedCategoryIds += c.id
                reasons += "categories[$i]：name「${c.name}」与已有盒子重名，跳过该盒子（引用它的条目 categoryId 置 null）"
                return@forEachIndexed
            }
            seenCategoryNames += c.name
            usableCategoryIds += c.id
            steps += ImportStep.Category(c)
            added++
        }

        // 4) classifierRules：外键 categoryId 必须在 usable categories 里。
        val seenRuleIds = HashSet<String>()
        validRules.forEachIndexed { i, r ->
            if (!seenRuleIds.add(r.id)) {
                rejected++
                reasons += "classifierRules[$i]：payload 内 id 重复（${r.id}）"
                return@forEachIndexed
            }
            if (r.id in existingRuleIds) {
                steps += ImportStep.Rule(r)
                skipped++
                reasons += "classifierRules[$i]：id 已存在，跳过（${r.id}）"
                return@forEachIndexed
            }
            if (r.categoryId !in usableCategoryIds) {
                rejected++
                reasons += "classifierRules[$i]：categoryId「${r.categoryId}」不存在（外键完整性）"
                return@forEachIndexed
            }
            steps += ImportStep.Rule(r)
            added++
        }

        // 5) items：外键 categoryId 必须在 usable categories 里；指向被跳过的重名盒子 → 置 null。
        val seenItemIds = HashSet<String>()
        validItems.forEachIndexed { i, item ->
            if (!seenItemIds.add(item.id)) {
                rejected++
                reasons += "items[$i]：payload 内 id 重复（${item.id}）"
                return@forEachIndexed
            }
            var value = item
            if (item.deletedAt != null) trashIncoming++
            val cid = item.categoryId
            if (cid != null && cid !in usableCategoryIds) {
                if (cid in nameConflictedCategoryIds) {
                    value = item.copy(categoryId = null)
                    reasons += "items[$i]：categoryId 指向被跳过的重名盒子，已置 null（未分类）"
                } else {
                    rejected++
                    reasons += "items[$i]：categoryId「$cid」不存在（外键完整性）"
                    return@forEachIndexed
                }
            }
            if (value.id in existingItemIds) {
                steps += ImportStep.Item(value)
                skipped++
                if (value.id in existingTrashedIds) {
                    // 回收站里的同 id 行同样算冲突（SKIP），但必须说清楚它是在回收站里，
                    // 否则用户会以为是时光流里的重复。
                    trashConflicts++
                    reasons += "items[$i]：id 在回收站中已存在，跳过（${value.id}）"
                } else {
                    reasons += "items[$i]：id 已存在，跳过（${value.id}）"
                }
                return@forEachIndexed
            }
            steps += ImportStep.Item(value)
            added++
        }

        val total = payload.categories.size + payload.classifierRules.size + payload.items.size
        return ImportPreview(
            schema = document.schema,
            exportedAt = document.exportedAt,
            sha256 = document.sha256,
            total = total,
            added = added,
            overwritten = 0,
            skipped = skipped,
            rejected = rejected,
            reasons = reasons,
            fatal = null,
            conflictStrategy = ImportConflictStrategy.SKIP,
            trashIncoming = trashIncoming,
            trashConflicts = trashConflicts,
            plan = ImportPlan(document, steps, added, skipped),
            fileSha256 = fileSha256,
            document = document,
        )
    }
}

// ---------------------------------------------------------------- A 读取校验（纯函数）

private fun brief(e: Throwable): String = (e.message ?: e.javaClass.simpleName).take(300)

/** A：文本大小 → 深度 → 重复 key → JSON 语法 → schema → 字段白名单/类型 → sha256 → counts。 */
private fun readDocument(text: String): ExportDocument {
    if (text.length > BackupImportLimits.MAX_DOCUMENT_CHARS) {
        throw ImportReject("文件太大：${text.length} 字符，超过上限 ${BackupImportLimits.MAX_DOCUMENT_CHARS} 字符")
    }
    val depth = maxJsonDepth(text)
    if (depth > BackupImportLimits.MAX_JSON_DEPTH) {
        throw ImportReject("JSON 嵌套过深：深度 $depth 超过上限 ${BackupImportLimits.MAX_JSON_DEPTH}")
    }
    val duplicate = try {
        findDuplicateJsonKey(text)
    } catch (_: Exception) {
        null
    }
    if (duplicate != null) throw ImportReject("重复的 JSON key：\"$duplicate\"")

    val root: Any? = try {
        Json.parseToJsonElement(text)
    } catch (e: Exception) {
        throw ImportReject("不是合法的 JSON：${brief(e)}")
    }
    if (root !is JsonObject) throw ImportReject("顶层必须是 JSON 对象")
    val schemaPrimitive = root["schema"] as? JsonPrimitive
    val schema = schemaPrimitive?.intOrNull ?: throw ImportReject("缺少合法的 schema 字段")
    if (schema == 1) throw ImportReject("这是旧版 schema 1 的备份；2.0 只支持 schema 2，请用当前版本重新导出")
    if (schema != ExportJson.SCHEMA_VERSION) {
        throw ImportReject("不支持的 schema：$schema（只支持 ${ExportJson.SCHEMA_VERSION}）")
    }

    // 字段白名单：ignoreUnknownKeys = false（strictImportJson）→ 多一个未知字段就拒。
    val document: ExportDocument = try {
        strictImportJson.decodeFromString(ExportDocument.serializer(), text)
    } catch (e: SerializationException) {
        throw ImportReject("字段校验失败：${brief(e)}")
    } catch (e: Exception) {
        throw ImportReject("字段校验失败：${brief(e)}")
    }
    if (document.app.name != ExportJson.APP_NAME) {
        throw ImportReject("app.name 必须是「${ExportJson.APP_NAME}」，实际是「${document.app.name.take(40)}」")
    }
    if (document.app.version.length > BackupImportLimits.MAX_ID_CHARS) throw ImportReject("app.version 超长")
    try {
        Instant.parse(document.exportedAt)
    } catch (_: Exception) {
        throw ImportReject("exportedAt 不是合法的 ISO-8601 UTC 时间：${document.exportedAt.take(40)}")
    }
    if (!SHA256_HEX_REGEX.matches(document.sha256)) throw ImportReject("sha256 字段不是 64 位小写 hex")
    val computed = ExportJson.payloadSha256(document.payload)
    if (document.sha256 != computed) {
        throw ImportReject("sha256 校验失败：payload 与 checksum 不一致（文件被改动或损坏）")
    }
    val actual = document.payload.toCounts()
    if (actual != document.counts) {
        throw ImportReject("counts 与实际行数不一致：counts=${document.counts}，payload=$actual")
    }
    return document
}

private fun isIllegalControl(ch: Char): Boolean =
    (ch < ' ' && ch != '\n' && ch != '\t' && ch != '\r') || ch == '\u007F'

private fun checkText(field: String, value: String?, max: Int, allowEmpty: Boolean = true): String? {
    if (value == null) return null
    if (value.length > max) return "$field 超长（${value.length} > $max）"
    if (!allowEmpty && value.isEmpty()) return "$field 不能为空"
    if (value.any(::isIllegalControl)) return "$field 含控制字符"
    return null
}

private fun validateCategory(c: ExportCategory): List<String> {
    val out = ArrayList<String>()
    checkText("id", c.id, BackupImportLimits.MAX_ID_CHARS, allowEmpty = false)?.let { out += it }
    checkText("name", c.name, BackupImportLimits.MAX_NAME_CHARS, allowEmpty = false)?.let { out += it }
    if (c.name.isBlank()) out += "name 不能为空白"
    if (c.colorKey !in BoxColors.KEYS) out += "colorKey 不在 8 色白名单内：${c.colorKey.take(20)}"
    if (c.createdAt < 0) out += "createdAt 不能为负"
    return out
}

private fun validateRule(r: ExportRule): List<String> {
    val out = ArrayList<String>()
    checkText("id", r.id, BackupImportLimits.MAX_ID_CHARS, allowEmpty = false)?.let { out += it }
    if (r.matcher !in ALLOWED_MATCHERS) out += "matcher 不在枚举内（HOST_SUFFIX/KEYWORD/URL_CONTAINS）：${r.matcher.take(20)}"
    checkText("pattern", r.pattern, BackupImportLimits.MAX_PATTERN_CHARS, allowEmpty = false)?.let { out += it }
    checkText("categoryId", r.categoryId, BackupImportLimits.MAX_ID_CHARS, allowEmpty = false)?.let { out += it }
    if (r.priority < 0) out += "priority 不能为负"
    if (r.createdAt < 0) out += "createdAt 不能为负"
    return out
}

private fun validateItem(item: ExportItem): List<String> {
    val out = ArrayList<String>()
    checkText("id", item.id, BackupImportLimits.MAX_ID_CHARS, allowEmpty = false)?.let { out += it }
    if (item.kind !in ALLOWED_KINDS) out += "kind 不在枚举内（NOTE/WEB/RSS）：${item.kind.take(20)}"
    checkText("title", item.title, BackupImportLimits.MAX_TITLE_CHARS)?.let { out += it }
    checkText("body", item.body, BackupImportLimits.MAX_BODY_CHARS)?.let { out += it }
    checkText("url", item.url, BackupImportLimits.MAX_URL_CHARS)?.let { out += it }
    checkText("siteName", item.siteName, BackupImportLimits.MAX_FIELD_CHARS)?.let { out += it }
    checkText("excerpt", item.excerpt, BackupImportLimits.MAX_EXCERPT_CHARS)?.let { out += it }
    if (item.snapshotFile != null && !SNAPSHOT_FILE_REGEX.matches(item.snapshotFile)) {
        out += "snapshotFile 非法（只允许 ^[0-9a-f-]{36}\\.(html|md)$）：${item.snapshotFile.take(40)}"
    }
    if (item.snapshotSha256 != null && !SHA256_HEX_REGEX.matches(item.snapshotSha256)) {
        out += "snapshotSha256 必须是 64 位小写 hex"
    }
    if (item.captureState !in ALLOWED_CAPTURE_STATES) out += "captureState 不在枚举内：${item.captureState.take(20)}"
    checkText("errorCode", item.errorCode, 100)?.let { out += it }
    checkText("errorMessage", item.errorMessage, BackupImportLimits.MAX_FIELD_CHARS)?.let { out += it }
    checkText("categoryId", item.categoryId, BackupImportLimits.MAX_ID_CHARS)?.let { out += it }
    checkText("sourceApp", item.sourceApp, BackupImportLimits.MAX_FIELD_CHARS)?.let { out += it }
    checkText("traceId", item.traceId, BackupImportLimits.MAX_ID_CHARS)?.let { out += it }
    if (item.createdAt < 0) out += "createdAt 不能为负"
    if (item.updatedAt < 0) out += "updatedAt 不能为负"
    if (item.deletedAt != null && item.deletedAt < 0) out += "deletedAt 不能为负"
    if (item.capturedAt != null && item.capturedAt < 0) out += "capturedAt 不能为负"
    if (item.publishedAt != null && item.publishedAt < 0) out += "publishedAt 不能为负"
    return out
}

// ---------------------------------------------------------------- JSON 原文扫描（深度 / 重复 key）

/** 数 JSON 的括号嵌套深度（跳过字符串里的括号）。先数深度再 parse，恶意深嵌套不会把栈打爆。 */
internal fun maxJsonDepth(text: String): Int {
    var depth = 0
    var max = 0
    var inString = false
    var escaped = false
    for (ch in text) {
        if (inString) {
            when {
                escaped -> escaped = false
                ch == '\\' -> escaped = true
                ch == '"' -> inString = false
            }
        } else {
            when (ch) {
                '"' -> inString = true
                '{', '[' -> {
                    depth++
                    if (depth > max) max = depth
                }
                '}', ']' -> if (depth > 0) depth--
            }
        }
    }
    return max
}

/**
 * 重复 key detector：kotlinx.serialization 默认对重复 key 不报（后一个覆盖前一个），
 * 所以自己扫原始文本：每个对象内记录出现过的 key（转义的也算同一个），重复即返 key 名。
 */
internal fun findDuplicateJsonKey(text: String): String? = DuplicateKeyScanner(text).scan()

private class DuplicateKeyScanner(private val s: String) {
    private var i = 0
    private var found: String? = null

    fun scan(): String? {
        skipWs()
        if (i < s.length) value()
        return found
    }

    private fun skipWs() {
        while (i < s.length && s[i].isWhitespace()) i++
    }

    private fun value() {
        skipWs()
        if (i >= s.length) return
        when (s[i]) {
            '{' -> objectValue()
            '[' -> arrayValue()
            '"' -> readString()
            else -> skipScalar()
        }
    }

    private fun objectValue() {
        i++ // {
        skipWs()
        if (i < s.length && s[i] == '}') { i++; return }
        val keys = HashSet<String>()
        while (i < s.length) {
            skipWs()
            if (i >= s.length || s[i] != '"') return
            val key = readString()
            if (found == null && !keys.add(key)) found = key
            skipWs()
            if (i < s.length && s[i] == ':') i++ else return
            value()
            skipWs()
            if (i < s.length && s[i] == ',') { i++; continue }
            if (i < s.length && s[i] == '}') { i++; return }
            return
        }
    }

    private fun arrayValue() {
        i++ // [
        skipWs()
        if (i < s.length && s[i] == ']') { i++; return }
        while (i < s.length) {
            value()
            skipWs()
            if (i < s.length && s[i] == ',') { i++; continue }
            if (i < s.length && s[i] == ']') { i++; return }
            return
        }
    }

    private fun readString(): String {
        val sb = StringBuilder()
        i++ // opening quote
        while (i < s.length) {
            val c = s[i++]
            when {
                c == '"' -> return sb.toString()
                c == '\\' && i < s.length -> {
                    val e = s[i++]
                    when (e) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'r' -> sb.append('\r')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'u' -> if (i + 4 <= s.length) {
                            sb.append(s.substring(i, i + 4).toInt(16).toChar())
                            i += 4
                        }
                        else -> sb.append(e)
                    }
                }
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun skipScalar() {
        while (i < s.length) {
            val c = s[i]
            if (c.isWhitespace() || c == ',' || c == '}' || c == ']') return
            i++
        }
    }
}

// ---------------------------------------------------------------- 读文件文本（SAF）

/**
 * 从 SAF 给的 Uri 读整份文本（SettingsViewModel 在 Dispatchers.IO 上调）。
 *
 * 读到 `MAX_DOCUMENT_CHARS + 1` 就停：多出来的那一个字符会让 [BackupImportService.preview]
 * 直接报「文件太大」，而不是先把几百 MB 的东西全读进内存。
 */
fun readBackupText(resolver: ContentResolver, uri: Uri): String {
    val input = resolver.openInputStream(uri) ?: error("这个位置读不出内容")
    input.use { stream ->
        val reader = stream.reader(Charsets.UTF_8)
        val sb = StringBuilder()
        val buf = CharArray(8192)
        while (true) {
            val n = reader.read(buf)
            if (n < 0) break
            sb.append(buf, 0, n)
            if (sb.length > BackupImportLimits.MAX_DOCUMENT_CHARS) break
        }
        return sb.toString()
    }
}

// ---------------------------------------------------------------- Export -> Entity 的逆变换

internal fun ExportCategory.toCategoryEntity(): CategoryEntity = CategoryEntity(
    id = id,
    name = name,
    colorKey = colorKey,
    sortOrder = sortOrder,
    createdAt = createdAt,
)

internal fun ExportRule.toClassifierRuleEntity(): ClassifierRuleEntity = ClassifierRuleEntity(
    id = id,
    matcher = matcher,
    pattern = pattern,
    categoryId = categoryId,
    priority = priority,
    enabled = enabled,
    createdAt = createdAt,
)

internal fun ExportItem.toItemEntity(): ItemEntity = ItemEntity(
    id = id,
    kind = kind,
    title = title,
    body = body,
    url = url,
    siteName = siteName,
    excerpt = excerpt,
    snapshotFile = snapshotFile,
    snapshotSha256 = snapshotSha256,
    captureState = captureState,
    errorCode = errorCode,
    errorMessage = errorMessage,
    categoryId = categoryId,
    pinned = pinned,
    archived = archived,
    deletedAt = deletedAt,
    createdAt = createdAt,
    updatedAt = updatedAt,
    capturedAt = capturedAt,
    publishedAt = publishedAt,
    sourceApp = sourceApp,
    traceId = traceId,
)
