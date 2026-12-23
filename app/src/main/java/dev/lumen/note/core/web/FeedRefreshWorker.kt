package dev.lumen.note.core.web

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.lumen.note.ShiguangApp
import dev.lumen.note.core.rss.FeedRefreshPipeline
import java.util.concurrent.TimeUnit

/**
 * P9：订阅信源刷新的入队口。
 *
 * 和 [FetchQueue] 同一套模式（唯一任务名 + KEEP + 有网才跑 + 指数退避），
 * 差别只有两个：输入键是 `sourceId`（不是 itemId），以及**不写 capture_attempts**
 * ——那张表的外键要求 itemId 是 items 的行，信源不是 items 的行，写不进去。
 * 状态落 `feed_sources.lastState/lastError`。
 */
class FeedRefreshQueue(private val context: Context) {

    suspend fun enqueue(sourceId: String): Result<Unit> = runCatching {
        WorkManager.getInstance(context).enqueueUniqueWork(
            uniqueNameOf(sourceId),
            ExistingWorkPolicy.KEEP,
            request(sourceId),
        )
        Unit
    }.onFailure { Log.w(TAG, "订阅源入队失败 source=$sourceId", it) }

    companion object {
        private const val TAG = "Shiguang/Net"
        private const val KEY_SOURCE_ID = "sourceId"

        fun uniqueNameOf(sourceId: String): String = "feed-$sourceId"

        fun request(sourceId: String) =
            OneTimeWorkRequestBuilder<FeedRefreshWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
                .setInputData(Data.Builder().putString(KEY_SOURCE_ID, sourceId).build())
                .build()

        fun sourceIdOf(input: Data): String? = input.getString(KEY_SOURCE_ID)
    }
}

/** P9：订阅刷新 Worker——薄壳，逻辑全在 [FeedRefreshPipeline]。 */
class FeedRefreshWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val sourceId = FeedRefreshQueue.sourceIdOf(inputData) ?: return Result.failure()
        val app = applicationContext as? ShiguangApp ?: return Result.failure()
        val container = ShiguangApp.containerOrNull(app) ?: return Result.failure()
        val outcome = runCatching { container.feedRefreshPipeline.refresh(sourceId) }.getOrElse {
            Log.e(TAG, "订阅刷新抛异常 source=$sourceId", it)
            return Result.failure()
        }
        return when (outcome) {
            is FeedRefreshPipeline.Outcome.Refreshed,
            FeedRefreshPipeline.Outcome.SourceGone -> Result.success()
            is FeedRefreshPipeline.Outcome.Failed ->
                if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val TAG = "Shiguang/Net"
    }
}
