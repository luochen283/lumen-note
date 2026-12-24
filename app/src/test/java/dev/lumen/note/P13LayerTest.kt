package dev.lumen.note

import androidx.compose.ui.geometry.Offset
import dev.lumen.note.core.data.ThemeMode
import dev.lumen.note.core.design.BirdSprite
import dev.lumen.note.core.design.BirdVisit
import dev.lumen.note.core.design.CrowSprite
import dev.lumen.note.feature.timeline.VISIT_BIRD_WIDTH_DP
import dev.lumen.note.feature.timeline.deleteStumpCenter
import dev.lumen.note.ui.theme.resolveDarkTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P13 纯逻辑回归（JVM，无 Compose/Robolectric 依赖）。
 *
 * 主要守住本轮来自真机反馈的两类可计算口径：
 * - 兔子删除动画的树桩安全区（截图里兔子/树桩在屏幕右缘被裁）；
 * - 鸟彩蛋的可见尺寸/周期，以及主题模式 → 深色的判定。
 *
 * 视觉观感、字体、门牌/藤蔓/灯的实际渲染仍必须真机看；这些用例只能防止
 * 「为了修图又退回旧尺寸/旧边界」。
 */
class P13LayerTest {

    @Test
    fun `兔子树桩中心在四角都留出安全区`() {
        // 360×800dp、1x：左右 44、上 62、下 24（安全区按树桩中心计）。
        assertEquals(Offset(44f, 62f), center(0f, 0f, 360f, 800f, 1f))
        assertEquals(Offset(316f, 62f), center(360f, 0f, 360f, 800f, 1f))
        assertEquals(Offset(44f, 776f), center(0f, 800f, 360f, 800f, 1f))
        assertEquals(Offset(316f, 776f), center(360f, 800f, 360f, 800f, 1f))
        // 屏幕内部的落点不动（不改变「拖到哪儿就在哪儿进桩」的手感）。
        assertEquals(Offset(180f, 400f), center(180f, 400f, 360f, 800f, 1f))
    }

    @Test
    fun `兔子树桩中心按密度换算并在窄屏退回安全区中心`() {
        // 3x 屏：边距、系统栏 inset 都是像素。
        assertEquals(Offset(948f, 2328f), center(1080f, 2400f, 1080f, 2400f, 3f))
        assertEquals(
            Offset(132f, 258f),
            center(0f, 0f, 1080f, 2400f, 3f, insetTop = 72f, insetBottom = 72f),
        )
        // 宽度装不下安全区时，不应把树桩夹到屏幕外；退回可见区域的中心。
        assertEquals(Offset(40f, 62f), center(0f, 0f, 80f, 100f, 1f))
        assertEquals(Offset(40f, 76f), center(80f, 100f, 80f, 100f, 1f))
    }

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

    private fun center(
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        unit: Float,
        insetTop: Float = 0f,
        insetBottom: Float = 0f,
    ): Offset = deleteStumpCenter(
        localX = x,
        localY = y,
        viewWidth = w,
        viewHeight = h,
        unit = unit,
        insetLeft = 0f,
        insetTop = insetTop,
        insetRight = 0f,
        insetBottom = insetBottom,
    )
}
