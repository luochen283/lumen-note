package dev.lumen.note.core.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 导出格式（[[D-005]] §7.2）。
 *
 * 三条约定，改之前先读：
 *
 * 1. **不含快照文件**。JSON 里只有条目与盒子的元数据；`snapshotFile`/`snapshotSha256`
 *    索性也不写——写了会让人以为文件跟着走了，而实际上一个字节都没带。
 * 2. **`schema` 必须留着**。将来若真做导入，它就是版本判断的唯一依据；
 *    没有它，「这份 2026 年的备份能不能读」只能靠猜字段。
 * 3. **时间戳仍是 UTC 毫秒原值**，不转成人类可读字符串。导出是给程序读的，
 *    格式化成 `2026-12-23 15:20` 之后就再也换不回时间点了（还丢时区）。
 */
@Serializable
internal data class ExportBundle(
    val schema: Int = ExportJson.SCHEMA_VERSION,
    val app: String = "拾光",
    val packageName: String = "dev.lumen.note",
    val exportedAt: Long,
    val truncated: Boolean = false,
    val categories: List<ExportCategory> = emptyList(),
    val items: List<ExportItem> = emptyList(),
    val rules: List<ExportRule> = emptyList(),
)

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
    val captureState: String,
    val errorCode: String? = null,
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
)

/**
 * 编码器（纯函数，可单测）。
 *
 * 为什么用 kotlinx.serialization 而不是手写拼接：正文里有引号、换行、制表符、
 * 代理对（emoji）与控制字符，手写转义是「看起来对、遇到某条便签就坏」的典型。
 * 详见 `app/build.gradle.kts` 里加 serialization 插件的注释。
 */
internal object ExportJson {

    const val SCHEMA_VERSION = 1

    /**
     * `prettyPrint` 是为了让人能直接看一眼备份内容；
     * `encodeDefaults = true` 是为了让 `null` 字段也显式出现，读的人不必猜「是没这个字段还是值是 null」。
     */
    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    fun encode(bundle: ExportBundle): String = json.encodeToString(bundle)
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
    captureState = captureState,
    errorCode = errorCode,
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
)
