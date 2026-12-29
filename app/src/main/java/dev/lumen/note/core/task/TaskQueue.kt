package dev.lumen.note.core.task

import dev.lumen.note.core.data.TaskDao
import dev.lumen.note.core.data.TaskEntity
import dev.lumen.note.core.model.Task
import dev.lumen.note.core.model.TaskKind
import dev.lumen.note.core.model.TaskStatus
import java.security.MessageDigest
import java.util.UUID

/**
 * 2.0 · B4：`tasks` outbox 的入队 / 认领 / 状态机。
 *
 * 一行 `TaskEntity` 就是队列本身——不另造内存队列，杀进程后 PENDING 的行还在。
 * 状态流转：
 *
 * ```
 *          enqueue                claimNext             handle 成功
 * (无) ──────────────→ PENDING ──────────────→ RUNNING ─────────────→ DONE
 *                        ↑                          │
 *                        └── 失败 attempts+1 ───────┤  attempts < MAX_ATTEMPTS
 *                                                   └── attempts 用尽 ─────→ DEAD
 * ```
 *
 * 幂等：`dedupeKey = kind.name + ":" + sha256(payload) 小写 hex`，`tasks` 表对它有唯一索引；
 * 先查 [TaskDao.findByDedupe]，查不到才 insert（`INSERT OR IGNORE`，并发时被别的入队抢先
 * 则回查那行，仍返回同一个 id）。同一 URL 入队 10 次 → 只有 1 行、只抓 1 次。
 *
 * 退避：第 attempts 次失败后等 [backoffMs]（30s × 2^(attempts−1)），`nextAt = now + 退避`。
 */
class TaskQueue(private val dao: TaskDao) {

    /** [runNext] 的结果。 */
    sealed interface Outcome {
        /** 当前没有到期的 PENDING 任务。 */
        data object Idle : Outcome

        /** 这一条处理成功，已置 DONE。 */
        data class Succeeded(val task: Task) : Outcome

        /** 处理失败但还剩重试次数：已回 PENDING，`nextAt` 已推后。 */
        data class RetryScheduled(val task: Task, val error: String) : Outcome

        /** 处理失败且 attempts 用尽：已置 DEAD，不再试。 */
        data class Dead(val task: Task, val error: String) : Outcome
    }

    /**
     * 入队一条任务；返回队里这一行对应的 [Task]。
     *
     * 同一 `(kind, payload)` 已存在 → 复用那一行（同一个 id），不会插第二行：
     * - 正在跑（RUNNING）→ 原样返回，不打断它；
     * - 其余（PENDING / DONE / DEAD / FAILED）→ 复位回 PENDING、attempts=0、nextAt=now。
     *   已结束的行再次入队 = 用户点「重试」或启动补排，必须真的重来；
     *   还在退避里的 PENDING 行再次入队也应当立刻可跑。
     * 新插入的行：PENDING、attempts=0、nextAt=now。
     */
    suspend fun enqueue(kind: TaskKind, payload: String, now: Long): Task {
        val key = dedupeKey(kind, payload)
        val existing = dao.findByDedupe(key)
        if (existing != null) {
            if (existing.status == TaskStatus.RUNNING.name) return existing.toModel()
            if (existing.status != TaskStatus.PENDING.name ||
                existing.attempts != 0 ||
                existing.nextAt != now
            ) {
                dao.update(existing.id, TaskStatus.PENDING.name, 0, now, now)
                return existing
                    .copy(status = TaskStatus.PENDING.name, attempts = 0, nextAt = now, updatedAt = now)
                    .toModel()
            }
            return existing.toModel()
        }

        val entity = TaskEntity(
            id = UUID.randomUUID().toString(),
            kind = kind.name,
            payload = payload,
            dedupeKey = key,
            status = TaskStatus.PENDING.name,
            attempts = 0,
            nextAt = now,
            createdAt = now,
            updatedAt = now,
        )
        // INSERT OR IGNORE：并发入队时唯一索引会挡住第二条，返回 -1 → 回查已有那行。
        if (dao.insert(entity) == -1L) {
            return dao.findByDedupe(key)?.toModel() ?: entity.toModel()
        }
        return entity.toModel()
    }

    /**
     * 认领一条到期的 PENDING（[TaskDao.claimNext] 事务内已置 RUNNING），
     * 经 [router] 找 Processor → [Processor.handle] → 按结果落状态。
     *
     * 没到期 / 没 PENDING → [Outcome.Idle]；处理器缺路由 → 按失败照常走重试计数。
     */
    suspend fun runNext(now: Long, router: ContentRouter): Outcome {
        val claimed = dao.claimNext(now) ?: return Outcome.Idle
        val task = claimed.toModel()
        val processor = router.resolve(task.kind, task.payload)
        val result: Result<Unit> = if (processor == null) {
            Result.failure(
                IllegalStateException(
                    "没有能处理这条任务的 Processor：kind=${claimed.kind} " +
                        "contentType=${ContentRouter.contentTypeOf(claimed.payload)}"
                )
            )
        } else {
            try {
                processor.handle(claimed.payload)
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

        if (result.isSuccess) {
            dao.update(claimed.id, TaskStatus.DONE.name, claimed.attempts, claimed.nextAt, now)
            return Outcome.Succeeded(task.copy(status = TaskStatus.DONE))
        }

        val failure = result.exceptionOrNull()
        val error = failure?.message ?: "未知错误"
        val attempts = claimed.attempts + 1
        val permanent = failure is PermanentTaskFailure
        if (!permanent && attempts < MAX_ATTEMPTS) {
            val nextAt = now + backoffMs(attempts)
            dao.update(claimed.id, TaskStatus.PENDING.name, attempts, nextAt, now)
            return Outcome.RetryScheduled(
                task.copy(status = TaskStatus.PENDING, attempts = attempts, nextAt = nextAt),
                error,
            )
        }
        dao.update(claimed.id, TaskStatus.DEAD.name, attempts, claimed.nextAt, now)
        return Outcome.Dead(task.copy(status = TaskStatus.DEAD, attempts = attempts), error)
    }

    /** 读一行（测试/调试用）。 */
    suspend fun find(id: String): Task? = dao.find(id)?.toModel()

    /** 队里还有多少条 PENDING（启动补排据此决定要不要唤醒 Worker）。 */
    suspend fun countPending(): Int = dao.countByStatus(TaskStatus.PENDING.name)

    companion object {
        /** 同一条任务最多试几次（含第一次）；用尽后 DEAD。 */
        const val MAX_ATTEMPTS = 3

        /** 第一次重试的退避起点（毫秒）。 */
        const val BACKOFF_BASE_MS = 30_000L

        /** `kind.name + ":" + sha256(payload)`（小写 hex）——`tasks.dedupeKey` 唯一索引。 */
        fun dedupeKey(kind: TaskKind, payload: String): String = kind.name + ":" + sha256Hex(payload)

        fun sha256Hex(text: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

        /** 第 [attempts] 次失败后的退避：30s、60s、120s…（30s × 2^(attempts−1)）。 */
        fun backoffMs(attempts: Int): Long =
            BACKOFF_BASE_MS shl (attempts - 1).coerceAtLeast(0)
    }
}

private fun TaskEntity.toModel(): Task = Task(
    id = id,
    kind = TaskKind.valueOf(kind),
    payload = payload,
    status = TaskStatus.valueOf(status),
    attempts = attempts,
    nextAt = nextAt,
)
