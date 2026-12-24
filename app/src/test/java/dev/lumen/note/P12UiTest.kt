package dev.lumen.note

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import dev.lumen.note.core.design.swipeLeftTo
import dev.lumen.note.feature.menu.GLASS_DOOR_MENU_TAG
import dev.lumen.note.feature.menu.doorEntryTag
import dev.lumen.note.feature.timeline.DOORBELL_BELL_TAG
import dev.lumen.note.feature.timeline.GLASS_DOOR_SCRIM_TAG
import dev.lumen.note.ui.ShiguangNavHost
import dev.lumen.note.ui.theme.ShiguangTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * P12：玻璃门菜单「右→左关、点罩关、系统返回先关」与二级页系统返回的回归。
 *
 * 仍是 Robolectric 语义层证据：能证明节点在、手势回调出去了、返回分发走了正确分支；
 * 不能证明真机滑动跟手、遮罩观感、系统预测返回动画（那些需要真机）。
 *
 * 系统返回的测试说明：
 * - `androidx.compose.ui.test` 没有 `pressBack` / `onBackPressed` 之类的 Compose 手势助手；
 * - 这里仍用 `createComposeRule()`，在 setContent 里从 `LocalContext` 记下宿主
 *   `ComponentActivity`，再调真实 AndroidX 的 `activity.onBackPressedDispatcher.onBackPressed()`。
 *   它和系统返回走同一条 OnBackPressedDispatcher / NavigationEventDispatcher 分发链。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = ShiguangApp::class)
class P12UiTest {

    @get:Rule
    val compose = createComposeRule()

    /** 系统返回用例需要宿主 Activity；createComposeRule 的宿主固定为 ComponentActivity。 */
    private lateinit var hostActivity: ComponentActivity

    @Test
    fun `右向左滑动触发关闭回调，左向右不触发`() {
        var closes = 0
        compose.setContent {
            ShiguangTheme {
                Box(
                    modifier = Modifier
                        .size(200.dp)
                        .testTag("swipe-left-probe")
                        .swipeLeftTo { closes += 1 },
                )
            }
        }

        // 方向只认右→左：左→右不能误触关闭。
        compose.onNodeWithTag("swipe-left-probe").performTouchInput { swipeRight() }
        compose.waitForIdle()
        assertEquals("左→右不应触发关闭", 0, closes)

        compose.onNodeWithTag("swipe-left-probe").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals("右→左应触发关闭", 1, closes)
    }

    @Test
    fun `抽屉打开后点遮罩关闭，主页面铃铛仍可再次打开菜单`() {
        compose.mainClock.autoAdvance = false
        setShiguangContent()
        compose.mainClock.advanceTimeBy(1000)
        openGlassDoorMenu()

        // 自己补的右半屏遮罩点一下 = 关抽屉（库里的 Scrim 在 gesturesEnabled=false 时点不动）。
        compose.onNodeWithTag(GLASS_DOOR_SCRIM_TAG).performClick()
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithTag(GLASS_DOOR_SCRIM_TAG).assertDoesNotExist()
        compose.onNodeWithTag(doorEntryTag("时光轴")).assertIsNotDisplayed()
        assertTimelineAlive()

        // 抽屉关掉后主页面仍可操作：再点一次铃铛，菜单还得能打开。
        compose.onNodeWithTag(DOORBELL_BELL_TAG).performClick()
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithTag(GLASS_DOOR_SCRIM_TAG).assertExists()
        compose.onNodeWithTag(doorEntryTag("时光轴")).assertIsDisplayed()
    }

    @Test
    fun `抽屉上右向左滑关闭，主页面不白屏`() {
        compose.mainClock.autoAdvance = false
        setShiguangContent()
        compose.mainClock.advanceTimeBy(1000)
        openGlassDoorMenu()
        compose.onNodeWithTag(doorEntryTag("时光轴")).assertIsDisplayed()

        // 从菜单（左半屏抽屉）起手右→左滑：挂在外层 ModalDrawerSheet 上的 swipeLeftTo 应关抽屉。
        compose.onNodeWithTag(GLASS_DOOR_MENU_TAG).performTouchInput { swipeLeft() }
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithTag(GLASS_DOOR_SCRIM_TAG).assertDoesNotExist()
        compose.onNodeWithTag(doorEntryTag("时光轴")).assertIsNotDisplayed()
        assertTimelineAlive()
    }

    @Test
    fun `菜单打开时系统返回先关抽屉，不退出主页面`() {
        compose.mainClock.autoAdvance = false
        setShiguangContent(captureActivity = true)
        compose.mainClock.advanceTimeBy(1000)
        openGlassDoorMenu()

        // 真实 AndroidX 返回分发器：等同系统返回键/手势最终走的那条链。
        compose.runOnUiThread {
            hostActivity.onBackPressedDispatcher.onBackPressed()
        }
        compose.mainClock.advanceTimeBy(1000)

        compose.onNodeWithTag(GLASS_DOOR_SCRIM_TAG).assertDoesNotExist()
        compose.onNodeWithTag(doorEntryTag("时光轴")).assertIsNotDisplayed()
        assertFalse("菜单打开时系统返回不应退出 Activity", hostActivity.isFinishing)
        assertTimelineAlive()
    }

    @Test
    fun `二级页系统返回回到主页面且不白屏`() {
        compose.mainClock.autoAdvance = false
        setShiguangContent(captureActivity = true)
        compose.mainClock.advanceTimeBy(1000)
        openGlassDoorMenu()

        // 走一遍真实入口：铃铛 → 玻璃门「时光轴」二级页。
        compose.onNodeWithContentDescription("时光轴").performClick()
        compose.mainClock.advanceTimeBy(3000)
        compose.onNode(hasText("返回")).assertExists()

        compose.runOnUiThread {
            hostActivity.onBackPressedDispatcher.onBackPressed()
        }
        compose.mainClock.advanceTimeBy(1000)

        // 回到主页面：退出二级页、没有白屏、Activity 没被系统返回结束。
        compose.onNode(hasText("返回")).assertDoesNotExist()
        assertFalse("二级页返回不应退出 Activity", hostActivity.isFinishing)
        assertTimelineAlive()
    }

    // ---------------------------------------------- 辅助

    private fun setShiguangContent(captureActivity: Boolean = false) {
        compose.setContent {
            if (captureActivity) {
                hostActivity = LocalActivity.current as ComponentActivity
            }
            ShiguangTheme { ShiguangNavHost() }
        }
    }

    /** 点铃铛并推进 300ms 延迟 + 开抽屉动画；要求调用方已把 autoAdvance 设为 false。 */
    private fun openGlassDoorMenu() {
        compose.onNodeWithTag(DOORBELL_BELL_TAG).performClick()
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithTag(GLASS_DOOR_SCRIM_TAG).assertExists()
    }

    /** 与 P8 同口径：时光流「全部」芯片和左上角铃铛都在 = 没白屏。 */
    private fun assertTimelineAlive() {
        assertTrue(
            "时光流必须还在（不能白屏）",
            compose.onAllNodes(hasText("全部", substring = true)).fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(
            "左上角铃铛必须还在",
            compose.onAllNodes(hasContentDescription("打开菜单", substring = true))
                .fetchSemanticsNodes()
                .isNotEmpty(),
        )
    }
}
