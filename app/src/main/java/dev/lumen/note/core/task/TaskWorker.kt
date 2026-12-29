package dev.lumen.note.core.task

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.lumen.note.ShiguangApp
import dev.lumen.note.core.model.TaskKind

/**
 * 2.0 · B4：`tasks` outbox 的 WorkManager 薄壳。
 *
 * 只做「有活就唤醒」：每次被唤起舞 [TaskQueue.runNext]，直到队列空闲或本次预算用完。
 * 认领 / 路由 / 状态机 / 退避全在 [TaskQueue] 里，这里不写业务分支。
 *
 * 直接用 AppContainer 的单例 [dev.lumen.note.AppContainer.taskQueue] / [dev.lumen.note.AppContainer.taskRouter]，
 * 不再现拼一份——否则每次唤醒都是新的路由器实例，接线改动两处会对不上。
 *
 * 若这一轮里出现过「失败但还剩次数」的任务（[TaskQueue.Outcome.RetryScheduled]），
 * 返回 [Result.retry] 让 WorkManager 按 30s 起的指数退避再唤一次；队列空闲则正常结束。
 * WorkManager 的唯一名按 kind 分：[uniqueNameOf]。
 */
class TaskWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? ShiguangApp ?: return Result.failure()
        val container = ShiguangApp.containerOrNull(app) ?: return Result.failure()
        val queue = container.taskQueue
        val router = container.taskRouter

        var ran = 0
        var retryScheduled = false
        while (ran < MAX_PER_RUN) {
            val outcome = try {
                queue.runNext(System.currentTimeMillis(), router)
            } catch (t: Throwable) {
                Log.w(TAG, "TaskWorker runNext 异常", t)
                return Result.failure()
            }
            when (outcome) {
                TaskQueue.Outcome.Idle -> break
                is TaskQueue.Outcome.RetryScheduled -> {
                    ran += 1
                    retryScheduled = true
                }

                is TaskQueue.Outcome.Succeeded, is TaskQueue.Outcome.Dead -> ran += 1
            }
        }
        return if (retryScheduled) Result.retry() else Result.success()
    }

    companion object {
        private const val TAG = "Shiguang/Task"
        private const val MAX_PER_RUN = 10

        /** WorkManager 唯一名：按 kind 分，不再让三种任务共用同名。 */
        fun uniqueNameOf(kind: TaskKind): String = "task-" + kind.name.lowercase()
    }
}
