package dev.lumen.note

import dev.lumen.note.core.data.ThemeMode
import dev.lumen.note.core.design.BirdSprite
import dev.lumen.note.core.design.BirdVisit
import dev.lumen.note.core.design.CrowSprite
import dev.lumen.note.feature.timeline.VISIT_BIRD_WIDTH_DP
import dev.lumen.note.ui.theme.resolveDarkTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P13 纯逻辑回归（JVM，无 Compose/Robolectric 依赖）。
 *
 * 主要守住本轮来自真机反馈的可计算口径：
 * - 鸟彩蛋的可见尺寸/周期，以及主题模式 → 深色的判定。
 *
 * 视觉观感、字体、门牌/藤蔓/灯的实际渲染仍必须真机看；这些用例只能防止
 * 「为了修图又退回旧尺寸/旧边界」。
 */
class P13LayerTest {

    @Test
    fun `P13 鸟彩蛋比旧版大且周期为三分钟`() {
        assertEquals(180_000L, BirdVisit.PERIOD_MS)
        assertEquals(8_000L, BirdVisit.STAY_MS)
        assertEquals(640L, BirdVisit.FLIGHT_MS)
        assertEquals("乌鸦源贴图 96×48", 96, CrowSprite.WIDTH)
        assertEquals("乌鸦源贴图 96×48", 48, CrowSprite.HEIGHT)
        assertEquals("小鸟源贴图 96×48", 96, BirdSprite.WIDTH)
        assertEquals("小鸟源贴图 96×48", 48, BirdSprite.HEIGHT)
        assertEquals("显示宽度 30dp（旧 20dp）", 30f, VISIT_BIRD_WIDTH_DP, 0.01f)
        assertEquals("F5：翅膀两帧", 2, CrowSprite.FRAMES)
        assertEquals("F5：翅膀两帧", 2, BirdSprite.FRAMES)
    }

    @Test
    fun `显式深浅主题不受系统深浅影响`() {
        assertTrue(resolveDarkTheme(ThemeMode.DARK, systemInDarkTheme = false))
        assertTrue(resolveDarkTheme(ThemeMode.DARK, systemInDarkTheme = true))
        assertFalse(resolveDarkTheme(ThemeMode.LIGHT, systemInDarkTheme = false))
        assertFalse(resolveDarkTheme(ThemeMode.LIGHT, systemInDarkTheme = true))
        assertTrue(resolveDarkTheme(ThemeMode.SYSTEM, systemInDarkTheme = true))
        assertFalse(resolveDarkTheme(ThemeMode.SYSTEM, systemInDarkTheme = false))
    }
}
