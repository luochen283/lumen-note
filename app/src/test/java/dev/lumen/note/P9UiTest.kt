package dev.lumen.note

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import dev.lumen.note.core.data.ThemeMode
import dev.lumen.note.core.model.FeedEntry
import dev.lumen.note.core.model.FeedSource
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.feature.feeds.SubscriptionSourceUi
import dev.lumen.note.feature.feeds.SubscriptionsBody
import dev.lumen.note.feature.feeds.SubscriptionsUiState
import dev.lumen.note.feature.feeds.feedEntryTag
import dev.lumen.note.feature.feeds.feedSourceTag
import dev.lumen.note.feature.menu.GlassDoorMenu
import dev.lumen.note.feature.menu.doorEntryTag
import dev.lumen.note.feature.timeline.DOORBELL_BELL_TAG
import dev.lumen.note.feature.timeline.DoorbellBell
import dev.lumen.note.feature.timeline.swipeLeftToSelect
import dev.lumen.note.core.design.ItemRow
import dev.lumen.note.ui.theme.ShiguangTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * P9 的界面语义测试（Robolectric）：玻璃门第四入口「订阅」、订阅页最新/往期收折、
 * 深色灯 + 乌鸦语义、关联藤蔓徽标、右向左滑动选定。
 *
 * 同样是**语义层**证据：看不出「灯像不像西式灯」「藤蔓质感好不好」——那些无设备未验。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class P9UiTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `玻璃门菜单多了订阅入口，从上到下 时光轴 订阅 盒子 设置`() {
        var subs = 0
        compose.setContent {
            ShiguangTheme {
                GlassDoorMenu(
                    onOpenTimeline = {},
                    onOpenBoxes = {},
                    onOpenSettings = {},
                    onOpenSubscriptions = { subs += 1 },
                )
            }
        }

        listOf("时光轴", "订阅", "盒子", "设置").forEach {
            compose.onNodeWithTag(doorEntryTag(it)).assertExists()
        }
        val tops = listOf("时光轴", "订阅", "盒子", "设置").map {
            compose.onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot.top
        }
        assertTrue("从上到下：时光轴 < 订阅 < 盒子 < 设置，实际 $tops", tops.zipWithNext().all { (a, b) -> a < b })

        compose.onNodeWithContentDescription("订阅").performClick()
        assertEquals(1, subs)
    }

    private fun source(id: String = "s1") = FeedSource(
        id = id,
        url = "https://meowvps.com/rss.xml",
        title = "MeowVPS",
        siteName = "meowvps.com",
        createdAt = 1L,
        updatedAt = 1L,
        entryCount = 3,
    )

    private fun entries(sourceId: String = "s1") = listOf(
        FeedEntry(
            id = "e0", sourceId = sourceId, position = 0, title = "最新一篇",
            link = "https://example.com/new", summary = "新摘要", fetchedAt = 100L,
            snapshotFile = "e0.html", snapshotSha256 = "abc",
        ),
        FeedEntry(id = "e1", sourceId = sourceId, position = 1, title = "往期一", link = "https://e1", fetchedAt = 99L),
        FeedEntry(id = "e2", sourceId = sourceId, position = 2, title = "往期二", link = "https://e2", fetchedAt = 98L),
    )

    @Test
    fun `订阅页只展开最新一条，往期默认收折，点开才出现；最新快照可点`() {
        var snapshotId: String? = null
        compose.setContent {
            var expanded by remember { mutableStateOf(emptySet<String>()) }
            ShiguangTheme {
                SubscriptionsBody(
                    state = SubscriptionsUiState(
                        sources = listOf(SubscriptionSourceUi(source(), entries())),
                        loading = false,
                    ),
                    expanded = expanded,
                    onToggleExpanded = { id ->
                        expanded = if (id in expanded) expanded - id else expanded + id
                    },
                    onRefresh = {},
                    onOpenSnapshot = { snapshotId = it },
                )
            }
        }

        compose.onNodeWithTag(feedSourceTag("s1")).assertExists()
        compose.onNodeWithTag(feedEntryTag("e0")).assertExists()
        compose.onNodeWithText("最新一篇").assertExists()
        compose.onNodeWithText("往期一").assertDoesNotExist()
        compose.onNodeWithText("往期二").assertDoesNotExist()
        compose.onNodeWithText("往期 2 条").assertExists()

        // 最新一条有快照 → 「查看快照」只出现在它上面，点了回调
        compose.onNodeWithText("查看快照").assertExists().performClick()
        assertEquals("e0", snapshotId)

        // 点「往期 2 条」展开
        compose.onNodeWithText("往期 2 条").performClick()
        compose.onNodeWithText("往期一").assertExists()
        compose.onNodeWithText("往期二").assertExists()
        compose.onNodeWithText("收起往期").assertExists()
    }

    @Test
    fun `深色模式顶栏是灯，访客是乌鸦`() {
        compose.setContent {
            ShiguangTheme(mode = ThemeMode.DARK) { DoorbellBell(nowMillis = 42_000L, onOpen = {}) }
        }
        compose.onNodeWithTag(DOORBELL_BELL_TAG).assertIsDisplayed()
        compose.onNodeWithContentDescription("打开菜单（灯上停着乌鸦）").assertExists()
        compose.onNodeWithTag(DOORBELL_BELL_TAG)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "深色·灯"))
    }

    @Test
    fun `浅色模式仍是铃与鸟`() {
        compose.setContent {
            ShiguangTheme(mode = ThemeMode.LIGHT) { DoorbellBell(nowMillis = 42_000L, onOpen = {}) }
        }
        compose.onNodeWithContentDescription("打开菜单（轴上有只鸟）").assertExists()
        compose.onNodeWithTag(DOORBELL_BELL_TAG)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "浅色·铃"))
    }

    @Test
    fun `关联文档在条目底部有 24dp 藤蔓区，含关联 N 篇`() {
        compose.setContent {
            ShiguangTheme {
                ItemRow(
                    item = Item(
                        id = "i1", kind = ItemKind.NOTE, title = "一条", body = "一条",
                        createdAt = 1L, traceId = "abcd1234",
                    ),
                    onClick = {},
                    linkedCount = 2,
                )
            }
        }
        compose.onNodeWithText("关联 2 篇").assertExists()
        compose.onNodeWithContentDescription("关联 2 篇").assertExists()
        val node = compose.onNodeWithContentDescription("关联 2 篇").fetchSemanticsNode()
        assertTrue("藤蔓区约 24dp 高，实际 ${node.boundsInRoot.height}", node.boundsInRoot.height > 50f)
    }

    @Test
    fun `右向左滑动会触发选定回调`() {
        var selected = 0
        compose.setContent {
            ShiguangTheme {
                Box(
                    modifier = Modifier
                        .size(200.dp)
                        .testTag("swipe-probe")
                        .swipeLeftToSelect { selected += 1 },
                )
            }
        }
        compose.onNodeWithTag("swipe-probe").performTouchInput { swipeLeft() }
        assertTrue("右向左滑动应触发 onSelect，实际 $selected", selected >= 1)
    }
}
