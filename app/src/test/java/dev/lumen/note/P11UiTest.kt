package dev.lumen.note

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.lumen.note.core.design.ItemRow
import dev.lumen.note.core.model.BufferEntry
import dev.lumen.note.core.model.BufferKind
import dev.lumen.note.core.model.GroupVineInfo
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.feature.buffer.BUFFER_SHEET_TAG
import dev.lumen.note.feature.buffer.BufferSheet
import dev.lumen.note.feature.buffer.bufferDismissTag
import dev.lumen.note.feature.buffer.bufferPromoteTag
import dev.lumen.note.feature.timeline.QUICK_CAPTURE_INPUT_TAG
import dev.lumen.note.feature.timeline.QuickCaptureSheet
import dev.lumen.note.ui.theme.ShiguangTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 1.1.0 的界面语义测试：缓冲区面板（不进资料库的说明、存下/丢掉回调）与
 * 条目藤蔓覆盖/相邻连接的读屏语义。
 *
 * 仍然只能证明「语义树里有这个节点、点击出去了」；藤蔓画得像不像爬山虎、
 * 兔子跳得可不可爱，无设备未验证。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class P11UiTest {

    @get:Rule
    val compose = createComposeRule()

    private fun entry(id: String, kind: BufferKind = BufferKind.TEXT, text: String = "一段剪贴板") =
        BufferEntry(
            id = id,
            kind = kind,
            text = text,
            url = if (kind == BufferKind.WEB) "https://example.com/a" else null,
            sourceApp = "com.example.reader",
            createdAt = 1L,
        )

    @Test
    fun `缓冲区面板说明不进资料库，点存下回调该条 id`() {
        var promoted: String? = null
        compose.setContent {
            ShiguangTheme {
                BufferSheet(
                    entries = listOf(entry("b1", BufferKind.WEB, "https://example.com/a")),
                    onDismiss = {},
                    onPromote = { promoted = it },
                    onPromoteAll = {},
                    onDismissEntry = {},
                    onDismissAll = {},
                )
            }
        }

        compose.onNodeWithTag(BUFFER_SHEET_TAG).assertExists()
        compose.onNodeWithText("1 条待处理").assertExists()
        compose.onNodeWithText(
            "剪贴板里回来的文字和链接先放在这里，不进资料库、不进导出，也不给模型。" +
                "点「存下」才成为正式条目；疑似密码、密钥的内容不会自动收进来。"
        ).assertExists()
        compose.onNodeWithText("来自 com.example.reader", substring = true).assertExists()
        compose.onNodeWithText("网页").assertExists()

        compose.onNodeWithTag(bufferPromoteTag("b1")).assertExists().performClick()
        assertEquals("存下应回调这一条的 id", "b1", promoted)
        compose.onNodeWithText("全部存下").assertExists()
        compose.onNodeWithText("全部清掉").assertExists()
    }

    @Test
    fun `缓冲区丢掉回调该条 id，文字类显示文字`() {
        var dismissed: String? = null
        compose.setContent {
            ShiguangTheme {
                BufferSheet(
                    entries = listOf(entry("b2")),
                    onDismiss = {},
                    onPromote = {},
                    onPromoteAll = {},
                    onDismissEntry = { dismissed = it },
                    onDismissAll = {},
                )
            }
        }
        compose.onNodeWithText("文字").assertExists()
        compose.onNodeWithTag(bufferDismissTag("b2")).assertExists().performClick()
        assertEquals("丢掉应回调这一条的 id", "b2", dismissed)
    }

    @Test
    fun `缓冲区为空时有空态说明`() {
        compose.setContent {
            ShiguangTheme {
                BufferSheet(
                    entries = emptyList(),
                    onDismiss = {},
                    onPromote = {},
                    onPromoteAll = {},
                    onDismissEntry = {},
                    onDismissAll = {},
                )
            }
        }
        compose.onNodeWithText("缓冲区是空的").assertExists()
        compose.onNodeWithText("0 条待处理").assertExists()
        compose.onNodeWithTag(BUFFER_SHEET_TAG).assertExists()
    }

    @Test
    fun `快速捕获输入框有高度上限，长文本不会把存下按钮顶出屏幕`() {
        var submitted = false
        compose.setContent {
            ShiguangTheme {
                QuickCaptureSheet(
                    onDismiss = {},
                    onSubmit = { submitted = true },
                )
            }
        }
        compose.onNodeWithTag(QUICK_CAPTURE_INPUT_TAG).performTextInput("长".repeat(2_000))
        compose.waitForIdle()
        // 用户截图里的症状就是这两个按钮被长文本挤出屏幕；它们必须仍然可见可点。
        compose.onNodeWithText("存下").assertIsDisplayed().performClick()
        assertTrue("存下按钮应当真的能提交", submitted)
    }

    @Test
    fun `藤蔓覆盖档位与锚点语义可被读屏感知`() {
        compose.setContent {
            ShiguangTheme {
                Column {
                    ItemRow(
                        item = note("a", "锚点"),
                        onClick = {},
                        groupVine = GroupVineInfo("g", 3, "a"),
                        connectedToNext = true,
                    )
                    ItemRow(
                        item = note("b", "普通成员"),
                        onClick = {},
                        groupVine = GroupVineInfo("g", 3, "a"),
                        connectedFromPrev = true,
                    )
                    ItemRow(
                        item = note("x", "只有下一条相邻"),
                        onClick = {},
                        connectedToNext = true,
                    )
                    ItemRow(
                        item = note("y", "只有上一条相邻"),
                        onClick = {},
                        connectedFromPrev = true,
                    )
                }
            }
        }
        compose.onNodeWithContentDescription("同组藤蔓覆盖 3 档").assertExists()
        compose.onNodeWithContentDescription("同组藤蔓覆盖 2 档").assertExists()
        compose.onNodeWithContentDescription("接下一张的藤蔓").assertExists()
        compose.onNodeWithContentDescription("接上一张的藤蔓").assertExists()
    }

    @Test
    fun `不在组里的条目没有藤蔓覆盖语义`() {
        compose.setContent {
            ShiguangTheme {
                ItemRow(
                    item = note("n", "孤零零"),
                    onClick = {},
                    groupVine = null,
                )
            }
        }
        compose.onNodeWithText("孤零零").assertIsDisplayed()
        val overlay = compose.onAllNodesWithContentDescription("同组藤蔓覆盖", substring = true)
        assertTrue("不该出现藤蔓覆盖节点", overlay.fetchSemanticsNodes().isEmpty())
    }

    private fun note(id: String, title: String) = Item(
        id = id,
        kind = ItemKind.NOTE,
        title = title,
        body = title,
        createdAt = 1L,
        traceId = "abcd1234",
    )
}
