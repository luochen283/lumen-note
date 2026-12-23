package dev.lumen.note.core.web

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.lumen.note.ShiguangApp

/**
 * 抓取任务（[[D-005]] §4.3）。
 *
 * 这个类**刻意做成一个薄壳**：取 inputData → 找到容器 → 调 [FetchPipeline] →
 * 把结果翻成 `Result.retry()` / `Result.success()` / `Result.failure()`。
 * 所有分支都在 [FetchPipeline] 里，因为它才是能被单测覆盖的部分；
 * WorkManager 的运行环境在 JVM 单测里起不来，逻辑写在这里等于不可测。
 *
 * 三种返回的含义（[[D-005]] §5.2 重试那一行）：
 * - `retry()`：超时、IO、5xx。WorkManager 按指数退避（30s 起）重排，最多 3 次。
 * - `failure()`：4xx、页面太大、不是 HTML、抽不出正文。**重试一次结果也一样**，
 *   再试三次只是白耗电。注意 `failure` 只是「这次任务结束」，
 *   条目本身的 `captureState` 已经是 `FAILED`，用户能看见原因。
 * - `success()`：抓到了，或条目已经不存在（正常路径，不是错误）。
 */
class FetchSnapshotWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        // 缺 itemId 说明这条 WorkRequest 不是我们排的（或 Data 被清了）。
        // 直接 failure，不 retry：参数错了重试一百次还是错。
        val itemId = FetchQueue.itemIdOf(inputData)
            ?: return fail("inputData 缺 itemId", null)
        val traceId = FetchQueue.traceIdOf(inputData) ?: "-"

        // 容器没起来（WorkManager 在 Application.onCreate 之后才跑，理论上一定有了；
        // 但测试里手动构造 Worker 时可能没有）。没有容器就没法抓，直接 failure，
        // 不 retry——重试一百次容器也还是不会出现。
        val container = ShiguangApp.containerOrNull(applicationContext as? ShiguangApp ?: return fail("不是 ShiguangApp", itemId))
            ?: return fail("容器未初始化", itemId)

        val outcome = runCatching { container.fetchPipeline.runFor(itemId) }
            .getOrElse { t ->
                Log.e(TAG, "抓取管线抛异常 item=$itemId trace=$traceId", t)
                return Result.failure()
            }

        // 由 [FetchRetry] 决定，而不是在这里现写 when。
        // 这段原本写着「WorkManager 自己会在超过 3 次后放弃」——**那是错的**，
        // WorkManager 没有内建次数上限，返回 retry() 就会一直重排。详见 K19。
        return when (FetchRetry.decide(outcome, runAttemptCount)) {
            FetchRetry.Decision.Done -> {
                Log.i(TAG, "抓取结束 item=$itemId trace=$traceId outcome=$outcome")
                Result.success()
            }

            FetchRetry.Decision.Retry -> {
                val failed = outcome as FetchPipeline.Outcome.Failed
                Log.w(
                    TAG,
                    "抓取失败将重试 item=$itemId trace=$traceId code=${failed.code} " +
                        "http=${failed.httpStatus} attempt=${runAttemptCount + 1}/${FetchRetry.MAX_ATTEMPTS}",
                )
                Result.retry()
            }

            FetchRetry.Decision.GiveUp -> {
                val failed = outcome as? FetchPipeline.Outcome.Failed
                Log.w(
                    TAG,
                    "抓取失败不再重试 item=$itemId trace=$traceId code=${failed?.code} " +
                        "http=${failed?.httpStatus} retryable=${failed?.retryable} attempt=${runAttemptCount + 1}",
                )
                Result.failure()
            }
        }
    }

    private fun fail(reason: String, itemId: String?): Result {
        Log.e(TAG, "任务参数异常：$reason item=$itemId")
        return Result.failure()
    }

    companion object {
        private const val TAG = "Shiguang/Net"
    }
}
