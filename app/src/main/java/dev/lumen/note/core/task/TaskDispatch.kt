package dev.lumen.note.core.task

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import dev.lumen.note.core.model.TaskKind
import java.util.concurrent.TimeUnit

/**
 * 2.0 · B4：队列 → WorkManager 的唤醒口。
 *
 * 队列本身在 `tasks` 表里（持久、可重试），WorkManager 只负责「有活就唤醒」
 * [TaskWorker]。把这一层抽成接口，是为了让 [IngestionRouter] / `CaptureService`
 * 的 JVM 单测可以数调用次数，而不是真的起 WorkManager。
 */
interface TaskDispatch {
    /** 排一次唤醒；同 kind 已有待跑的 Wake 请求时 KEEP（不掐断正在跑的那次）。 */
    fun schedule(kind: TaskKind)
}

/** [TaskDispatch] 的生产实现：唯一名按 kind 分，有网才跑，指数退避 30s 起。 */
class WorkManagerTaskDispatch(private val context: Context) : TaskDispatch {

    override fun schedule(kind: TaskKind) {
        val request = OneTimeWorkRequestBuilder<TaskWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            TaskWorker.uniqueNameOf(kind),
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    companion object {
        /** 退避起点 30s，指数增长（与旧 FetchQueue 的 WorkManager 退避口径一致）。 */
        private const val BACKOFF_SECONDS = 30L
    }
}
