package dev.lumen.note

import dev.lumen.note.core.design.DAY_BELL_PERCH_X
import dev.lumen.note.core.design.DOOR_LOWER_PANEL_SHADE_ALPHA
import dev.lumen.note.feature.menu.DOOR_PLAQUE_MENU_SP
import dev.lumen.note.feature.menu.DOOR_PLAQUE_MIN_HEIGHT_DP
import dev.lumen.note.feature.menu.DOOR_PLAQUE_TITLE_SP
import dev.lumen.note.ui.theme.ShiguangFonts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P14 纯逻辑回归（JVM，无 Compose/Robolectric 依赖）。
 *
 * 守住这一轮从 1.3.0 真机反馈改出来的三条可计算口径：
 * - 门铃整只左右镜像后，小鸟停点也必须跟着镜像（0.66w → 0.34w，两者和为 1）；
 * - 门牌换门牌专用手写体（ShiguangFonts.Hand，不是 1.3.0 的 WenKai），字号/高度仍按收窄口径；
 * - 下裙板内凹板的阴影 alpha 从 0.42 的深块降到 0.16 —— 不能再读成一块「下方小黑板」。
 *
 * 画出来的观感（手写体像不像、镜像对不对、裙板是不是木色）仍要真机看；
 * 这些用例只防止以后又把口径改回去。
 */
class P14LayerTest {

    @Test
    fun `门铃镜像后的小鸟停点仍是镜像对称`() {
        assertEquals(0.34f, DAY_BELL_PERCH_X, 0.0001f)
        // 1.3.0 的旧停点是 0.660（w 的比例）；镜像后落在 1 - 0.66 = 0.34。
        assertEquals(1f, DAY_BELL_PERCH_X + 0.660f, 0.0001f)
    }

    @Test
    fun `门牌手写体是独立字族且有资源`() {
        assertTrue("ma_shan_zheng 资源应存在", R.font.ma_shan_zheng_regular != 0)
        assertNotSame("门牌手写体不能还是 1.3.0 的 WenKai 标题族", ShiguangFonts.Display, ShiguangFonts.Hand)
    }

    @Test
    fun `门牌仍是收窄的 56dp 小板、字号不变`() {
        assertEquals(56, DOOR_PLAQUE_MIN_HEIGHT_DP)
        assertEquals(16f, DOOR_PLAQUE_TITLE_SP, 0.01f)
        assertEquals(10f, DOOR_PLAQUE_MENU_SP, 0.01f)
    }

    @Test
    fun `下裙板内凹板不再是深色黑板块`() {
        assertEquals(0.16f, DOOR_LOWER_PANEL_SHADE_ALPHA, 0.0001f)
        assertTrue("不能回到 1.3.0 的 0.42 实心深块", DOOR_LOWER_PANEL_SHADE_ALPHA <= 0.2f)
    }
}
