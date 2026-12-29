package dev.lumen.note.core.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 2.0 · B1：导入作业（`import_jobs`）。
 *
 * 一行 = 一次「开始过但还没收尾」的导入。字段与 `P17-plan/2.0-计划.md` §B1 一致：
 * `id, uri, sha256, schema, total, done, status, createdAt, updatedAt`。
 *
 * `status` 取 `ImportJobStatus` 的名字（字符串存库，理由同 ThemeMode）：
 * - `RUNNING`：进行中（进程被杀后仍是它）→ 启动时据此弹「继续导入 / 放弃并清理」。
 * - `DONE`：已收尾（比对 counts 通过）。
 * - `FAILED`：校验不过或在某一批失败；`done` 保留最后一次提交的进度。
 * - `ABANDONED`：用户放弃并清理。
 *
 * `uri` 是 SAF 给的 `content://…`，只当字符串存；续读时再 `openInputStream`，不拿它拼路径。
 */
@Entity(tableName = "import_jobs")
data class ImportJobEntity(
    @PrimaryKey val id: String,
    val uri: String,
    /** 源文件的 sha256（导入时算），续读时先验它，防「同一个 uri 换了文件」。 */
    val sha256: String,
    val schema: Int,
    /** 这份文件一共要写多少行（categories + classifierRules + items）。 */
    val total: Int,
    /** 已提交的行数（= 已完成批次的累计）。 */
    val done: Int,
    val status: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/**
 * 2.0 · B1：导入批次（`import_batches`）。
 *
 * 每提交一个事务（200 条）就写一行 checkpoint：`import_jobs.done` 是「一共到哪」，
 * 这张表是「哪几批确实提交过」的审计。两处对不上说明上一次写在事务中间被杀——
 * 以事务为准：没写进来的批次会从 `done` 继续重放（幂等）。
 */
@Entity(
    tableName = "import_batches",
    foreignKeys = [
        ForeignKey(
            entity = ImportJobEntity::class,
            parentColumns = ["id"],
            childColumns = ["jobId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["jobId"])],
)
data class ImportBatchEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val jobId: String,
    /** 从 0 开始的批次序号（`rowStart = batchIndex * BATCH_SIZE`）。 */
    val batchIndex: Int,
    /** 这一批提交了多少行。 */
    val rowCount: Int,
    val committedAt: Long,
)

/** `import_jobs.status` 的取值名（字符串存库）。 */
object ImportJobStatus {
    const val RUNNING = "RUNNING"
    const val DONE = "DONE"
    const val FAILED = "FAILED"
    const val ABANDONED = "ABANDONED"
}
