package dev.lumen.note

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.lumen.note.feature.menu.GLASS_DOOR_MENU_TAG
import dev.lumen.note.feature.menu.GlassDoorMenu
import dev.lumen.note.feature.menu.doorEntryTag
import dev.lumen.note.feature.timeline.DOORBELL_BELL_TAG
import dev.lumen.note.feature.timeline.GLASS_DOOR_SCRIM_TAG
import dev.lumen.note.ui.ShiguangNavHost
import dev.lumen.note.ui.theme.ShiguangTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * P15 界面语义回归（Robolectric）：
 * - 侧栏遮罩关闭从「等 close 动画落定（settledValue）」改为「targetValue == Open 门控」：
 *   点右半屏遮罩后下一帧遮罩就应消失（这是「阴阳屏」修复的可用语义信号）；
 * - 拆了四块黑板之后，四个入口的 testTag / contentDescription / 文字仍都在（P7/P9/P12 口径）。
 *
 * 真机观感（手写体、没有黑板、无残影）仍要真机看，这里只能证明节点还在。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = ShiguangApp::class)
class P15UiTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `点右半屏遮罩下一帧就消失，不再等关闭动画落定`() {
        compose.mainClock.autoAdvance = false
        compose.setContent { ShiguangTheme { ShiguangNavHost() } }
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithTag(DOORBELL_BELL_TAG).performClick()
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithTag(GLASS_DOOR_SCRIM_TAG).assertExists()

        compose.onNodeWithTag(GLASS_DOOR_SCRIM_TAG).performClick()
        compose.mainClock.advanceTimeBy(1)
        // P14 前：drawerOpenOrOpening 的 isOpen 读 settledValue，close 动画整段 true → 遮罩还在。
        compose.onNodeWithTag(GLASS_DOOR_SCRIM_TAG).assertDoesNotExist()

        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithText("全部", substring = true).assertExists()
    }

    @Test
    fun `拆了四块黑板后四入口的 tag 语义文字仍在且可点`() {
        var timeline = 0
        compose.setContent {
            ShiguangTheme {
                GlassDoorMenu(
                    onOpenTimeline = { timeline += 1 },
                    onOpenBoxes = {},
                    onOpenSettings = {},
                )
            }
        }
        compose.onNodeWithTag(GLASS_DOOR_MENU_TAG).assertExists()
        listOf("时光轴", "订阅", "盒子", "设置").forEach { label ->
            compose.onNodeWithTag(doorEntryTag(label)).assertExists()
            compose.onNodeWithContentDescription(label).assertIsDisplayed()
            compose.onNodeWithText(label).assertExists()
        }
        compose.onNodeWithContentDescription("时光轴").performClick()
        org.junit.Assert.assertEquals(1, timeline)
    }
}
