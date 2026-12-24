package dev.lumen.note.core.model

/**
 * 1.1.0：便签草稿（[[D-005]] §16.6）。
 *
 * 用户原话：**「同时的话要强化一下，用户没写完的情况，因为各种原因退出，
 * 例如主动的（手滑）、被动的（比如说从后台关闭进程、不小心没电了、或者说其他的各种东西），
 * 这种情况的读写和数据存储安全」**。
 *
 * 旧口径（1.0.0 及以前）是「返回即保存」，但进程被杀 / 没电时来不及调用 —— 会丢。
 * 草稿表就是补这个洞：每次正文变化都写一次 Room 草稿行（走 SQLite 的事务），
 * 重新打开编辑器时若草稿比条目新，就把草稿恢复出来。
 *
 * 为什么另建一张表而不是「把条目边写边存」：
 * - 新建的便签还没有 itemId，边写边存会造出一堆半成品条目混在时光流里；
 * - 编辑已有便签时，边写边存会把 `updatedAt` 一路往后推（「最近修改」失真），且无法表明「这还没存」。
 * 草稿是独立的一行，正式保存成功后删掉；它不进时光流、不进导出、不进 LLM。
 */

data class NoteDraft(
    /** 已有便签 = itemId；新便签 = [NEW_DRAFT_KEY]。 */
    val key: String,
    val body: String,
    val categoryId: String? = null,
    val updatedAt: Long = 0L,
)

interface DraftRepository {
    suspend fun find(key: String): NoteDraft?
    suspend fun save(draft: NoteDraft): Result<Unit>
    suspend fun delete(key: String): Result<Unit>
}

/** 新便签的草稿只有一份（当前在写的那张纸）；跟 itemId 的 UUID 形状不会撞上。 */
const val NEW_DRAFT_KEY = "\u0000new-note"

fun draftKeyFor(itemId: String?): String = itemId ?: NEW_DRAFT_KEY

/**
 * 恢复编辑器内容时的选择（纯函数，能单测）。
 *
 * - 已有便签：草稿存在、与条目正文不同、且草稿时间比 `updatedAt` 新 → 用草稿；
 * - 新便签：草稿非空 → 用草稿；
 * - 其余一律用原正文（null = 空）。
 */
data class RestoredEditor(
    val body: String?,
    val restored: Boolean,
)

fun pickEditorBody(
    itemId: String?,
    itemBody: String?,
    itemUpdatedAt: Long,
    draft: NoteDraft?,
): RestoredEditor = when {
    draft == null || draft.body.isBlank() -> RestoredEditor(itemBody, false)
    itemId == null -> RestoredEditor(draft.body, true)
    draft.body != itemBody && draft.updatedAt > itemUpdatedAt -> RestoredEditor(draft.body, true)
    else -> RestoredEditor(itemBody, false)
}
