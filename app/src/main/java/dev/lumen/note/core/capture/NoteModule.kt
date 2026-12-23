package dev.lumen.note.core.capture

import dev.lumen.note.core.model.CaptureContext
import dev.lumen.note.core.model.CaptureInput
import dev.lumen.note.core.model.CaptureState
import dev.lumen.note.core.model.ContentModule
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.core.model.ItemRepository

/**
 * 文字模块（便签）。
 *
 * `priority = 0`，排在任何网页模块之前：纯文本先被当成便签问一遍，
 * 只有便签明确不接（例如 `CaptureInput.Link`）才轮到后面的模块（[[D-005]] §6）。
 */
class NoteModule(
    private val items: ItemRepository,
) : ContentModule {

    override val id: String = ID
    override val displayName: String = "便签"
    override val priority: Int = 0

    override fun canHandle(input: CaptureInput): Boolean = input is CaptureInput.Text

    override suspend fun create(input: CaptureInput, ctx: CaptureContext): String {
        // 走到这里说明 canHandle 已为真；仍然显式判断类型而不是强转，
        // 因为「路由层判断错了」比「用户输错了」更需要一个清晰的失败信号。
        val text = input as? CaptureInput.Text
            ?: error("NoteModule 只接受 Text 输入，收到 ${input::class.simpleName}")

        val itemId = ctx.newItemId()
        val body = text.text
        // 便签正文上限（[[D-005]] §7.1）。这条路径来自便签编辑器，**不经过 UrlDetector**，
        // 所以 64k 的入口上限管不到它；不在这里拦，一条几 MB 的便签就能进库，
        // 之后列表与预览都会照着这个长度去排版。
        require(body.length <= MAX_BODY_CHARS) { bodyTooLongMessage(body.length) }
        val item = Item(
            id = itemId,
            kind = ItemKind.NOTE,
            title = titleOf(body),
            body = body,
            // 便签没有抓取概念，captureState 恒为 NONE（[[D-005]] §3.1）。
            captureState = CaptureState.NONE,
            categoryId = ctx.categoryId,
            createdAt = ctx.now,
            updatedAt = ctx.now,
            sourceApp = text.sourceApp,
            traceId = ctx.traceId,
        )
        items.insert(item).getOrThrow()
        return itemId
    }

    companion object {
        const val ID = "note"

        /**
         * 便签正文上限 200k 字符（[[D-005]] §7.1）。与 Markdown 渲染上限同值：
         * 存得进去却永远只能看前 200k 字，等于「存了但看不到」。
         *
         * 注意两个入口的上限不同且都保留：快捷捕获/分享走 `UrlDetector`，文本 ≤ 64k 字符；
         * 便签编辑器走编辑器自己的保存，≤ 200k。这是设计口径里就分开的两条路径。
         */
        const val MAX_BODY_CHARS = 200_000

        /** 超限时给用户的一句话。仓库层（编辑已有便签）与模块层（新建）共用同一句。 */
        fun bodyTooLongMessage(length: Int): String =
            "便签最长 $MAX_BODY_CHARS 字，当前 $length 字"

        /** 便签标题取首行、去空白、≤80 字（[[D-005]] §3.1）。 */
        fun titleOf(body: String): String {
            val firstLine = body.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() }
                .orEmpty()
            return firstLine.take(MAX_TITLE).ifBlank { "（无标题）" }
        }

        private const val MAX_TITLE = 80
    }
}
