package dev.lumen.note.core.schedule

import dev.lumen.note.core.model.ItemKind

/**
 * 调度面（P7：数据面与统计/调度面分离）。
 *
 * 数据面 = `CaptureService` 写条目、`ItemRepository` 读条目；
 * 调度面 = 「这条捕获完成之后，还该排哪些后台活」。
 * 两者之间只过一个 [CaptureScheduler] 调用——**不回写数据**。
 *
 * P6 时代这件事是 `CaptureService` 构造函数里的一个 `onLinkSaved` 回调；
 * P7 把它提成接口：调用点知道自己在排什么，测试可以塞一个记录器，
 * 而「排不排」不再混在「存没存」的返回值里。
 */
interface CaptureScheduler {
    suspend fun onCaptured(itemId: String, kind: ItemKind, traceId: String)
}

/**
 * 把网页 / RSS 排进各自的队列；便签没有后台活，不排。
 *
 * P9：RSS 的 id 已经不是 itemId（是 `feed_sources` 的 id）→ 不能塞进网页抓取
 * （它会调 `FetchPipeline.runFor(itemId)` 查 items 查不到 → ItemGone）。所以加一个
 * `enqueueFeed` 口；不传时退回老行为（P7 的 `FetchScheduler` 单参用例不用改）。
 *
 * 2.0 · B4（第③步）：生产装配已改用 `IngestionRouter`（`tasks` 队列 + `TaskWorker`），
 * 本类保留为纯逻辑的分流口径与旧用例的测试面。`enqueue`/`enqueueFeed` 仍是注入函数，
 * 所以本类不依赖 WorkManager，JVM 单测里可以直接数调用次数。
 */
class FetchScheduler(
    private val enqueue: suspend (itemId: String, traceId: String) -> Unit,
    private val enqueueFeed: (suspend (sourceId: String, traceId: String) -> Unit)? = null,
) : CaptureScheduler {

    override suspend fun onCaptured(itemId: String, kind: ItemKind, traceId: String) {
        when (kind) {
            ItemKind.WEB -> enqueue(itemId, traceId)
            ItemKind.RSS -> if (enqueueFeed != null) enqueueFeed(itemId, traceId) else enqueue(itemId, traceId)
            ItemKind.NOTE -> Unit
        }
    }
}
