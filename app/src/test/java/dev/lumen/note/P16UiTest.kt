package dev.lumen.note

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import dev.lumen.note.core.design.swipeHorizontal
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.feature.timeline.GLASS_DOOR_SCRIM_TAG
import dev.lumen.note.feature.timeline.TIMELINE_GESTURE_TAG
import dev.lumen.note.feature.timeline.TITLE_SELECT_TAG
import dev.lumen.note.feature.timeline.TimelineScreen
import dev.lumen.note.feature.timeline.TimelineViewModel
import dev.lumen.note.ui.ShiguangNavHost
import dev.lumen.note.ui.theme.ShiguangTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * P16 界面语义回归（Robolectric）：把「主界面右→左滑 = 唤起文档关联」钉在真实语义树上。
 *
 * 背景：1.1.0 删掉 P9 的 `swipeLeftToSelect` 后只留顶栏「多选」，1.5.0 用户反馈
 * 「主界面从右往左滑 无法正常唤起文档关联」。P16 在主界面内容区用 [swipeHorizontal]
 * 一个检测器分派两个方向（右→左进入选择态，左→右仍开玻璃门菜单）。
 *
 * **这里只能证明「滑动回调分派对了、节点出现了」**；真机滑动是否跟手、右→左是否会被系统
 * 返回手势截走，仍需真机验证。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = ShiguangApp::class)
class P16UiTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    @After
    fun clearTestItems() {
        val c = ApplicationProvider.getApplicationContext<ShiguangApp>().container
        val rows = runBlocking {
            c.itemRepository.observeRecent().first() + c.itemRepository.observeRecycleBin().first()
        }
        runBlocking { rows.forEach { c.itemRepository.hardDelete(it.id) } }
    }

    /** 点完「删除」后：主线程 coroutine 要跑完 Room 的挂起调用才会改 selecting。 */
    private fun drainMain() {
        repeat(8) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            compose.waitForIdle()
            if (!compose.mainClock.autoAdvance) compose.mainClock.advanceTimeBy(50)
        }
    }

    @Test
    fun `swipeHorizontal 右向左只回调左滑，左向右只回调右滑`() {
        var rights = 0
        var lefts = 0
        compose.setContent {
            ShiguangTheme {
                Box(
                    modifier = Modifier
                        .size(240.dp)
                        .testTag("p16-swipe-probe")
                        .swipeHorizontal(
                            onSwipeRight = { rights += 1 },
                            onSwipeLeft = { lefts += 1 },
                        ),
                )
            }
        }

        compose.onNodeWithTag("p16-swipe-probe").performTouchInput { swipeRight() }
        compose.waitForIdle()
        assertEquals("左→右只回调右滑", 1, rights)
        assertEquals("左→右不能误触选择", 0, lefts)

        compose.onNodeWithTag("p16-swipe-probe").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals("右→左不能再回调右滑", 1, rights)
        assertEquals("右→左应回调选择", 1, lefts)
    }

    @Test
    fun `主界面内容区右向左滑进入选择态，点条目加选`() {
        val app = ApplicationProvider.getApplicationContext<ShiguangApp>()
        val container = app.container
        runBlocking {
            container.itemRepository.insert(note("p16-a", "甲条"))
            container.itemRepository.insert(note("p16-b", "乙条"))
        }
        val vm = TimelineViewModel(
            items = container.itemRepository,
            categories = container.categoryRepository,
            capture = container.captureService,
            groups = container.itemGroupRepository,
            buffer = container.bufferRepository,
        )
        compose.setContent {
            ShiguangTheme {
                TimelineScreen(
                    onOpenItem = {},
                    onNewNote = {},
                    onOpenBoxes = {},
                    viewModel = vm,
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("甲条").assertIsDisplayed()

        // 用户动作：主界面右→左滑。旧 1.5.0 这里什么也不会发生。
        compose.onNodeWithTag(TIMELINE_GESTURE_TAG).performTouchInput { swipeLeft() }
        compose.waitForIdle()
        compose.onNodeWithText("已选 0 条").assertExists()

        // 进入选择态后点一条 → 已选 1 条（后续「关联」按钮才会亮）。
        compose.onNodeWithText("乙条").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("已选 1 条").assertExists()
    }

    @Test
    fun `主界面内容区左向右滑仍打开玻璃门菜单，不被选择手势吃掉`() {
        compose.mainClock.autoAdvance = false
        compose.setContent { ShiguangTheme { ShiguangNavHost() } }
        compose.mainClock.advanceTimeBy(1000)

        compose.onNodeWithTag(TIMELINE_GESTURE_TAG).performTouchInput { swipeRight() }
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithTag(GLASS_DOOR_SCRIM_TAG).assertExists()
    }

    @Test
    fun `点标题拾光二字进入多选，顶栏不再有多选按钮`() {
        compose.setContent { ShiguangTheme { ShiguangNavHost() } }
        compose.mainClock.advanceTimeBy(1000)

        // 2.0 · F3：顶栏「多选」文字按钮已移除。
        compose.onNodeWithText("多选").assertDoesNotExist()
        // 点「拾光」二字进入多选，标题变成「已选 n」。
        compose.onNodeWithTag(TITLE_SELECT_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("已选 0 条").assertExists()
        compose.onNodeWithText("已选 0").assertExists()
    }

    @Test
    fun `点标题以外位置不进入多选`() {
        compose.setContent { ShiguangTheme { ShiguangNavHost() } }
        compose.mainClock.advanceTimeBy(1000)

        compose.onNodeWithText("搜标题、正文或链接").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("已选 0 条").assertDoesNotExist()
    }

    @Test
    fun `多选态存 SavedStateHandle，重建后选中集合不变且保序`() {
        val c = ApplicationProvider.getApplicationContext<ShiguangApp>().container
        val handle = SavedStateHandle()
        val first = TimelineViewModel(
            items = c.itemRepository,
            categories = c.categoryRepository,
            capture = c.captureService,
            groups = c.itemGroupRepository,
            buffer = c.bufferRepository,
            savedStateHandle = handle,
        )
        first.enterSelection()
        first.toggleSelection("p16-a")
        first.toggleSelection("p16-b")
        assertEquals(true, first.selecting.value)
        assertEquals(listOf("p16-a", "p16-b"), first.selectedIds.value)

        // 模拟旋转 / 进程重建：同一份 SavedStateHandle 再建一个 ViewModel。
        val recreated = TimelineViewModel(
            items = c.itemRepository,
            categories = c.categoryRepository,
            capture = c.captureService,
            groups = c.itemGroupRepository,
            buffer = c.bufferRepository,
            savedStateHandle = handle,
        )
        assertEquals(true, recreated.selecting.value)
        assertEquals("选中顺序（第一条 = 组锚点）也要保留", listOf("p16-a", "p16-b"), recreated.selectedIds.value)

        recreated.toggleSelection("p16-a")
        assertEquals(listOf("p16-b"), recreated.selectedIds.value)
        recreated.exitSelection()
        assertEquals(false, recreated.selecting.value)
        assertEquals(emptyList<String>(), recreated.selectedIds.value)
    }

    @Test
    fun `多选删除：选一条点删除进回收站并退出选择态`() {
        val container = ApplicationProvider.getApplicationContext<ShiguangApp>().container
        runBlocking {
            container.itemRepository.insert(note("p16-del-s", "待删一条"))
            container.itemRepository.insert(note("p16-del-keep", "留下一条"))
        }
        val vm = TimelineViewModel(
            items = container.itemRepository,
            categories = container.categoryRepository,
            capture = container.captureService,
            groups = container.itemGroupRepository,
            buffer = container.bufferRepository,
        )
        compose.setContent {
            ShiguangTheme {
                TimelineScreen(
                    onOpenItem = {},
                    onNewNote = {},
                    onOpenBoxes = {},
                    viewModel = vm,
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(TITLE_SELECT_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("待删一条").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("已选 1 条").assertExists()

        compose.onNodeWithText("删除").performClick()
        drainMain()
        assertEquals("删除后应退出选择态", false, vm.selecting.value)
        assertEquals(emptyList<String>(), vm.selectedIds.value)

        runBlocking {
            assertTrue(
                "删掉的条目不该还在时光流",
                container.itemRepository.observeRecent().first().none { it.id == "p16-del-s" },
            )
            assertTrue(
                "应在回收站",
                container.itemRepository.observeRecycleBin().first().any { it.id == "p16-del-s" },
            )
        }
        compose.onNodeWithText("已选 0 条").assertDoesNotExist()
    }

    @Test
    fun `多选删除：选两条点删除都进回收站`() {
        val container = ApplicationProvider.getApplicationContext<ShiguangApp>().container
        runBlocking {
            container.itemRepository.insert(note("p16-del-m1", "多选甲"))
            container.itemRepository.insert(note("p16-del-m2", "多选乙"))
        }
        val vm = TimelineViewModel(
            items = container.itemRepository,
            categories = container.categoryRepository,
            capture = container.captureService,
            groups = container.itemGroupRepository,
            buffer = container.bufferRepository,
        )
        compose.setContent {
            ShiguangTheme {
                TimelineScreen(
                    onOpenItem = {},
                    onNewNote = {},
                    onOpenBoxes = {},
                    viewModel = vm,
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(TITLE_SELECT_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("多选甲").performClick()
        compose.onNodeWithText("多选乙").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("已选 2 条").assertExists()

        compose.onNodeWithText("删除").performClick()
        drainMain()
        assertEquals("删除后应退出选择态", false, vm.selecting.value)

        runBlocking {
            val recent = container.itemRepository.observeRecent().first().map { it.id }
            val trash = container.itemRepository.observeRecycleBin().first().map { it.id }
            assertTrue("两条都不在时光流：$recent", "p16-del-m1" !in recent && "p16-del-m2" !in recent)
            assertTrue("两条都在回收站：$trash", "p16-del-m1" in trash && "p16-del-m2" in trash)
        }
    }

    private fun note(id: String, title: String) = Item(
        id = id,
        kind = ItemKind.NOTE,
        title = title,
        body = title,
        createdAt = System.currentTimeMillis(),
        traceId = "p16test",
    )
}
