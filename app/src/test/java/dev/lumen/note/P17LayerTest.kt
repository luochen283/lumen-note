package dev.lumen.note

import dev.lumen.note.core.design.DOOR_BOTTOM_STEP_COUNT
import dev.lumen.note.core.design.DOOR_BOTTOM_STEP_WEIGHTS
import dev.lumen.note.core.design.doorBottomStepBands
import dev.lumen.note.core.design.ivyBerryCount
import dev.lumen.note.core.design.ivyPeekDepth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P17 / F1、F2 纯函数回归（JVM，无 Compose/Robolectric 依赖）。
 *
 * 守住这一轮的两条可计算口径：
 * - F1：门板底部 6 级台阶、5 个间距递减（1.0 → 0.6）；
 * - F2：贴边藤带深度按圆角内收 2dp（16dp 圆角 → 14dp，上限 22dp）、果子 0–2 三态。
 *
 * 画出来能不能数出 6 级、叶果位置好不好看仍要真机看；
 * 这些用例只防止以后又把口径改回去。
 */
class P17LayerTest {

    @Test
    fun `F1 门板底部是 6 级台阶且间距递减`() {
        assertEquals("验收判据：深浅两套主题都能数出 6 级", 6, DOOR_BOTTOM_STEP_COUNT)
        assertEquals("6 级台阶之间 5 个间距", 5, DOOR_BOTTOM_STEP_WEIGHTS.size)
        assertEquals("最上一级最宽", 1.0f, DOOR_BOTTOM_STEP_WEIGHTS.first(), 0.0001f)
        assertEquals("越往下越密", 0.6f, DOOR_BOTTOM_STEP_WEIGHTS.last(), 0.0001f)
        for (i in 1 until DOOR_BOTTOM_STEP_WEIGHTS.size) {
            assertTrue(
                "权重应逐级递减：${DOOR_BOTTOM_STEP_WEIGHTS[i - 1]} > ${DOOR_BOTTOM_STEP_WEIGHTS[i]}",
                DOOR_BOTTOM_STEP_WEIGHTS[i] < DOOR_BOTTOM_STEP_WEIGHTS[i - 1],
            )
        }
    }

    @Test
    fun `F1 门底台阶切分覆盖全高且越往下越密`() {
        val bands = doorBottomStepBands(top = 0f, bottom = 10f)
        assertEquals("6 级台阶", 6, bands.size)
        assertEquals("从门板底区起点开始", 0f, bands.first().first, 0.0001f)
        var y = 0f
        bands.forEach { (top, height) ->
            assertEquals("各级首尾相接", y, top, 0.0001f)
            assertTrue("每级高度为正：$height", height > 0f)
            y += height
        }
        assertEquals("要一直铺到门板底", 10f, y, 0.0001f)
        // 前 5 级按权重 1.0→0.6 逐级变窄；第 6 级是 0.6 的收口，与前一级等高。
        for (i in 1 until bands.size - 1) {
            assertTrue(
                "越往下越密：${bands[i].second} < ${bands[i - 1].second}",
                bands[i].second < bands[i - 1].second,
            )
        }
        assertEquals(
            "最后两级等高（第 6 级是收口）",
            bands[bands.size - 2].second,
            bands.last().second,
            0.0001f,
        )
        assertTrue("没有高度就不画", doorBottomStepBands(top = 10f, bottom = 10f).isEmpty())
    }

    @Test
    fun `F2 贴边藤带深度按圆角内收 2dp 且不超过 22dp`() {
        // 卡片圆角 16dp → 14dp（旧值 22dp 会压进卡片内容区、盖到「关联 n 篇」）。
        assertEquals(14f, ivyPeekDepth(1f), 0.0001f)
        assertEquals("密度换算：2x 屏翻倍", 28f, ivyPeekDepth(2f), 0.0001f)
        assertEquals("自定义圆角：8dp − 2dp", 6f, ivyPeekDepth(1f, cornerRadiusDp = 8f), 0.0001f)
        assertEquals("上限仍是 22dp", 22f, ivyPeekDepth(1f, cornerRadiusDp = 40f), 0.0001f)
        assertEquals("极小圆角不出现负数", 0f, ivyPeekDepth(1f, cornerRadiusDp = 0f), 0.0001f)
    }

    @Test
    fun `F2 果子只取 0 到 2 且三态都会出现`() {
        val seen = mutableSetOf<Int>()
        for (seed in -2000..2000) {
            val n = ivyBerryCount(seed)
            assertTrue("种子 $seed 的果子数 $n 越界", n in 0..2)
            seen += n
        }
        assertEquals("三态 0 / 1 / 2 都要出现", setOf(0, 1, 2), seen)
        assertEquals("同一 seed 结果稳定", ivyBerryCount(42), ivyBerryCount(42))
    }
}
