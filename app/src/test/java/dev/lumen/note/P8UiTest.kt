package dev.lumen.note

import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import dev.lumen.note.feature.timeline.DOORBELL_BELL_TAG
import dev.lumen.note.ui.ShiguangNavHost
import dev.lumen.note.ui.theme.ShiguangTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * P8 真机反馈的白屏回归（Robolectric）。
 *
 * 真机：玻璃门 → 时光轴 → 返回，再点左上角铃铛 → 白屏。
 * 根因（用这份用例在修前复现过）：默认 NavHost 转场 700ms 里上一屏还在组合里、还能收到触摸；
 * 上一屏的「返回」和下一屏左上角的铃铛在同一块位置（bounds 只差几像素）→ 那一指点到的是
 * 「返回」→ 再 `popBackStack()` 一次 → 回退栈空 → NavHost 什么都不画。
 *
 * 修法：NavHost 四条转场全 `None`（把 700ms 的重叠窗口压到 ~1–2 帧）+ 所有 onBack 改成
 * `popBackIfOn(route)`（当前目的地不是本屏就不 pop）→ 即便点在残留的「返回」上也只是空操作。
 *
 * 注意必须 `mainClock.autoAdvance = false` 手工推帧：自动时钟会把转场动画一次跑完，
 * 就复现不了「过渡期那一下点击」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = ShiguangApp::class)
class P8UiTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `返回后立刻点左上角不白屏`() {
        compose.mainClock.autoAdvance = false
        compose.setContent { ShiguangTheme { ShiguangNavHost() } }
        compose.mainClock.advanceTimeBy(1000)

        // 用 testTag 点铃铛，不要用 contentDescription「打开菜单」：鸟落下的窗口里
        // 它会变成「打开菜单（轴上有只鸟）」→ 精确匹配找不到（K46；P13 周期缩为 3 分钟里那 8 秒）。
        compose.onNodeWithTag(DOORBELL_BELL_TAG).performClick()
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithContentDescription("时光轴").performClick()
        compose.mainClock.advanceTimeBy(3000)

        compose.onNode(hasText("返回")).performClick()
        // 用户的「马上」：过渡窗口里能查到铃铛的第一帧就点左上角（修前这窗口 700ms）。
        compose.mainClock.advanceTimeBy(32)
        // 返回后抽屉必须是关着的：转场改 None 后「close 还没完就 dispose」会把 Open 存进
        // rememberSaveable → 返回时玻璃门自己盖着半屏（P8 自查抓到的回退）。
        compose.onNodeWithContentDescription("时光轴").assertIsNotDisplayed()
        compose.onNodeWithTag(DOORBELL_BELL_TAG).performClick()
        compose.mainClock.advanceTimeBy(2000)

        // 没白屏：时光流还在，铃铛还在。
        assertTrue(
            "返回后立刻点左上角不能白屏（必须还有时光流内容）",
            compose.onAllNodes(hasText("全部", substring = true)).fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(
            "左上角铃铛必须还在",
            compose.onAllNodes(hasContentDescription("打开菜单", substring = true)).fetchSemanticsNodes().isNotEmpty(),
        )
    }
}
