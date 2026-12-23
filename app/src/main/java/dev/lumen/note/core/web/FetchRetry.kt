package dev.lumen.note.core.web

/**
 * 抓取结果 → Worker 返回值的判定（[[D-005]] §5.2「重试」那一行）。
 *
 * **为什么要单独抽出来**（[[D-006]] K19）：我最初把这段写在 Worker 里，并注释
 * 「WorkManager 自己会在超过最大次数（3）后放弃」。那句话是错的——WorkManager
 * **没有内建的次数上限**，只要 `doWork()` 返回 `Result.retry()`，它就会按退避策略
 * 一直重排下去。一条永远超时的链接会在后台无限重试，耗电且没有任何出口。
 *
 * 抽成纯函数之后有第二个好处：Worker 要 WorkManager 运行环境才能构造，
 * JVM 单测里起不来；而「第几次该放弃」正是最容易数错的地方。抽出来就能直接断言。
 */
object FetchRetry {

    /**
     * 同一条抓取最多跑几次（含第一次）。
     *
     * 3 这个数来自 [[D-005]] §4.3「最多 3 次」。**实现必须自己数**，
     * 因为框架不数；靠 `runAttemptCount` 判，而不是自己记一个计数器——
     * 自己记的那份在进程重启后会归零，与 WorkManager 的实际次数对不上。
     */
    const val MAX_ATTEMPTS = 3

    sealed interface Decision {
        /** 任务正常结束（抓到了，或条目已不存在）。 */
        data object Done : Decision

        /** 值得再试，且还有次数。 */
        data object Retry : Decision

        /** 不再重试：要么这类失败重试也没用，要么次数已经用完。 */
        data object GiveUp : Decision
    }

    /**
     * @param attemptsSoFar 本次之前的尝试次数，即 Worker 的 `runAttemptCount`
     *   （首跑为 0）。判据 `attemptsSoFar + 1 >= MAX_ATTEMPTS` 的含义是
     *   「这一次算进去之后已经用满了」，所以最后一次不再要求重试。
     */
    fun decide(outcome: FetchPipeline.Outcome, attemptsSoFar: Int): Decision = when (outcome) {
        FetchPipeline.Outcome.Saved, FetchPipeline.Outcome.ItemGone -> Decision.Done
        is FetchPipeline.Outcome.Failed -> when {
            !outcome.retryable -> Decision.GiveUp
            attemptsSoFar + 1 >= MAX_ATTEMPTS -> Decision.GiveUp
            else -> Decision.Retry
        }
    }
}
