package dev.lumen.note

import dev.lumen.note.feature.menu.DOOR_ENTRY_MIN_HEIGHT_DP
import dev.lumen.note.feature.menu.DOOR_ENTRY_TEXT_SP
import dev.lumen.note.feature.menu.DOOR_PLAQUE_MENU_SP
import dev.lumen.note.feature.menu.DOOR_PLAQUE_MIN_HEIGHT_DP
import dev.lumen.note.feature.menu.DOOR_PLAQUE_TITLE_SP
import dev.lumen.note.ui.theme.ShiguangFonts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Test

/**
 * P15 纯逻辑回归（JVM，无 Robolectric）。
 *
 * 守住第十一轮真机反馈改出来的口径：
 * - 四入口「时光轴 / 订阅 / 盒子 / 设置」拆掉了吊挂黑板，直接写在门板上 → 字号 30sp、
 *   热区仍 72dp（仍是整行可点）；
 * - 门牌「拾光」仍是唯一的小黑板（56dp/16sp/10sp 不变，P14 口径不回退）；
 * - 手写体 [ShiguangFonts.Hand] 与标题族 [ShiguangFonts.Display] 仍是两套字族。
 *
 * 画出来的观感（像不像手写、是否还有黑板）要真机看；这些只防口径回退。
 */
class P15LayerTest {

    @Test
    fun `门板手写入口字号 30sp、热区仍 72dp`() {
        assertEquals(30f, DOOR_ENTRY_TEXT_SP, 0.01f)
        assertEquals(72, DOOR_ENTRY_MIN_HEIGHT_DP)
    }

    @Test
    fun `唯一的小黑板仍是拾光荣 56dp 16sp 10sp 不回退`() {
        assertEquals(56, DOOR_PLAQUE_MIN_HEIGHT_DP)
        assertEquals(16f, DOOR_PLAQUE_TITLE_SP, 0.01f)
        assertEquals(10f, DOOR_PLAQUE_MENU_SP, 0.01f)
    }

    @Test
    fun `手写体仍是独立于标题族的字族`() {
        assertNotSame(ShiguangFonts.Display, ShiguangFonts.Hand)
    }
}
