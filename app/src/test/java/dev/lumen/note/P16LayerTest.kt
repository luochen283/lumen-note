package dev.lumen.note

import dev.lumen.note.core.design.BACK_SWIPE_THRESHOLD_DP
import dev.lumen.note.core.design.isBackSwipe
import dev.lumen.note.core.design.isCloseSwipe
import dev.lumen.note.core.design.isSelectSwipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P16 纯逻辑回归（JVM，无 Robolectric）。
 *
 * 1.5.0 用户反馈：「主界面从右往左滑 无法正常唤起文档关联」。
 * 1.1.0 删掉 P9 的 `swipeLeftToSelect` 之后，主页面右→左就再也没有语义（只剩顶栏「多选」）。
 * P16 把主界面内容区的右→左滑恢复为「进入关联选择态」，方向判定是 [isSelectSwipe]。
 *
 * 这里只钉方向/阈值纯函数；「滑了真的进入选择态」在 P16UiTest 里用 Robolectric 语义树证。
 */
class P16LayerTest {

    @Test
    fun `右向左滑够 64dp 才构成选择手势，反方向不算`() {
        assertTrue("右→左过阈值应算选择手势", isSelectSwipe(-64f, 64f))
        assertTrue(isSelectSwipe(-200f, 64f))
        assertFalse("差一点不算", isSelectSwipe(-63.9f, 64f))
        assertFalse("左→右不能触发选择", isSelectSwipe(64f, 64f))
        assertFalse(isSelectSwipe(0f, 64f))
    }

    @Test
    fun `选择手势与返回手势方向相反，与关抽屉手势同向同阈值`() {
        assertFalse("右→左不是返回", isBackSwipe(-64f, 64f))
        assertTrue("左→右才是返回", isBackSwipe(64f, 64f))
        assertEquals("与 isCloseSwipe 同向同阈值（都是右→左）", isCloseSwipe(-64f, 64f), isSelectSwipe(-64f, 64f))
        assertEquals(isCloseSwipe(64f, 64f), isSelectSwipe(64f, 64f))
    }

    @Test
    fun `滑动阈值仍是 64dp`() {
        assertEquals(64f, BACK_SWIPE_THRESHOLD_DP, 0.01f)
    }
}
