package dev.lumen.note.core.capture

import dev.lumen.note.core.model.CaptureContext
import dev.lumen.note.core.model.CaptureInput
import dev.lumen.note.core.model.ContentModule
import dev.lumen.note.core.model.FeedRepository
import dev.lumen.note.core.model.FeedSource
import dev.lumen.note.core.model.FeedState

/**
 * RSS 模块（P7 新增；P9 改成「信源」）。
 *
 * P7 把 RSS 地址建成了一个 `items.kind='RSS'` 的条目：正文是整张条目列表，
 * 和普通条目混在时光流里。P9 用户反馈（截图）：*「把 rss 显示拆开，在二级菜单中
 * 单独列出部分，收到 rss 连接即默认作为信源录入，防止变成这种情况」*。
 *
 * 现在 `create` 写的是 **`feed_sources` 的一行**（不是 items）：
 * - 返回的 id 是信源 id（`CaptureService.Result.Saved.itemId` 的语义是「这次保存的 id」，
 *   P9 起对 Feed 就是 sourceId）；[Id] 与模块树里的 `rss` 一致。
 * - 真正的条目在 `FeedRefreshPipeline` 抓到 feed 后写进 `feed_entries`（最新/往期/快照）。
 * - 去重由 `CaptureService` 先 `findSourceByUrl` 判断；这里不查（保持模块只写它自己的行）。
 */
class RssModule(
    private val feeds: FeedRepository,
) : ContentModule {

    override val id: String = ID
    override val displayName: String = "RSS"
    override val priority: Int = 5

    override fun canHandle(input: CaptureInput): Boolean = input is CaptureInput.Feed

    override suspend fun create(input: CaptureInput, ctx: CaptureContext): String {
        val feed = input as? CaptureInput.Feed
            ?: error("RssModule 只接受 Feed 输入，收到 ${input::class.simpleName}")

        val sourceId = ctx.newItemId()
        val host = Urls.siteNameOf(feed.url)
        val source = FeedSource(
            id = sourceId,
            url = feed.url,
            title = host,
            siteName = host,
            createdAt = ctx.now,
            updatedAt = ctx.now,
            lastState = FeedState.PENDING,
        )
        feeds.insertSource(source).getOrThrow()
        return sourceId
    }

    companion object {
        const val ID = "rss"
    }
}
