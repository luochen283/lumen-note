package dev.lumen.note.core.data

import dev.lumen.note.ShiguangApp
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.time.Instant

/**
 * 导出格式 v2（2.0 · B1，`P17-plan/2.0-计划.md` §B1）。
 *
 * 外层形状**硬钉死**，键名不许改：
 *
 * ```
 * {"schema":2,"app":{"name":"shiguang","version":"1.6.0"},
 *  "exportedAt":"2026-…Z","counts":{"items":0,"categories":0,"classifierRules":0},
 *  "sha256":"<hex>","payload":{"categories":[],"items":[],"classifierRules":[]}}
 * ```
 *
 * 三条约定，改之前先读：
 *
 * 1. **`sha256` 是对 payload 的「规范化 JSON」的 sha256**（小写 hex）。规范化 =
 *    同一个 serializer 对 [ExportPayload] 做紧凑（无缩进）编码——见
 *    [ExportJson.canonicalPayloadJson] / [ExportJson.payloadSha256]。导出与导入
 *    必须调同一个函数，否则同一份 payload 两边算出不同 hash。
 * 2. **外层用 prettyPrint 给人看，参与 sha 的只有 payload**。外层改了（比如加个
 *    字段）不会让校验和失效；payload 里动一个字节就过不了。
 * 3. **`exportedAt` 是 ISO-8601 UTC 字符串**（`Instant.ofEpochMilli(...).toString()`）。
 *    v1 的毫秒 Long 留不住「这是个时间点」这件事；ISO-8601 能。
 *
 * v1 丢的字段在这一版补回来：`items.errorMessage` / `items.snapshotFile` /
 * `items.snapshotSha256` / `classifierRules.createdAt`。
 */
@Serializable
internal data class ExportDocument(
    val schema: Int = ExportJson.SCHEMA_VERSION,
    val app: ExportApp = ExportApp(),
    val exportedAt: String,
    val counts: ExportCounts,
    val sha256: String,
    val payload: ExportPayload,
)

@Serializable
internal data class ExportApp(
    val name: String = ExportJson.APP_NAME,
    val version: String = ShiguangApp.APP_VERSION,
)

@Serializable
internal data class ExportCounts(
    val items: Int = 0,
    val categories: Int = 0,
    val classifierRules: Int = 0,
)

@Serializable
internal data class ExportPayload(
    val categories: List<ExportCategory> = emptyList(),
    val items: List<ExportItem> = emptyList(),
    val classifierRules: List<ExportRule> = emptyList(),
) {
    /** 这份 payload 各表的行数（用于和 [ExportCounts] 对账）。 */
    internal fun toCounts(): ExportCounts = ExportCounts(
        items = items.size,
        categories = categories.size,
        classifierRules = classifierRules.size,
    )
}

@Serializable
internal data class ExportCategory(
    val id: String,
    val name: String,
    val colorKey: String,
    val sortOrder: Int,
    val createdAt: Long,
)

@Serializable
internal data class ExportItem(
    val id: String,
    val kind: String,
    val title: String,
    val body: String,
    val url: String? = null,
    val siteName: String? = null,
    val excerpt: String? = null,
    val snapshotFile: String? = null,
    val snapshotSha256: String? = null,
    val captureState: String,
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val categoryId: String? = null,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    /** 非 null 表示这条在回收站里。导出**包含**回收站：备份不该悄悄丢东西。 */
    val deletedAt: Long? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val capturedAt: Long? = null,
    val publishedAt: Long? = null,
    val sourceApp: String? = null,
    val traceId: String,
)

@Serializable
internal data class ExportRule(
    val id: String,
    val matcher: String,
    val pattern: String,
    val categoryId: String,
    val priority: Int,
    val enabled: Boolean,
    val createdAt: Long = 0,
)

/**
 * 编码器（纯函数，可单测）。
 *
 * 为什么用 kotlinx.serialization 而不是手写拼接：正文里有引号、换行、制表符、
 * 代理对（emoji）与控制字符，手写转义是「看起来对、遇到某条便签就坏」的典型。
 * 详见 `app/build.gradle.kts` 里加 serialization 插件的注释。
 */
internal object ExportJson {

    const val SCHEMA_VERSION = 2
    const val APP_NAME = "shiguang"

    /**
     * 外层：给人看的 prettyPrint；`encodeDefaults = true` 让 null 字段也显式出现。
     */
    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    /**
     * 规范化（参与 sha256）的那一份：**紧凑、无缩进**，同一个 serializer。
     * 只用于 [ExportPayload]；不要拿它编外层文档（pretty 的那份才是给人看的）。
     */
    private val canonicalJson = Json {
        encodeDefaults = true
    }

    /** payload 的规范化 JSON 文本。导出与导入都只能从这里取，不许各写一份 Json 配置。 */
    fun canonicalPayloadJson(payload: ExportPayload): String = canonicalJson.encodeToString(payload)

    /** UTF-8 字节的 sha256，小写 hex。 */
    fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    /** payload 的 sha256（= 对 [canonicalPayloadJson] 取 sha256）。 */
    fun payloadSha256(payload: ExportPayload): String = sha256Hex(canonicalPayloadJson(payload))

    /** 把外层文档编码成可读的 pretty JSON 文本。 */
    fun encodeDocument(document: ExportDocument): String = prettyJson.encodeToString(document)

    /**
     * 组装 v2 文档：counts 与 sha256 都由 payload 现算，调用方不可能填错。
     *
     * `exportedAt` 传毫秒 Long，这里统一转成 ISO-8601 UTC（`...Z`）。
     */
    fun buildDocument(exportedAt: Long, payload: ExportPayload): ExportDocument = ExportDocument(
        schema = SCHEMA_VERSION,
        app = ExportApp(),
        exportedAt = Instant.ofEpochMilli(exportedAt).toString(),
        counts = payload.toCounts(),
        sha256 = payloadSha256(payload),
        payload = payload,
    )
}

internal fun CategoryEntity.toExportCategory(): ExportCategory = ExportCategory(
    id = id,
    name = name,
    colorKey = colorKey,
    sortOrder = sortOrder,
    createdAt = createdAt,
)

internal fun ItemEntity.toExportItem(): ExportItem = ExportItem(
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

internal fun ClassifierRuleEntity.toExportRule(): ExportRule = ExportRule(
    id = id,
    matcher = matcher,
    pattern = pattern,
    categoryId = categoryId,
    priority = priority,
    enabled = enabled,
    createdAt = createdAt,
)
