package dev.lumen.note.core.rss

import dev.lumen.note.core.data.SnapshotLimits
import dev.lumen.note.core.data.SnapshotStore
import dev.lumen.note.core.model.FeedEntry
import dev.lumen.note.core.model.FeedEntryDraft
import dev.lumen.note.core.model.FeedRepository
import dev.lumen.note.core.web.Extractor
import dev.lumen.note.core.web.PageFetcher
import dev.lumen.note.core.web.SnapshotBuilder

/**
 * P9：订阅源刷新（抓 feed → 解析 → 写 `feed_entries` → 给最新一条抓快照）。
 *
 * 与 `FetchPipeline` 分开：后者的输出是一个 `items` 的完整快照（六阶段 attempt 日志、
 * 写回 status），订阅源要的不是一篇文章，而是「一组条目 + 最新一条的盒子式快照」。
 * 把两套挤在一个类里会让 `items` 写入路径多出「这不是 item 的 sourceId」的分支。
 *
 * 本类只调 `FeedRepository`（写 feed 表）与 `SnapshotStore`（写最新条目快照文件），
 * 不碰 `items`。**无 attempt 表**：`capture_attempts.itemId` 有外键到 items，
 * 而信源 id 不在 items 里，不能借。状态落在 `feed_sources.lastState/lastError`。
 */
class FeedRefreshPipeline(
    private val fetcher: PageFetcher,
    private val feeds: FeedRepository,
    private val snapshots: SnapshotStore,
    private val limits: suspend () -> SnapshotLimits = { SnapshotLimits() },
    private val now: () -> Long = System::currentTimeMillis,
) {

    sealed interface Outcome {
        /** 成功。`added` = 这次新出现的条目数；`snapshotted` = 是否给最新一条抓到了快照。 */
        data class Refreshed(val total: Int, val added: Int, val snapshotted: Boolean) : Outcome

        /** 信源已被删（正常路径）。 */
        data object SourceGone : Outcome

        /** 抓取/解析失败；[message] 已是一句人话。 */
        data class Failed(val message: String) : Outcome
    }

    /**
     * 刷新一个信源。所有失败都写 `feed_sources.lastState=FAILED` 并返回 Failed，
     * 不抛异常——这和 `FetchPipeline` 的口径一致：用户可重试的正常路径，不是崩溃。
     */
    suspend fun refresh(sourceId: String): Outcome {
        val source = feeds.findSource(sourceId) ?: return Outcome.SourceGone
        val fetched = fetcher.fetch(source.url)
        if (fetched is PageFetcher.Outcome.Failure) {
            val message = fetched.code.userMessage
            feeds.markSourceFailed(sourceId, message, now())
            return Outcome.Failed(message)
        }
        val page = fetched as PageFetcher.Outcome.Success

        val parsed = try {
            RssParser.parseFeed(page.document)
        } catch (t: Throwable) {
            val msg = "订阅源解析失败：" + (t.message ?: t.javaClass.simpleName)
            feeds.markSourceFailed(sourceId, msg, now())
            return Outcome.Failed(msg)
        }
        if (parsed == null || parsed.entries.isEmpty()) {
            val msg = "这个地址里没有订阅条目"
            feeds.markSourceFailed(sourceId, msg, now())
            return Outcome.Failed(msg)
        }

        // 空 link 的条目用稳定假链接占位，否则 (sourceId, link) 唯一索引会把多条空 link 撞成一条。
        val drafts = parsed.entries.mapIndexed { index, e ->
            FeedEntryDraft(
                title = e.title,
                link = e.link.ifBlank { "urn:shiguang:feed:$sourceId:$index" },
                summary = e.summary,
                publishedAt = e.publishedAt,
            )
        }
        val applied = feeds.applyParsed(
            sourceId = sourceId,
            feedTitle = parsed.title.ifBlank { source.title },
            entries = drafts,
            now = now(),
        )
        if (applied.isFailure) {
            val msg = applied.exceptionOrNull()?.message ?: "订阅源写入失败"
            feeds.markSourceFailed(sourceId, msg, now())
            return Outcome.Failed(msg)
        }
        val added = applied.getOrThrow()

        // P9：最新一条「以盒子形式推送快照」——抓最新一条的链接页，落快照文件，挂在这条上。
        // 只对「还没有快照」的那条做；失败不影响刷新结果（条目已经写好了）。
        var snapshotted = false
        val latest: FeedEntry? = feeds.latestEntry(sourceId)
        if (latest != null && latest.snapshotFile.isNullOrBlank()) {
            snapshotted = snapshotLatest(latest)
        }

        return Outcome.Refreshed(total = parsed.entries.size, added = added, snapshotted = snapshotted)
    }

    private suspend fun snapshotLatest(entry: FeedEntry): Boolean {
        val fetched = fetcher.fetch(entry.link)
        if (fetched !is PageFetcher.Outcome.Success) return false
        val page = fetched
        val extracted = try {
            Extractor.extract(page.finalUrl, page.document)
        } catch (_: Throwable) {
            return false
        }
        if (extracted.body.isBlank() && extracted.contentHtml.isBlank()) return false
        val html = SnapshotBuilder.build(
            title = extracted.title,
            contentHtml = extracted.contentHtml,
            baseUri = page.finalUrl,
        )
        val written = snapshots.write(entry.id, html, limits().maxBytes)
        if (written.isFailure) return false
        val ref = written.getOrThrow()
        val attached = feeds.attachSnapshot(entry.id, ref.fileName, ref.sha256, ref.bytes).isSuccess
        // P17：成功写快照后按总配额清最旧快照。以前只有 FetchPipeline 调 prune，
        // 订阅刷新只写不清，配额只在手动抓取时生效。失败不影响本次结果（同 FetchPipeline 口径）。
        snapshots.prune(limits().quotaBytes)
        return attached
    }
}
