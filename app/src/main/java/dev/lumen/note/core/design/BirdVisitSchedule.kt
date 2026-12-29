package dev.lumen.note.core.design

/**
 * P17 · B3：会话级随机访客的「排期」纯函数（不碰 DataStore，可单测）。
 *
 * 持久化只两个档案字段（UserPrefs 加、PrefsStore 存）：
 * - `birdLastVisitAt: Long?`：上一只访客的**停栖开始**绝对时刻；
 * - `birdNextVisitAt: Long?`：下一只访客的**停栖开始**绝对时刻。
 *
 * 规则：
 * - 启动无记录 → `birdNextVisitAt = now + firstVisitDelayMs(random())`（首屏 20–40 秒必现）；
 * - 一次访客走完 → `birdLastVisitAt = visitAt`，`birdNextVisitAt = visitAt + nextGapMs(random())`；
 * - 重启读回有 `birdNextVisitAt` → 原样用，**不重置**；
 * - `random: () -> Double` 由调用方注入（测试里给固定值）。
 *
 * 调用方：`TimelineScreen` 的时钟拿到 `birdNextVisitAt` 当 visitAt 传给
 * `BirdVisit.poseAt(nowMillis, visitAt)`；`BirdVisit.nextClockDelayMs(nowMillis, visitAt)`
 * 算下一次唤醒。写回值由 PrefsStore 的 suspend setter 落盘。
 */
object BirdVisitSchedule {

    /** 从 DataStore 读回来的两个 Long? 的纯快照。 */
    data class Memory(
        val lastVisitAt: Long? = null,
        val nextVisitAt: Long? = null,
    )

    /** 启动时：无记录才排第一只（[BirdVisit.firstVisitDelayMs]）；有记录原样返回（重启不重置）。 */
    fun afterLaunch(nowMillis: Long, memory: Memory, random: () -> Double): Memory {
        if (memory.nextVisitAt != null) return memory
        return memory.copy(nextVisitAt = nowMillis + BirdVisit.firstVisitDelayMs(random()))
    }

    /** 一次访客走完（[visitAt] 是它停栖开始的时刻）：下一次 = visitAt + 间距。 */
    fun afterVisit(visitAt: Long, random: () -> Double): Memory =
        Memory(
            lastVisitAt = visitAt,
            nextVisitAt = visitAt + BirdVisit.nextGapMs(random()),
        )
}
