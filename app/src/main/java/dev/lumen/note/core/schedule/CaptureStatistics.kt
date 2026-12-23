package dev.lumen.note.core.schedule

/**
 * 统计面（P7：与数据面分离）。
 *
 * 只记账，不写库、不碰条目：`CaptureService` 每处理完一次提交就 [record] 一笔，
 * 设置页/诊断要读就读 [value]。**记账失败绝不影响捕获结果**——它只是一个计数器。
 *
 * 为什么不落表：统计是「这一次运行看见了多少」，重启就归零最诚实；
 * 落库会变成又一张要迁移、要导出的表，而它唯一的用途是看一眼。
 */
class CaptureStatistics {

    data class Snapshot(
        val submitted: Int = 0,
        val saved: Int = 0,
        val duplicates: Int = 0,
        val failed: Int = 0,
        /** 含 URL 的输入拆出来的文字便签条数（P7）。 */
        val splitNotes: Int = 0,
    )

    private val lock = Any()
    private var current = Snapshot()

    val value: Snapshot get() = synchronized(lock) { current }

    /** [outcome] 是 `CaptureService.Result` 的类名归结的单一枚举，避免依赖 capture 包。 */
    fun record(outcome: Outcome, splitNote: Boolean = false) {
        synchronized(lock) {
            current = current.copy(
                submitted = current.submitted + 1,
                saved = current.saved + if (outcome == Outcome.SAVED) 1 else 0,
                duplicates = current.duplicates + if (outcome == Outcome.DUPLICATE) 1 else 0,
                failed = current.failed + if (outcome == Outcome.FAILED) 1 else 0,
                splitNotes = current.splitNotes + if (splitNote) 1 else 0,
            )
        }
    }

    fun reset() {
        synchronized(lock) { current = Snapshot() }
    }

    enum class Outcome { SAVED, DUPLICATE, FAILED, EMPTY }
}
