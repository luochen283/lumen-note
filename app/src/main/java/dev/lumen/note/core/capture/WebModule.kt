package dev.lumen.note.core.capture

import dev.lumen.note.core.model.CaptureContext
import dev.lumen.note.core.model.CaptureInput
import dev.lumen.note.core.model.CaptureState
import dev.lumen.note.core.model.ContentModule
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.core.model.ItemRepository

/**
 * 网页模块。
 *
 * **P2 阶段只写占位行**：`captureState = PENDING`、标题暂用站点名，
 * 真正的抓取在 2.0 起由 `TaskQueue` + `TaskWorker` 接手（[[D-005]] §4.3）。
 *
 * 这样拆的理由：先让「链接能进列表、时间戳对、能去重」这三件事可验收，
 * 再把抓取接上去。抓取一旦提前混进来，P2 的失败点会从 1 个变成 5 个
 * （网络、DNS、TLS、抽取、落盘），没法判断究竟是哪一层坏了。
 */
class WebModule(
    private val items: ItemRepository,
) : ContentModule {

    override val id: String = ID
    override val displayName: String = "网页"
    override val priority: Int = 10

    override fun canHandle(input: CaptureInput): Boolean = input is CaptureInput.Link

    override suspend fun create(input: CaptureInput, ctx: CaptureContext): String {
        val link = input as? CaptureInput.Link
            ?: error("WebModule 只接受 Link 输入，收到 ${input::class.simpleName}")

        val itemId = ctx.newItemId()
        val host = Urls.siteNameOf(link.url)
        val item = Item(
            id = itemId,
            kind = ItemKind.WEB,
            // 抓取前的标题先给站点名，而不是空串：列表里空标题会让人以为没存上。
            title = host,
            // 正文留空，P4 抓到后写回。分享文本先存 excerpt，保证「用户写的备注」不丢。
            body = "",
            url = link.url,
            siteName = host,
            excerpt = link.sharedText?.take(MAX_EXCERPT),
            captureState = CaptureState.PENDING,
            categoryId = ctx.categoryId,
            createdAt = ctx.now,
            updatedAt = ctx.now,
            sourceApp = link.sourceApp,
            traceId = ctx.traceId,
        )
        items.insert(item).getOrThrow()
        return itemId
    }

    companion object {
        const val ID = "web"

        /** 摘要上限 200 字（[[D-005]] §3.1）。 */
        private const val MAX_EXCERPT = 200
    }
}
