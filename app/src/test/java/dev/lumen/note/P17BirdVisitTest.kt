package dev.lumen.note

import dev.lumen.note.core.design.BirdMood
import dev.lumen.note.core.design.BirdVisit
import dev.lumen.note.core.design.BirdVisitSchedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P17 · B3：会话级随机访客（纯函数）验收。
 *
 * 钉住四件事：
 * ① 首屏第一次访客的延迟落在 [20s, 40s]；
 * ② 两次访客之间的 gap 落在 [90s, 240s]；
 * ③ `poseAt(now, visitAt)` 的飞入 / 停栖 / 飞离 / 不在场四态边界；
 * ④ 同一 visitAt、同一 now 两次调用输出一致（纯函数，不读全局状态）。
 */
class P17BirdVisitTest {

    private val v = 1_000_000L

    // ---------------------------------------------------------------- ① 首屏延迟

    @Test
    fun `首屏第一次访客延迟落在 20 到 40 秒之间`() {
        assertEquals(20_000L, BirdVisit.FIRST_MIN_MS)
        assertEquals(40_000L, BirdVisit.FIRST_MAX_MS)
        assertEquals(20_000L, BirdVisit.firstVisitDelayMs(0.0))
        assertEquals(30_000L, BirdVisit.firstVisitDelayMs(0.5))
        assertEquals(40_000L, BirdVisit.firstVisitDelayMs(1.0))

        for (i in 0..100) {
            val d = BirdVisit.firstVisitDelayMs(i / 100.0)
            assertTrue("r=$i 的延迟 $d 不在 20–40s", d in BirdVisit.FIRST_MIN_MS..BirdVisit.FIRST_MAX_MS)
        }
        // 越界的随机值按端点夹住，不破坏区间约定
        assertEquals(BirdVisit.FIRST_MIN_MS, BirdVisit.firstVisitDelayMs(-0.5))
        assertEquals(BirdVisit.FIRST_MAX_MS, BirdVisit.firstVisitDelayMs(1.5))
    }

    @Test
    fun `访客之间的 gap 落在 90 到 240 秒之间`() {
        assertEquals(90_000L, BirdVisit.GAP_MIN_MS)
        assertEquals(240_000L, BirdVisit.GAP_MAX_MS)
        assertEquals(90_000L, BirdVisit.nextGapMs(0.0))
        assertEquals(165_000L, BirdVisit.nextGapMs(0.5))
        assertEquals(240_000L, BirdVisit.nextGapMs(1.0))

        for (i in 0..100) {
            val d = BirdVisit.nextGapMs(i / 100.0)
            assertTrue("r=$i 的 gap $d 不在 90–240s", d in BirdVisit.GAP_MIN_MS..BirdVisit.GAP_MAX_MS)
        }
        assertEquals(BirdVisit.GAP_MIN_MS, BirdVisit.nextGapMs(-1.0))
        assertEquals(BirdVisit.GAP_MAX_MS, BirdVisit.nextGapMs(2.0))
    }

    // ---------------------------------------------------------------- ③ 四态边界

    @Test
    fun `poseAt 按 visitAt 划出飞入 停栖 飞离 不在场四态`() {
        val inStart = v - BirdVisit.FLIGHT_MS
        val outStart = v + BirdVisit.STAY_MS
        val outEnd = outStart + BirdVisit.FLIGHT_MS

        assertEquals(BirdMood.ABSENT, BirdVisit.poseAt(inStart - 1, v).mood)

        val firstIn = BirdVisit.poseAt(inStart, v)
        assertEquals(BirdMood.FLING_IN, firstIn.mood)
        assertEquals(0f, firstIn.progress, 0f)
        assertEquals(BirdVisit.wingFrameAt(0L), firstIn.wingFrame)

        val lastIn = BirdVisit.poseAt(v - 1, v)
        assertEquals(BirdMood.FLING_IN, lastIn.mood)
        assertTrue(lastIn.progress < 1f)

        val perched = BirdVisit.poseAt(v, v)
        assertEquals(BirdMood.PERCHED, perched.mood)
        assertEquals(1f, perched.progress, 0f)
        assertEquals(1f, perched.alpha, 0f)
        assertEquals(0, perched.wingFrame)
        assertEquals(BirdMood.PERCHED, BirdVisit.poseAt(v + BirdVisit.STAY_MS - 1, v).mood)

        assertEquals(BirdMood.FLING_OUT, BirdVisit.poseAt(outStart, v).mood)
        assertEquals(BirdMood.FLING_OUT, BirdVisit.poseAt(outEnd - 1, v).mood)
        assertEquals(BirdMood.ABSENT, BirdVisit.poseAt(outEnd, v).mood)
        assertEquals(BirdMood.ABSENT, BirdVisit.poseAt(v + 600_000L, v).mood)

        // wingFrame 继续用现有 wingFrameAt（8Hz），停栖时固定 0
        assertEquals(BirdVisit.wingFrameAt(63L), BirdVisit.poseAt(inStart + 63L, v).wingFrame)
        assertEquals(BirdVisit.wingFrameAt(63L), BirdVisit.poseAt(outStart + 63L, v).wingFrame)
        assertEquals(0, BirdVisit.poseAt(v + 1_000L, v).wingFrame)
    }

    // ---------------------------------------------------------------- ④ 纯函数

    @Test
    fun `同一 visitAt 同 now 同输出 是纯函数`() {
        val nows = listOf(v - BirdVisit.FLIGHT_MS - 1, v - 100L, v, v + 100L, outEndOf(v), v + 1_000_000L)
        for (now in nows) {
            val a = BirdVisit.poseAt(now, v)
            val b = BirdVisit.poseAt(now, v)
            assertEquals(a, b)
            assertEquals(a.hashCode(), b.hashCode())
        }
        // 不同 visitAt 不等于同一答案：答案只由入参决定
        assertTrue(BirdVisit.poseAt(v, v) != BirdVisit.poseAt(v, v + 5_000L))
        // 中间调别的值不影响之前结果
        val before = BirdVisit.poseAt(v, v)
        BirdVisit.poseAt(v + 123L, v + 456L)
        assertEquals(before, BirdVisit.poseAt(v, v))
    }

    private fun outEndOf(visitAt: Long): Long =
        visitAt + BirdVisit.STAY_MS + BirdVisit.FLIGHT_MS

    // ---------------------------------------------------------------- nextClock

    @Test
    fun `nextClockDelayMs 有 visitAt 按阶段边界 飞行 40ms 无 visitAt 最多 1 秒`() {
        val none: Long? = null
        assertEquals(BirdVisit.IDLE_POLL_MS, BirdVisit.nextClockDelayMs(0L, none))
        assertTrue(BirdVisit.nextClockDelayMs(0L, none) <= 1_000L)

        val inStart = v - BirdVisit.FLIGHT_MS
        val outStart = v + BirdVisit.STAY_MS
        assertEquals(40L, BirdVisit.nextClockDelayMs(inStart, v))
        assertEquals(40L, BirdVisit.nextClockDelayMs(v - 1, v))
        assertEquals(1L, BirdVisit.nextClockDelayMs(inStart - 1, v))
        assertEquals(1_000L, BirdVisit.nextClockDelayMs(inStart - 600_000L, v))
        assertEquals(1_000L, BirdVisit.nextClockDelayMs(v, v))
        assertEquals(1L, BirdVisit.nextClockDelayMs(outStart - 1, v))
        assertEquals(40L, BirdVisit.nextClockDelayMs(outStart, v))
        assertEquals(40L, BirdVisit.nextClockDelayMs(outStart + BirdVisit.FLIGHT_MS - 1, v))
        assertEquals(BirdVisit.IDLE_POLL_MS, BirdVisit.nextClockDelayMs(outStart + BirdVisit.FLIGHT_MS, v))
    }

    // ---------------------------------------------------------------- 排期（持久化方案）

    @Test
    fun `首屏无记录用 firstVisitDelayMs 排第一只 有记录重启不重置`() {
        val fresh = BirdVisitSchedule.afterLaunch(1_000L, BirdVisitSchedule.Memory(), random = { 0.5 })
        assertNull(fresh.lastVisitAt)
        assertEquals(1_000L + 30_000L, fresh.nextVisitAt)

        val lo = BirdVisitSchedule.afterLaunch(0L, BirdVisitSchedule.Memory(), random = { 0.0 })
        val hi = BirdVisitSchedule.afterLaunch(0L, BirdVisitSchedule.Memory(), random = { 1.0 })
        assertEquals(20_000L, lo.nextVisitAt)
        assertEquals(40_000L, hi.nextVisitAt)

        // 重启读回已有 nextVisitAt：原样返回，不再 random（不重置）
        var calls = 0
        val again = BirdVisitSchedule.afterLaunch(
            nowMillis = 9_000_000L,
            memory = fresh,
            random = { calls += 1; 0.0 },
        )
        assertEquals(fresh, again)
        assertEquals(0, calls)
    }

    @Test
    fun `访客结束后下一次等于 visitAt 加 nextGapMs`() {
        val next = BirdVisitSchedule.afterVisit(visitAt = 50_000L, random = { 0.5 })
        assertEquals(50_000L, next.lastVisitAt)
        assertEquals(50_000L + 165_000L, next.nextVisitAt)

        val lo = BirdVisitSchedule.afterVisit(visitAt = 0L, random = { 0.0 })
        assertEquals(90_000L, lo.nextVisitAt)
        val hi = BirdVisitSchedule.afterVisit(visitAt = 0L, random = { 1.0 })
        assertEquals(240_000L, hi.nextVisitAt)
    }
}
