package dev.lumen.note.core.model

/**
 * 2.0 · B4：事件驱动管线的统一任务信封。
 *
 * 2.0 之前抓取入口分散在三处直接调 `FetchQueue` / 调度器，失败只写日志、没有统一状态。
 * 这一组类型把「一件待做的事」变成可持久化、可重试、可去重的一行：
 *
 * - [TaskKind]：能入队的活（抓取网页 / 写快照 / 分类 / 建索引）。
 * - [TaskStatus]：`PENDING`（等了）→ `RUNNING`（在做）→ `DONE` / `FAILED`（可再试）/ `DEAD`（不再试）。
 * - [Task]：信封本体。`payload` 是 JSON 字符串，内容由 [TaskKind] 对应的
 *   `Processor` 解释（不让调用方写 `when` 瀑布——那是 `Router` 的活）。
 *
 * 纯数据，不依赖 Room / Android；Room 行由 `core.data.TaskEntity` 承载，映射在
 * `TaskQueueImpl` 里做。
 */
enum class TaskKind {
    FETCH,
    SNAPSHOT,
    CLASSIFY,
    INDEX,
}

enum class TaskStatus {
    PENDING,
    RUNNING,
    DONE,
    FAILED,
    DEAD,
}

data class Task(
    val id: String,
    val kind: TaskKind,
    /** JSON 字符串。约定：对象形态，至少带 `contentType`（Router 按它挑 Processor）。 */
    val payload: String,
    val status: TaskStatus = TaskStatus.PENDING,
    val attempts: Int = 0,
    val nextAt: Long = 0L,
)
