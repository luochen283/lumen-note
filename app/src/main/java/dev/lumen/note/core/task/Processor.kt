package dev.lumen.note.core.task

/**
 * 2.0 · B4：一件任务的执行体。
 *
 * 每个 `TaskKind` 的实现只回答「拿到 payload 这一件事做成了没有」：
 * - 返回 `Result.success(Unit)` → 队列把这一行标 DONE；
 * - 返回 `Result.failure(...)`（或抛异常，由 [TaskQueue.runNext] 兜住）→ attempts+1，
 *   还要试就 PENDING + 退避，次数用尽则 DEAD。
 *
 * 它不知道自己是第几次跑、也不用写 `when (kind)`：选哪个 Processor 是 [ContentRouter] 的事。
 */
interface Processor {
    suspend fun handle(payload: String): Result<Unit>
}

/**
 * 「这一类失败重试也没用」——[Processor] 返回/抛出它，[TaskQueue] 直接置 DEAD，
 * 不再走 30s×2^(n−1) 的退避重试（例如 4xx、页太大、抽不出正文，见 K19）。
 */
class PermanentTaskFailure(message: String, cause: Throwable? = null) : Exception(message, cause)
