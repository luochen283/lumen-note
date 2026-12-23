package dev.lumen.note.core.web

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import dev.lumen.note.core.model.AttemptStage
import dev.lumen.note.core.model.AttemptStatus
import dev.lumen.note.core.model.CaptureAttempt
import dev.lumen.note.core.model.CaptureLogRepository
import dev.lumen.note.core.model.ItemRepository
import java.util.concurrent.TimeUnit

/**
 * 抓取任务的入队口（[[D-005]] §4.3）。
 *
 * 三件事，缺一不可：
 *
 * 1. **写一行 `ENQUEUED` attempt**。不写的话，一条卡在排队里的链接在详情页会显示
 *    「抓取记录：空」，看起来像什么都没发生；写了才知道「排上了，只是没轮到」。
 * 2. **`uniqueName = "fetch-" + itemId` + `KEEP`**。同一个条目被反复入队时只保留第一个：
 *    用户点三次「重试」不该发三次请求。为什么不用 `REPLACE`：正在跑的那次会被掐断，
 *    而它可能已经写完快照、只差回写 DB，掐断等于白干一次。
 * 3. **约束 `NetworkType.CONNECTED`**。没有网时让任务等着，
 *    而不是让 Worker 立刻跑一遍、立刻失败、立刻消耗一次重试次数。
 *
 * **不在这里做重试计数**：交给 WorkManager 的 `runAttemptCount`，
 * 自己再记一份必然与它不一致。
 */
class FetchQueue(
    private val context: Context,
    private val logs: CaptureLogRepository,
    private val now: () -> Long = System::currentTimeMillis,
) {

    /**
     * 入队一条抓取。
     *
     * 返回 `Result` 而不是抛：入队失败（WorkManager 未初始化、DB 只读）不该
     * 让「链接已经存下来了」这件事变成用户可见的失败。
     */
    suspend fun enqueue(itemId: String, traceId: String): Result<Unit> = runCatching {
        logs.append(
            CaptureAttempt(
                itemId = itemId,
                traceId = traceId,
                stage = AttemptStage.ENQUEUED,
                status = AttemptStatus.OK,
                startedAt = now(),
            )
        )
        WorkManager.getInstance(context).enqueueUniqueWork(
            uniqueNameOf(itemId),
            ExistingWorkPolicy.KEEP,
            request(itemId, traceId),
        )
        // `enqueueUniqueWork` 返回 Operation，不加这一行 runCatching 会被推成 Result<Operation>，
        // 与声明的 Result<Unit> 不符。返回值我们本来也不用。
        Unit
    }.onFailure {
        Log.w(TAG, "入队失败 item=$itemId trace=$traceId", it)
    }

    companion object {
        private const val TAG = "Shiguang/Net"

        fun uniqueNameOf(itemId: String): String = "fetch-$itemId"

        private const val KEY_ITEM_ID = "itemId"
        private const val KEY_TRACE_ID = "traceId"

        /** 退避起点 30s，指数增长（[[D-005]] §4.3）。 */
        private const val BACKOFF_SECONDS = 30L

        fun request(itemId: String, traceId: String) =
            OneTimeWorkRequestBuilder<FetchSnapshotWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    BACKOFF_SECONDS,
                    TimeUnit.SECONDS,
                )
                .setInputData(
                    Data.Builder()
                        .putString(KEY_ITEM_ID, itemId)
                        .putString(KEY_TRACE_ID, traceId)
                        .build()
                )
                .build()

        fun itemIdOf(input: Data): String? = input.getString(KEY_ITEM_ID)

        fun traceIdOf(input: Data): String? = input.getString(KEY_TRACE_ID)
    }
}

/**
 * 进程被杀后的补排（[[D-005]] §4.3 最后一条）。
 *
 * 为什么需要它：WorkManager 的调度是持久的，但「条目已写 `PENDING`」与
 * 「任务已入队」不是同一个事务。如果进程恰好在两者之间被杀，库里就留下一条
 * 永远没人抓的 `PENDING`——它在列表里会一直显示「待抓取」，看起来像卡住了。
 *
 * 上限用 [ItemRepository.PENDING_FETCH_LIMIT]：攒了几百条时一次性全排进去，
 * 会在冷启动瞬间触发几百次 WorkManager 写库。剩下的下一轮再扫。
 *
 * 返回实际补排的条数，供启动日志核对。
 */
suspend fun reschedulePendingFetches(
    items: ItemRepository,
    queue: FetchQueue,
    limit: Int = ItemRepository.PENDING_FETCH_LIMIT,
): Int {
    val pending = runCatching { items.pendingForFetch(limit) }.getOrElse {
        Log.w("Shiguang/Net", "扫描待抓取失败", it)
        return 0
    }
    var count = 0
    pending.forEach { item ->
        queue.enqueue(item.id, item.traceId).onSuccess { count += 1 }
    }
    return count
}
