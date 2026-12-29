package dev.lumen.note

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.lumen.note.core.data.BackupImportLimits
import dev.lumen.note.core.data.BackupImportService
import dev.lumen.note.core.data.CategoryEntity
import dev.lumen.note.core.data.ClassifierRuleEntity
import dev.lumen.note.core.data.ExportCategory
import dev.lumen.note.core.data.ExportDocument
import dev.lumen.note.core.data.ExportItem
import dev.lumen.note.core.data.ExportJson
import dev.lumen.note.core.data.ExportPayload
import dev.lumen.note.core.data.ExportRule
import dev.lumen.note.core.data.ExportService
import dev.lumen.note.core.data.ImportJobEntity
import dev.lumen.note.core.data.ImportJobStatus
import dev.lumen.note.core.data.ItemEntity
import dev.lumen.note.core.data.ShiguangDatabase
import dev.lumen.note.core.model.Ids
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/**
 * P17 · B1 备份（导出 v2 + 导入引擎）的验收测试。
 *
 * 全部走真 Room（inMemoryDatabaseBuilder，与 P5LayerTest 同写法）：
 * 导入的核心承诺是「坏输入一行都不写」「断点续作不重不漏」——这些都只有真 SQL 才验得出来。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class P17BackupTest {

    private lateinit var db: ShiguangDatabase
    private lateinit var service: BackupImportService

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ShiguangDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        service = BackupImportService(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    // ------------------------------------------------------------ fixtures

    private fun category(
        id: String = "cat-1",
        name: String = "灵感",
        colorKey: String = "sage",
        sortOrder: Int = 0,
        createdAt: Long = 1_000,
    ): ExportCategory = ExportCategory(id, name, colorKey, sortOrder, createdAt)

    private fun item(
        id: String,
        title: String = "标题",
        body: String = "正文",
        categoryId: String? = null,
        snapshotFile: String? = null,
        snapshotSha256: String? = null,
        errorMessage: String? = null,
    ): ExportItem = ExportItem(
        id = id,
        kind = "NOTE",
        title = title,
        body = body,
        snapshotFile = snapshotFile,
        snapshotSha256 = snapshotSha256,
        captureState = "NONE",
        errorMessage = errorMessage,
        categoryId = categoryId,
        createdAt = 1_700_000_000_000,
        updatedAt = 1_700_000_000_000,
        traceId = "trace-$id",
    )

    private fun rule(
        id: String = "rule-1",
        categoryId: String = "cat-1",
        createdAt: Long = 4_321,
    ): ExportRule = ExportRule(
        id = id,
        matcher = "KEYWORD",
        pattern = "kotlin",
        categoryId = categoryId,
        priority = 100,
        enabled = true,
        createdAt = createdAt,
    )

    private fun payload(
        categories: List<ExportCategory> = emptyList(),
        items: List<ExportItem> = emptyList(),
        rules: List<ExportRule> = emptyList(),
    ): ExportPayload = ExportPayload(categories = categories, items = items, classifierRules = rules)

    private fun textOf(payload: ExportPayload, exportedAt: Long = 1_700_000_000_000L): String =
        ExportJson.encodeDocument(ExportJson.buildDocument(exportedAt, payload))

    private suspend fun snapshotCounts(): List<Int> = listOf(
        db.itemDao().countAll(),
        db.categoryDao().count(),
        db.classifierRuleDao().all().size,
        db.importJobDao().recent(100).size,
    )

    // ------------------------------------------------------------ ① v2 往返

    @Test
    fun `v2 导出往返 counts 与 sha256 对得上且补回丢失字段`() = runTest {
        db.categoryDao().insert(CategoryEntity("cat-1", "灵感", "sage", 0, 1_000))
        db.itemDao().insert(
            ItemEntity(
                id = "item-1",
                kind = "WEB",
                title = "标题",
                body = "正文",
                url = "https://example.com/a",
                snapshotFile = "11111111-1111-1111-1111-111111111111.html",
                snapshotSha256 = "a".repeat(64),
                captureState = "FAILED",
                errorCode = "E1",
                errorMessage = "上一次抓取失败",
                categoryId = "cat-1",
                createdAt = 1_000,
                updatedAt = 2_000,
                traceId = "t1",
            )
        )
        db.classifierRuleDao().insert(
            ClassifierRuleEntity("rule-1", "KEYWORD", "kotlin", "cat-1", 100, true, createdAt = 4_321)
        )

        val result = ExportService(db).exportJson(exportedAt = 9_000)

        assertEquals(1, result.itemCount)
        assertEquals(1, result.categoryCount)
        assertFalse(result.truncated)
        assertEquals(1, result.totalItemCount)

        // 外层键名硬钉死：schema / app / exportedAt / counts / sha256 / payload
        val root = Json.parseToJsonElement(result.json).jsonObject
        assertEquals(
            setOf("schema", "app", "exportedAt", "counts", "sha256", "payload"),
            root.keys,
        )

        val doc = Json { ignoreUnknownKeys = false }.decodeFromString<ExportDocument>(result.json)
        assertEquals(2, doc.schema)
        assertEquals("shiguang", doc.app.name)
        assertEquals("2.0.0", doc.app.version)
        assertEquals(Instant.ofEpochMilli(9_000).toString(), doc.exportedAt)
        assertEquals(1, doc.counts.items)
        assertEquals(1, doc.counts.categories)
        assertEquals(1, doc.counts.classifierRules)
        // 导出与导入必须同一口径：sha256 == 对 canonical payload 的 sha256
        assertEquals(ExportJson.payloadSha256(doc.payload), doc.sha256)

        // v1 丢的三个 items 字段 + classifierRules.createdAt 都补回来了
        val exported = doc.payload.items.single()
        assertEquals("上一次抓取失败", exported.errorMessage)
        assertEquals("11111111-1111-1111-1111-111111111111.html", exported.snapshotFile)
        assertEquals("a".repeat(64), exported.snapshotSha256)
        assertEquals(4_321L, doc.payload.classifierRules.single().createdAt)
    }

    @Test
    fun `篡改 payload 后 sha256 对不上整份拒绝且不写库`() = runTest {
        db.categoryDao().insert(CategoryEntity("cat-1", "灵感", "sage", 0, 1_000))
        // 必须有一条 item，改它的正文才真的改了 payload（否则 map 空集 → payload 没变 → sha 仍对）
        db.itemDao().insert(
            ItemEntity(
                id = "item-1", kind = "NOTE", title = "标题", body = "正文",
                captureState = "NONE", createdAt = 1, updatedAt = 1, traceId = "t1",
            )
        )
        val original = ExportService(db).exportJson(exportedAt = 9_000)
        val doc = Json { ignoreUnknownKeys = false }.decodeFromString<ExportDocument>(original.json)
        // 只改 payload 的正文，不动 sha256（文件被改 / 损坏的典型）
        val tampered = doc.copy(
            payload = doc.payload.copy(
                items = doc.payload.items.map { it.copy(body = it.body + "（被改过）") }
            )
        )
        val before = snapshotCounts()

        val preview = service.preview(ExportJson.encodeDocument(tampered))

        assertFalse(preview.canImport)
        assertNotNull(preview.fatal)
        assertTrue("必须说清是 sha256 校验失败", preview.fatal!!.contains("sha256"))
        val outcome = service.confirm(preview, "content://tampered", 1)
        assertFalse(outcome.ok)
        assertEquals(before, snapshotCounts())
    }

    // ------------------------------------------------------------ ② 截断不再静默

    @Test
    fun `超过 5000 条时 truncated 为真且给出总数提示`() = runTest {
        val over = ExportService.EXPORT_ITEM_LIMIT + 1
        repeat(over) { i ->
            db.itemDao().insert(
                ItemEntity(
                    id = "i-$i",
                    kind = "NOTE",
                    title = "T$i",
                    body = "B",
                    captureState = "NONE",
                    createdAt = i.toLong(),
                    updatedAt = i.toLong(),
                    traceId = "t$i",
                )
            )
        }

        val result = ExportService(db).exportJson(exportedAt = 1)

        assertEquals(ExportService.EXPORT_ITEM_LIMIT, result.itemCount)
        assertTrue(result.truncated)
        assertEquals("总数要能看到：共 $over 条，只导出前 5000", over, result.totalItemCount)
        assertEquals("共 $over 条，只导出前 5000 条", result.truncationNote)

        val doc = Json { ignoreUnknownKeys = false }.decodeFromString<ExportDocument>(result.json)
        assertEquals(ExportService.EXPORT_ITEM_LIMIT, doc.counts.items)
        assertEquals(ExportService.EXPORT_ITEM_LIMIT, doc.payload.items.size)
    }

    // ------------------------------------------------------------ ③ 恶意输入全拒、库 0 行变化

    private suspend fun assertWholeFileRejected(text: String, why: String) {
        val before = snapshotCounts()
        val preview = service.preview(text)
        assertFalse(preview.canImport)
        assertNotNull("整份文件必须被拒（fatal）", preview.fatal)
        assertTrue(
            "拒收原因应包含「$why」，实际：${preview.fatal}",
            preview.fatal!!.contains(why),
        )
        val outcome = service.confirm(preview, "content://bad", 1)
        assertFalse(outcome.ok)
        assertEquals("恶意输入被拒后数据库必须 0 行变化", before, snapshotCounts())
    }

    private suspend fun assertRowRejected(text: String, why: String) {
        val before = snapshotCounts()
        val preview = service.preview(text)
        assertFalse(preview.canImport)
        assertTrue("应计 rejected，实际 ${preview.rejected}", preview.rejected > 0)
        assertTrue(
            "拒收原因应包含「$why」，实际：${preview.reasons.joinToString("\n")}",
            preview.reasons.any { it.contains(why) },
        )
        val outcome = service.confirm(preview, "content://bad", 1)
        assertFalse(outcome.ok)
        assertEquals("恶意输入被拒后数据库必须 0 行变化", before, snapshotCounts())
    }

    @Test
    fun `schema 1 的旧备份被拒并给明确中文提示`() = runTest {
        val old = """{"schema":1,"app":"拾光","packageName":"dev.lumen.note","exportedAt":9000,""" +
            """"truncated":false,"categories":[],"items":[],"rules":[]}"""
        assertWholeFileRejected(old, "schema 1")
    }

    @Test
    fun `深嵌套的 JSON 被拒`() = runTest {
        val depth = BackupImportLimits.MAX_JSON_DEPTH + 5
        val deep = "[".repeat(depth) + "1" + "]".repeat(depth)
        assertWholeFileRejected(deep, "嵌套")
    }

    @Test
    fun `超长字段被拒`() = runTest {
        val tooLong = "字".repeat(BackupImportLimits.MAX_TITLE_CHARS + 1)
        assertRowRejected(textOf(payload(items = listOf(item("i1", title = tooLong)))), "超长")
    }

    @Test
    fun `类型错误的字段被拒`() = runTest {
        val good = textOf(payload(items = listOf(item("i1", title = "正常标题"))))
        val broken = good.replace("\"title\": \"正常标题\"", "\"title\": 123")
        assertTrue("构造失败：pretty JSON 里没找到 title 字段", broken != good)
        assertWholeFileRejected(broken, "字段校验失败")
    }

    @Test
    fun `未知字段被拒`() = runTest {
        val good = textOf(payload(items = listOf(item("i1"))))
        val withExtra = good.replaceFirst("\"id\": \"i1\"", "\"id\": \"i1\", \"evil\": 1")
        assertTrue("构造失败：pretty JSON 里没找到 id 字段", withExtra != good)
        assertWholeFileRejected(withExtra, "字段校验失败")
    }

    @Test
    fun `snapshotFile 带上级目录路径被拒`() = runTest {
        assertRowRejected(
            textOf(payload(items = listOf(item("i1", snapshotFile = "../etc/passwd.html")))),
            "snapshotFile",
        )
    }

    @Test
    fun `重复 key 被拒`() = runTest {
        val good = textOf(payload(items = listOf(item("i1"))))
        val duplicated = good.replaceFirst("\"id\": \"i1\"", "\"id\": \"i1\", \"id\": \"i2\"")
        assertTrue("构造失败：pretty JSON 里没找到 id 字段", duplicated != good)
        assertWholeFileRejected(duplicated, "重复")
    }

    // ------------------------------------------------------------ ④ id 冲突默认 SKIP

    @Test
    fun `id 冲突默认 SKIP 的 preview 计数与导入后行数正确`() = runTest {
        db.itemDao().insert(
            ItemEntity(
                id = "same",
                kind = "NOTE",
                title = "旧标题",
                body = "旧正文",
                captureState = "NONE",
                createdAt = 1,
                updatedAt = 1,
                traceId = "old",
            )
        )
        val text = textOf(
            payload(items = listOf(item("same", title = "新标题"), item("fresh", title = "新条目")))
        )

        val preview = service.preview(text)

        assertEquals(1, preview.added)
        assertEquals(0, preview.overwritten)
        assertEquals("同 id 的已有行必须跳过，不覆盖", 1, preview.skipped)
        assertEquals(0, preview.rejected)
        assertTrue(preview.canImport)
        assertEquals(2, preview.total)

        val outcome = service.confirm(preview, "content://x", now = 10)
        assertTrue(outcome.ok)
        assertEquals(1, outcome.inserted)
        assertEquals(1, outcome.skipped)
        assertEquals("导入后行数 = 原有 1 + 新增 1", 2, db.itemDao().countAll())
        assertEquals("SKIP 不能改已有行", "旧标题", db.itemDao().find("same")!!.title)
        assertNotNull(db.itemDao().find("fresh"))
    }

    // ------------------------------------------------------------ ④b 回收站检测

    @Test
    fun `备份含回收站条目：预演提示来源与冲突，导入后仍留在回收站`() = runTest {
        db.itemDao().insert(
            ItemEntity(
                id = "trash-old",
                kind = "NOTE",
                title = "旧标题",
                body = "旧正文",
                captureState = "NONE",
                deletedAt = 500,
                createdAt = 1,
                updatedAt = 2,
                traceId = "t-old",
            )
        )
        val text = textOf(
            payload(
                items = listOf(
                    item("trash-old", title = "新标题"),
                    item("trash-new", title = "从回收站来").copy(deletedAt = 800),
                    item("alive-new", title = "活条目"),
                )
            )
        )

        val preview = service.preview(text)

        assertEquals("文件里 deletedAt 非空的条目数", 1, preview.trashIncoming)
        assertEquals("与当前回收站中已有 id 冲突的条数", 1, preview.trashConflicts)
        assertEquals(2, preview.added)
        assertEquals(1, preview.skipped)
        assertEquals(0, preview.rejected)
        assertTrue(preview.canImport)
        assertTrue(
            "冲突原因要说明在回收站里：${preview.reasons}",
            preview.reasons.any { it.contains("回收站") },
        )

        val outcome = service.confirm(preview, "content://trash", now = 10)
        assertTrue(outcome.ok)
        assertEquals(1, outcome.skipped)
        assertEquals("SKIP 不能改回收站里的旧行", "旧标题", db.itemDao().find("trash-old")!!.title)
        assertEquals("回收站条目照原样导入到回收站", 800L, db.itemDao().find("trash-new")!!.deletedAt)
        assertEquals(1, db.itemDao().countAlive())
        assertEquals("导入到回收站的条目不进时光流", listOf("alive-new"), db.itemDao().observeRecent(100).first().map { it.id })
    }

    // ------------------------------------------------------------ ⑤ 断点续作

    @Test
    fun `断点续作从 done 200 继续且全量写齐不重复`() = runTest {
        val total = 500
        val text = textOf(payload(items = (0 until total).map { item("i-$it", title = "T$it") }))

        val preview = service.preview(text)
        val steps = preview.plan!!.steps
        assertEquals(total, steps.size)

        // 模拟「前 200 条已提交后被杀死」：写前 200 步，再留一行 done=200 的 RUNNING 作业。
        repeat(200) { i -> assertTrue(service.applyStep(steps[i])) }
        val jobId = Ids.newItemId()
        db.importJobDao().upsert(
            ImportJobEntity(
                id = jobId,
                uri = "content://resume",
                sha256 = ExportJson.sha256Hex(text),
                schema = 2,
                total = total,
                done = 200,
                status = ImportJobStatus.RUNNING,
                createdAt = 1,
                updatedAt = 1,
            )
        )
        assertEquals(jobId, service.findResumable()!!.id)
        assertEquals(200, db.itemDao().countAll())

        val outcome = service.resume(jobId, text, now = 2)

        assertTrue(outcome.ok)
        assertEquals(ImportJobStatus.DONE, outcome.status)
        assertEquals("只补写剩的 300 条", 300, outcome.inserted)
        assertEquals("全量写齐且不重复", total, db.itemDao().countAll())
        assertEquals(total, db.itemDao().allForExport(total + 10).map { it.id }.toSet().size)
        assertEquals(total, db.importJobDao().find(jobId)!!.done)
        assertEquals(ImportJobStatus.DONE, db.importJobDao().find(jobId)!!.status)
        assertEquals(2, db.importBatchDao().allFor(jobId).size)
        assertNull(service.findResumable())
    }

    // ------------------------------------------------------------ ⑥ categories.name 冲突不崩

    @Test
    fun `categories name 冲突不崩 跳过该盒子并把引用条目的 categoryId 置 null`() = runTest {
        db.categoryDao().insert(CategoryEntity("cat-old", "灵感", "sage", 0, 1))
        val text = textOf(
            payload(
                categories = listOf(category(id = "cat-new", name = "灵感", sortOrder = 1, createdAt = 2)),
                items = listOf(item("i1", categoryId = "cat-new")),
            )
        )

        val preview = service.preview(text)

        // UNIQUE(name) 撞了：跳过该盒子并记原因，不能 ABORT 崩。
        assertEquals(0, preview.rejected)
        assertEquals(1, preview.skipped)
        assertTrue(preview.reasons.any { it.contains("重名") })
        assertTrue(preview.canImport)
        val outcome = service.confirm(preview, "content://name-conflict", now = 3)
        assertTrue(outcome.ok)

        assertEquals("原有盒子不受影响、也没有新增", 1, db.categoryDao().count())
        assertNull(db.categoryDao().find("cat-new"))
        val saved = db.itemDao().find("i1")!!
        assertNull("引用被跳过盒子的 item 置 null（未分类）", saved.categoryId)
    }

    // ------------------------------------------------------------ ⑦ cancel / abandon

    @Test
    fun `cancel 置 ABANDONED abandon 删 job 行`() = runTest {
        val jobId = Ids.newItemId()
        db.importJobDao().upsert(
            ImportJobEntity(
                id = jobId,
                uri = "content://j",
                sha256 = "0".repeat(64),
                schema = 2,
                total = 1,
                done = 0,
                status = ImportJobStatus.RUNNING,
                createdAt = 1,
                updatedAt = 1,
            )
        )
        assertTrue(service.cancel(jobId, now = 2))
        assertEquals(ImportJobStatus.ABANDONED, db.importJobDao().find(jobId)!!.status)
        assertTrue(service.abandon(jobId))
        assertNull(db.importJobDao().find(jobId))
    }
}
