package dev.lumen.note.core.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 2.0 · B4：任务 outbox 表（`tasks`，Room v5）。
 *
 * 一行 = 一件待做的事，也同时是「队列本身」——不另造内存队列：
 * 断电、杀进程之后 `PENDING` 的行还在，下一轮自动续跑（判据：杀进程重启后 PENDING 自动续跑）。
 *
 * `dedupeKey` 唯一索引 = 幂等：`kind + payload.hash`（SHA-256 十六进制）。
 * 同一 URL 连续入队 10 次只留 1 行（`INSERT OR IGNORE` 命中唯一索引即复用），
 * 实际抓取 1 次。
 *
 * `status` 取 [dev.lumen.note.core.model.TaskStatus] 的名字（字符串存库）。
 * `attempts` 是已经试过的次数；`nextAt` 是下一次可以开始做的绝对时刻（毫秒）。
 * `payload` 是 JSON 字符串——解释权归对应 `Processor`，本表不拆列。
 */
@Entity(
    tableName = "tasks",
    indices = [
        Index(value = ["dedupeKey"], unique = true),
        Index(value = ["status", "nextAt"]),
    ],
)
data class TaskEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val payload: String,
    /** `kind + ":" + sha256(payload)`，唯一索引挡住重复入队。 */
    val dedupeKey: String,
    val status: String,
    val attempts: Int = 0,
    val nextAt: Long,
    val createdAt: Long,
    val updatedAt: Long,
)
