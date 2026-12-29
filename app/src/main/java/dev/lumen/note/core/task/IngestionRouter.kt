package dev.lumen.note.core.task

import android.util.Log
import dev.lumen.note.core.model.AttemptStage
import dev.lumen.note.core.model.AttemptStatus
import dev.lumen.note.core.model.CaptureAttempt
import dev.lumen.note.core.model.CaptureLogRepository
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.core.model.ItemRepository
import dev.lumen.note.core.model.TaskKind
import dev.lumen.note.core.schedule.CaptureScheduler

/**
 * 2.0 · B4（第③步）：摄取路由 —— 旧直达 `FetchQueue` / `FeedRefreshQueue` 的唯一替代口。
 *
 * 三个调用方（`CaptureService` 的调度面、详情页「重试」、启动补排）都只走到这里：
 * 把「这次捕获 / 这次重试」翻成一条 `tasks` 行（kind + payload.contentType），
 * 再由 [TaskDispatch] 唤醒 [TaskWorker] 去跑。
 *
 * 幂等来自 `tasks.dedupeKey`（同 kind + 同 payload 只保留一行）；已结束（DONE / DEAD）
 * 的行再次入队会被 [TaskQueue.enqueue] 复位回 PENDING——用户点「重试」必须真的重来。
 */
class IngestionRouter(
    private val queue: TaskQueue,
    private val dispatch: TaskDispatch,
    /** 抓取记录：网页入队要补一行 `ENQUEUED`（否则详情页「抓取记录」看起来像什么都没发生）。 */
    private val logs: CaptureLogRepository? = null,
    private val now: () -> Long = System::currentTimeMillis,
) : CaptureScheduler {

    /** 捕获完成后的调度面：网页 → FETCH/web.page，RSS → FETCH/rss.feed，便签无后台活。 */
    override suspend fun onCaptured(itemId: String, kind: ItemKind, traceId: String) {
        when (kind) {
            ItemKind.WEB -> enqueueWeb(itemId, traceId)
            ItemKind.RSS -> enqueueFeed(itemId, traceId)
            ItemKind.NOTE -> Unit
        }
    }

    suspend fun enqueueWeb(itemId: String, traceId: String) {
        runCatching {
            logs?.append(
                CaptureAttempt(
                    itemId = itemId,
                    traceId = traceId,
                    stage = AttemptStage.ENQUEUED,
                    status = AttemptStatus.OK,
                    startedAt = now(),
                )
            )
        }.onFailure { Log.w(TAG, "写 ENQUEUED 失败 trace=$traceId item=$itemId", it) }
        enqueue(TaskKind.FETCH, FetchProcessor.payload(itemId, traceId))
    }

    suspend fun enqueueFeed(sourceId: String, traceId: String) {
        enqueue(TaskKind.FETCH, FeedRefreshProcessor.payload(sourceId, traceId))
    }

    /**
     * 进程被杀后的补排（[[D-005]] §4.3 最后一条）。
     *
     * 扫一遍仍为 `PENDING` 的条目重新入队（tasks 的 dedupe 保证不会重复建行），
     * 再按表里是否还有 PENDING 任务决定要不要唤醒 [TaskWorker]。
     * 返回扫到的待抓取条数，供启动日志核对。
     */
    suspend fun reschedulePending(
        items: ItemRepository,
        limit: Int = ItemRepository.PENDING_FETCH_LIMIT,
    ): Int {
        val pending = runCatching { items.pendingForFetch(limit) }.getOrElse {
            Log.w(TAG, "扫描待抓取失败", it)
            return 0
        }
        pending.forEach { enqueueWeb(it.id, it.traceId) }
        if (queue.countPending() > 0) dispatch.schedule(TaskKind.FETCH)
        return pending.size
    }

    private suspend fun enqueue(kind: TaskKind, payload: String) {
        val task = queue.enqueue(kind, payload, now())
        dispatch.schedule(task.kind)
    }

    companion object {
        private const val TAG = "Shiguang/Task"
    }
}
