package dev.lumen.note

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import dev.lumen.note.core.design.ItemRow
import dev.lumen.note.core.design.ShiguangMarkdown
import dev.lumen.note.core.design.TimeFormat
import dev.lumen.note.core.model.CaptureAttempt
import dev.lumen.note.core.model.CaptureState
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.feature.detail.CaptureRecordSection
import dev.lumen.note.ui.theme.ShiguangTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 界面层的可验证部分（[[D-001]] 里程碑表 P2 判据「预览渲染 7 类语法」）。
 *
 * **这不能替代真机**。它能证明的只有：
 * - Composable 能在真实 Android 运行时里完成测量与绘制，不抛异常；
 * - 断言的那些文字节点确实出现在语义树里；
 * - markdown 库与莫兰迪主题的组合不会在运行期炸（版本冲突常在这一步暴露）。
 *
 * 它**不能**证明：颜色是否好看、字体是否真的回落成衬线、触摸与滚动是否顺滑、
 * 不同屏幕尺寸下是否错位。这些一律标「未验证（无设备）」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UiRenderTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `markdown 七类语法都能渲染`() {
        // 覆盖设计口径 §8.6 承诺支持的七类：标题、粗斜体、列表、引用、代码、链接、分割线。
        // 分割线没有文字节点，只能靠「整段渲染不崩」间接证明。
        val markdown = """
            # 一级标题

            这是**粗体**与*斜体*，还有~~删除线~~。

            - 无序项一
            - 无序项二

            1. 有序项一
            2. 有序项二

            > 这是引用的一行

            `行内代码`

            ```kotlin
            val answer = 42
            ```

            ---

            [点这里](https://example.com/page)
        """.trimIndent()

        compose.setContent {
            ShiguangTheme { ShiguangMarkdown(markdown = markdown) }
        }

        // 两个断言口径的坑，2026-12-23 实测记录（别再踩一次）：
        //
        // 1) **不能用 assertIsDisplayed**。这一段渲染后高于 Robolectric 的默认视口，
        //    assertIsDisplayed 要求节点完整落在视口内，于是判「未显示」并失败——
        //    但节点确实在语义树里。无设备时能证明的只有「解析完成且节点存在」，
        //    「在用户屏幕上可见」依赖真实视口与滚动，属于未验证（无设备）。
        //
        // 2) **不能只 waitForIdle 后立刻断言**。markdown 解析在库内部协程里跑，
        //    waitForIdle 不覆盖它：同一段代码第一次报「存在但不可见」、第二次报
        //    「找不到节点」，纯粹是断言早于解析完成的时序抖动。
        //    必须轮询等目标节点出现（awaitText）。
        listOf(
            "一级标题",
            "粗体",
            "无序项一",
            "有序项一",
            "这是引用的一行",
            "行内代码",
            "val answer = 42",
            "点这里",
        ).forEach { text -> awaitAndAssert(text) }
    }

    /**
     * 轮询等待某个文字节点出现，再做存在断言。
     *
     * 超时给 10 秒：Robolectric 首次跑 markdown 解析要加载 parser 与字体表，
     * 冷启动时比后续慢一个数量级；这不是性能问题，是环境本身慢。
     */
    private fun awaitAndAssert(text: String) {
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText(text, substring = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        compose.onNodeWithText(text, substring = true).assertExists()
    }

    @Test
    fun `空 markdown 不崩`() {
        compose.setContent { ShiguangTheme { ShiguangMarkdown(markdown = "") } }
        // 空内容时不应有残留节点，但更不能崩；这里只要 setContent 走完即可。
        assertTrue(true)
    }

    @Test
    fun `便签行显示标题、时间与类型`() {
        val createdAt = 1_766_480_400_000L
        val item = Item(
            id = "018f0000-0000-7000-8000-000000000001",
            kind = ItemKind.NOTE,
            title = "今天读到的一句话",
            body = "今天读到的一句话\n正文第二行",
            createdAt = createdAt,
            traceId = "abcd1234",
        )

        compose.setContent {
            ShiguangTheme { ItemRow(item = item, onClick = {}) }
        }

        compose.onNodeWithText("今天读到的一句话").assertIsDisplayed()
        compose.onNodeWithText("便签", substring = true).assertIsDisplayed()
        // 时间用同一套格式化算期望值，而不是硬编码字符串——硬编码会把时区差异写进测试。
        compose.onNodeWithText(TimeFormat.clock(createdAt)).assertIsDisplayed()
    }

    @Test
    fun `待抓取的网页行显示站点与状态`() {
        val item = Item(
            id = "018f0000-0000-7000-8000-000000000002",
            kind = ItemKind.WEB,
            title = "example.com",
            body = "",
            url = "https://example.com/article",
            siteName = "example.com",
            captureState = CaptureState.PENDING,
            createdAt = 1_766_480_400_000L,
            traceId = "abcd1234",
        )

        compose.setContent {
            ShiguangTheme { ItemRow(item = item, onClick = {}) }
        }

        compose.onNodeWithText("待抓取", substring = true).assertIsDisplayed()
        compose.onNodeWithText("https://example.com/article", substring = true).assertIsDisplayed()
    }

    @Test
    fun `抓取失败的网页行显示错误信息`() {
        val item = Item(
            id = "018f0000-0000-7000-8000-000000000003",
            kind = ItemKind.WEB,
            title = "坏链接",
            body = "",
            url = "https://bad.example/x",
            captureState = CaptureState.FAILED,
            errorCode = "TIMEOUT",
            errorMessage = "这个链接打不开",
            createdAt = 1_766_480_400_000L,
            traceId = "abcd1234",
        )

        compose.setContent {
            ShiguangTheme { ItemRow(item = item, onClick = {}) }
        }

        compose.onNodeWithText("这个链接打不开", substring = true).assertIsDisplayed()
    }

    @Test
    fun `抓取记录把阶段、HTTP 状态与失败原因显示出来`() {
        // 详情页「抓取记录」区块（P5 补）：无设备时能证明的是这些文字节点进了语义树，
        // 证明不了真机上的排版与滚动。
        compose.setContent {
            ShiguangTheme {
                CaptureRecordSection(
                    listOf(
                        CaptureAttempt(
                            itemId = "018f0000-0000-7000-8000-000000000009",
                            traceId = "abcd1234",
                            stage = "FETCH_HTTP",
                            status = "OK",
                            message = "HTTP 200",
                            httpStatus = 200,
                            bytes = 4096,
                            startedAt = 1_766_480_400_000L,
                            durationMs = 120,
                        ),
                        CaptureAttempt(
                            itemId = "018f0000-0000-7000-8000-000000000009",
                            traceId = "abcd1234",
                            stage = "EXTRACT",
                            status = "FAILED",
                            message = "正文为空",
                            startedAt = 1_766_480_401_000L,
                            durationMs = 30,
                        ),
                    )
                )
            }
        }

        // 用**精确匹配**而不是 substring：`HTTP 200` 既是 extras 行（`HTTP 200 · 4.0 KB`）
        // 也是 message 行本身，substring 匹配会同时命中两个节点而断言失败（2026-12-23 实测）。
        val firstAt = 1_766_480_400_000L
        val secondAt = 1_766_480_401_000L
        listOf(
            "抓取记录",
            "追踪 id：abcd1234",
            "FETCH_HTTP · OK · ${TimeFormat.clock(firstAt)} · 120ms",
            "HTTP 200 · 4.0 KB",
            "HTTP 200",
            "EXTRACT · FAILED · ${TimeFormat.clock(secondAt)} · 30ms",
            "正文为空",
        ).forEach { text -> compose.onNodeWithText(text).assertExists() }
    }

    @Test
    fun `抓取成功的网页行不显示多余状态字`() {
        val item = Item(
            id = "018f0000-0000-7000-8000-000000000004",
            kind = ItemKind.WEB,
            title = "正常文章",
            body = "正文",
            url = "https://example.com/ok",
            siteName = "example.com",
            captureState = CaptureState.OK,
            createdAt = 1_766_480_400_000L,
            traceId = "abcd1234",
        )

        compose.setContent {
            ShiguangTheme { ItemRow(item = item, onClick = {}) }
        }

        compose.onNodeWithText("正常文章").assertIsDisplayed()
        // 成功的条目不该挂「待抓取」这类噪音
        compose.onNodeWithText("待抓取", substring = true).assertDoesNotExist()
        compose.onNodeWithText("抓取失败", substring = true).assertDoesNotExist()
    }
}
