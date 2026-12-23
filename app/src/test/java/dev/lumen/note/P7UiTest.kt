package dev.lumen.note

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.feature.axis.AxisBody
import dev.lumen.note.feature.menu.GLASS_DOOR_MENU_TAG
import dev.lumen.note.feature.menu.GlassDoorMenu
import dev.lumen.note.feature.menu.doorEntryTag
import dev.lumen.note.feature.timeline.DOORBELL_BELL_TAG
import dev.lumen.note.feature.timeline.DoorbellBell
import dev.lumen.note.ui.theme.ShiguangTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * P7 的界面语义测试（Robolectric）：玻璃门菜单、时光轴页的收折筛选、顶栏门铃。
 *
 * 与 P6 那套一样：只能证明「节点在语义树里、能点、回调出去了」，
 * **不能**证明门牌字好不好看、玻璃门像不像门——那是真机才看得见的（无设备，未验证）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class P7UiTest {

    @get:Rule
    val compose = createComposeRule()

    /**
     * 左侧玻璃门菜单：三个入口**从上到下**是 时光轴 → 盒子 → 设置，逐个可点并回调。
     * 顺序不是随便：用户原话「从上往下依次排序作为二级菜单栏」。
     */
    @Test
    fun `玻璃门菜单三个入口从上到下点击各自回调`() {
        var timeline = 0
        var boxes = 0
        var settings = 0
        compose.setContent {
            ShiguangTheme {
                GlassDoorMenu(
                    onOpenTimeline = { timeline += 1 },
                    onOpenBoxes = { boxes += 1 },
                    onOpenSettings = { settings += 1 },
                )
            }
        }

        compose.onNodeWithTag(GLASS_DOOR_MENU_TAG).assertExists()
        compose.onNodeWithTag(doorEntryTag("时光轴")).assertExists()
        compose.onNodeWithTag(doorEntryTag("盒子")).assertExists()
        compose.onNodeWithTag(doorEntryTag("设置")).assertExists()

        val tops = listOf("时光轴", "盒子", "设置").map {
            compose.onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot.top
        }
        assertTrue("从上到下：时光轴 < 盒子 < 设置，实际 $tops", tops[0] < tops[1] && tops[1] < tops[2])

        compose.onNodeWithContentDescription("时光轴").performClick()
        compose.onNodeWithContentDescription("盒子").performClick()
        compose.onNodeWithContentDescription("设置").performClick()
        assertEquals(1, timeline)
        assertEquals(1, boxes)
        assertEquals(1, settings)
    }

    @Test
    fun `门上有门牌字`() {
        compose.setContent {
            ShiguangTheme { GlassDoorMenu(onOpenTimeline = {}, onOpenBoxes = {}, onOpenSettings = {}) }
        }

        compose.onNodeWithContentDescription("门牌 拾光").assertExists()
        // P8：门牌字改成普通 Text（主题衬线字），语义树里应该真的有字。
        compose.onNodeWithText("拾光").assertExists()
        compose.onNodeWithText("时光轴").assertExists()
    }

    /**
     * 时光轴页的「时间筛选」**默认收起**：只看得到一行摘要，看不到「今天」等选项；
     * 点「展开」才出现，点「收起」又折回去。
     */
    @Test
    fun `时间筛选默认收折，点展开才出现选项`() {
        compose.setContent { ShiguangTheme { AxisBody(items = sampleItems(), onOpenItem = {}) } }

        compose.onNodeWithText("时间筛选 · 全部 · 日").assertExists()
        // 不能用「今天」当判据：段标题也是「今天」（P6 的实测坑，见 P6UiTest 注释）。
        compose.onNodeWithText("7 天").assertDoesNotExist()
        compose.onNodeWithText("展开").assertExists()

        compose.onNodeWithText("展开").performClick()
        compose.onNodeWithText("7 天").assertExists()
        compose.onNodeWithText("收起").assertExists()

        compose.onNodeWithText("收起").performClick()
        compose.onNodeWithText("7 天").assertDoesNotExist()
    }

    /** P7 顶栏门铃只剩轴和铃：不再有 P6 横杆的「时光轴」文字（藤、叶、玻璃也删了）。 */
    @Test
    fun `顶栏门铃只剩轴和铃，没有文字`() {
        compose.setContent { ShiguangTheme { DoorbellBell(nowMillis = 0L, onOpen = {}) } }

        compose.onNodeWithTag(DOORBELL_BELL_TAG).assertIsDisplayed()
        compose.onNodeWithText("时光轴").assertDoesNotExist()
        compose.onNodeWithContentDescription("打开菜单").assertExists()
    }

    private fun sampleItems(): List<Item> {
        val t = System.currentTimeMillis()
        return listOf("一", "二", "三", "四", "五").mapIndexed { index, name ->
            Item(
                id = "018f0000-0000-7000-8000-00000000000$index",
                kind = ItemKind.NOTE,
                title = "条目$name",
                body = "条目$name",
                createdAt = t,
                traceId = "abcd1234",
            )
        }
    }
}
