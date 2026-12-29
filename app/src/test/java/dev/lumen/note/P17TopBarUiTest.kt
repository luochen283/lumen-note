package dev.lumen.note

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import dev.lumen.note.core.data.ThemeMode
import dev.lumen.note.core.design.SPECIMEN_JAR_W_DP
import dev.lumen.note.core.design.SpecimenPalettes
import dev.lumen.note.core.design.specimenFillRatio
import dev.lumen.note.core.design.specimenTotalHeight
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.feature.buffer.BUFFER_SHEET_TAG
import dev.lumen.note.feature.timeline.IllustratedTopBar
import dev.lumen.note.feature.timeline.TOPBAR_BUFFER_TAG
import dev.lumen.note.feature.timeline.TOPBAR_NEW_NOTE_TAG
import dev.lumen.note.feature.timeline.TimelineScreen
import dev.lumen.note.feature.timeline.TimelineViewModel
import dev.lumen.note.ui.theme.ShiguangTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * P17 · F7：插画化顶栏（标本罐 = 缓冲区、文具组 = 写便签）的界面语义验收。
 *
 * 钉住五件事：
 * ① 两个插画热区都在、且横向不重叠；
 * ② 原来的「缓冲区 / 写便签」文字节点已不存在；
 * ③ 罐子语义带缓冲区条数（0 条与 n 条两种文案）；
 * ④ 主界面点罐子开缓冲区面板，点文具组触发写便签；
 * ⑤ 四态填充比例与深浅调色板的纯函数口径。
 *
 * 无设备：只能证明节点、热区与语义正确；插画观感需真机再看。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = ShiguangApp::class)
class P17TopBarUiTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `顶栏两个插画热区都在、不重叠、各自回调`() {
        var buffer = 0
        var note = 0
        compose.setContent {
            ShiguangTheme(mode = ThemeMode.LIGHT) {
                IllustratedTopBar(
                    selecting = false,
                    selectedCount = 0,
                    bufferCount = 0,
                    onEnterSelection = {},
                    onOpenBuffer = { buffer += 1 },
                    onNewNote = { note += 1 },
                    doorbell = {},
                    search = {},
                )
            }
        }

        compose.onNodeWithTag(TOPBAR_BUFFER_TAG).assertIsDisplayed()
        compose.onNodeWithTag(TOPBAR_NEW_NOTE_TAG).assertIsDisplayed()
        compose.onNodeWithContentDescription("打开缓冲区").assertExists()
        compose.onNodeWithContentDescription("写便签").assertExists()
        // 2.0 · F7：两个文字按钮已移除，只留插画热区。
        compose.onNodeWithText("缓冲区").assertDoesNotExist()
        compose.onNodeWithText("写便签").assertDoesNotExist()

        val jar = compose.onNodeWithTag(TOPBAR_BUFFER_TAG).fetchSemanticsNode().boundsInRoot
        val stationery = compose.onNodeWithTag(TOPBAR_NEW_NOTE_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue("罐子热区必须在文具组左边且不重叠，jar=$jar stationery=$stationery", jar.right <= stationery.left)

        compose.onNodeWithTag(TOPBAR_BUFFER_TAG).performClick()
        compose.onNodeWithTag(TOPBAR_NEW_NOTE_TAG).performClick()
        compose.waitForIdle()
        assertEquals("点罐子应回调打开缓冲区", 1, buffer)
        assertEquals("点文具组应回调写便签", 1, note)
    }

    @Test
    fun `标本罐语义带缓冲区条数，深色主题下热区仍在`() {
        compose.setContent {
            ShiguangTheme(mode = ThemeMode.DARK) {
                IllustratedTopBar(
                    selecting = false,
                    selectedCount = 0,
                    bufferCount = 3,
                    onEnterSelection = {},
                    onOpenBuffer = {},
                    onNewNote = {},
                    doorbell = {},
                    search = {},
                )
            }
        }

        compose.onNodeWithContentDescription("打开缓冲区（3 条）").assertExists()
        compose.onNodeWithTag(TOPBAR_BUFFER_TAG).assertIsDisplayed()
        compose.onNodeWithTag(TOPBAR_NEW_NOTE_TAG).assertIsDisplayed()
        compose.onNodeWithContentDescription("写便签").assertExists()
    }

    @Test
    fun `主界面点罐子开缓冲区面板，点文具组触发写便签`() {
        val app = ApplicationProvider.getApplicationContext<ShiguangApp>()
        val c = app.container
        runBlocking {
            c.itemRepository.insert(
                Item(
                    id = "p17-topbar-a",
                    kind = ItemKind.NOTE,
                    title = "顶栏条目",
                    body = "顶栏条目",
                    createdAt = System.currentTimeMillis(),
                    traceId = "p17topbar",
                )
            )
        }
        val vm = TimelineViewModel(
            items = c.itemRepository,
            categories = c.categoryRepository,
            capture = c.captureService,
            groups = c.itemGroupRepository,
            buffer = c.bufferRepository,
        )
        val newNoteCalls = mutableListOf<String?>()
        compose.setContent {
            ShiguangTheme(mode = ThemeMode.LIGHT) {
                TimelineScreen(
                    onOpenItem = {},
                    onNewNote = { newNoteCalls += it },
                    onOpenBoxes = {},
                    viewModel = vm,
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("顶栏条目").assertIsDisplayed()
        compose.onNodeWithText("缓冲区").assertDoesNotExist()
        compose.onNodeWithText("写便签").assertDoesNotExist()

        // 点文具组 = 写便签（当前筛选「全部」→ 不带盒子 id）。
        compose.onNodeWithTag(TOPBAR_NEW_NOTE_TAG).performClick()
        compose.waitForIdle()
        assertEquals(listOf<String?>(null), newNoteCalls)

        // 点标本罐 = 打开缓冲区面板。
        compose.onNodeWithTag(TOPBAR_BUFFER_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(BUFFER_SHEET_TAG).assertExists()
    }

    @Test
    fun `四态填充比例 0 到 0点78`() {
        assertEquals(0f, specimenFillRatio(0), 0f)
        assertEquals(0.20f, specimenFillRatio(1), 0f)
        assertEquals(0.20f, specimenFillRatio(2), 0f)
        assertEquals(0.50f, specimenFillRatio(3), 0f)
        assertEquals(0.50f, specimenFillRatio(5), 0f)
        assertEquals(0.78f, specimenFillRatio(6), 0f)
        assertEquals(0.78f, specimenFillRatio(99), 0f)
        assertTrue(
            "34dp 罐连塞子约 50.7dp，必须能放进 76dp 顶栏",
            specimenTotalHeight(SPECIMEN_JAR_W_DP) < 76f,
        )
    }

    @Test
    fun `深浅两套调色板只换颜色，dark 标记与主题一致`() {
        assertFalse(SpecimenPalettes.of(false).dark)
        assertTrue(SpecimenPalettes.of(true).dark)
        assertTrue("深浅两套必须是不同的颜色表", SpecimenPalettes.Light != SpecimenPalettes.Dark)
        assertEquals(SpecimenPalettes.Light.plank, SpecimenPalettes.of(false).plank)
        assertEquals(SpecimenPalettes.Dark.plank, SpecimenPalettes.of(true).plank)
    }
}
