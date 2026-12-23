package dev.lumen.note

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import dev.lumen.note.core.design.BOX_COLOR_STRIP_TAG
import dev.lumen.note.core.design.BirdSprite
import dev.lumen.note.core.design.BirdVisit
import dev.lumen.note.core.design.BoxColorStrip
import dev.lumen.note.core.design.boxColorSwatchTag
import dev.lumen.note.core.model.BoxColors
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.feature.axis.AxisBody
import dev.lumen.note.feature.timeline.DOORBELL_BELL_TAG
import dev.lumen.note.feature.timeline.DoorbellBell
import dev.lumen.note.ui.theme.ShiguangTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * P6 界面层的可验证部分。
 *
 * **这不能替代真机**。它能证明的只有：可组合项在真实 Android 运行时里完成测量与绘制、
 * 断言的那些节点真的进了语义树、以及「能不能滚」这件事在语义层成立。
 * 它**不能**证明：藤蔓画得好不好看、叶子压住退出键之后的观感、拖拽的手感。
 *
 * 三组用例对应本轮的三处改动：
 * 1. 改色面板不能滑 → [色条在窄容器里可以滚动，最后一个色块能滑进视野]；
 * 2. 抽屉里看不到东西 → 折叠与展开两条；
 * 3. 色块回调（防止「能滑了但点了不生效」这种只修一半的情况）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class P6UiTest {

    @get:Rule
    val compose = createComposeRule()

    /**
     * 色条**能滚**，而且最后一个色块真的能滑进视野。
     *
     * 两个断言缺一不可：
     * - `ScrollBy` 动作存在 → 容器是滚动容器（缺陷的根因就是它不是）；
     * - 最后一个色块从「不可见」变成「可见」→ 滚动真的把东西带进来了，
     *   而不只是语义树里挂了个空动作。
     *
     * 为什么把容器宽度压到 120dp：8 个色块加间隔共 294dp，若不加约束，
     * 测试视口本身就够宽，8 个色块一开始就全可见，这条用例会变成永远绿的摆设。
     */
    @Test
    fun `色条在窄容器里可以滚动，最后一个色块能滑进视野`() {
        val lastKey = BoxColors.KEYS.last()
        compose.setContent {
            ShiguangTheme {
                BoxColorStrip(
                    current = BoxColors.KEYS.first(),
                    onPick = {},
                    modifier = Modifier.width(120.dp),
                )
            }
        }

        compose.onNodeWithTag(BOX_COLOR_STRIP_TAG)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy))

        // 先确认它确实在视野外：没有这一行，下面那个「可见」可能本来就是绿的，
        // 于是整条用例对「不能滑」这个缺陷毫无分辨力。
        compose.onNodeWithTag(boxColorSwatchTag(lastKey)).assertIsNotDisplayed()

        compose.onNodeWithTag(boxColorSwatchTag(lastKey)).performScrollTo()
        compose.onNodeWithTag(boxColorSwatchTag(lastKey)).assertIsDisplayed()
    }

    @Test
    fun `点色块会把它的键回调出去`() {
        var picked: String? = null
        compose.setContent {
            ShiguangTheme {
                BoxColorStrip(current = BoxColors.SAGE, onPick = { picked = it })
            }
        }

        compose.onNodeWithTag(boxColorSwatchTag(BoxColors.CLAY)).performClick()

        assertEquals(BoxColors.CLAY, picked)
    }

    /**
     * 抽屉按时间分段，超量时折叠成 3 条并露出「还有 N 条」。
     *
     * 5 条同一时刻的条目必然落进同一个「今天」段——这正是「同一时间丢进去太多东西，
     * 则折叠」那条需求的直译。断言里同时看住**折叠之后看不见**的那两条，
     * 否则「折叠」可能只是画了 3 条而隐藏项没被藏住。
     *
     * 两条口径提醒，都是实测踩出来的：
     *
     * 1. **不要用 `onNodeWithText("今天")`**。它同时命中「今天」筛选芯片与「今天」段标题，
     *    唯一性断言会以「找到 2 个」失败，而那不是缺陷。这里改用只出现一次的
     *    `全部 · 5 条`（抽屉副标题）。
     * 2. **`assertIsDisplayed` 只对落在视口内的节点成立**。Robolectric 的默认视口比真机矮，
     *    抽屉底部那行「还有 N 条」在语义树里存在但不在视口内——用它断言会红，
     *    而折叠其实是对的。**这不是被放宽的断言**：折叠的实证是第 4、5 条\(`assertDoesNotExist`\)
     *    压根没进组合树；「还有 N 条」只需要 `assertExists`。
     */
    @Test
    fun `藤蔓抽屉按时间分段并在超量时折叠`() {
        val items = sampleItems()
        compose.setContent { ShiguangTheme { AxisBodyUnderTest(items) } }

        compose.onNodeWithText("全部 · 5 条").assertIsDisplayed()

        compose.onNodeWithText("条目一").assertExists()
        compose.onNodeWithText("条目三").assertExists()
        compose.onNodeWithText("条目四").assertDoesNotExist()
        compose.onNodeWithText("条目五").assertDoesNotExist()
        compose.onNodeWithText("还有 2 条").assertExists()
    }

    @Test
    fun `展开后隐藏的条目出现且按钮变成收起`() {
        val items = sampleItems()
        compose.setContent { ShiguangTheme { AxisBodyUnderTest(items) } }

        compose.onNodeWithText("还有 2 条").performScrollTo().performClick()

        compose.onNodeWithText("收起").assertExists()
        compose.onNodeWithText("还有 2 条").assertDoesNotExist()
        compose.onNodeWithText("条目四").assertExists()
        compose.onNodeWithText("条目五").assertExists()
    }

    /**
     * 门铃横杆 = 右滑抽屉的看得见入口。
     *
     * 断言三件：横杆在语义树里可点、点它真的回调、并且**没有鸟**的时刻语义是普通文案
     * （彩蛋不该常驻——「偶尔」）。
     */
    @Test
    fun `横杆门铃可点击且点它回调`() {
        var opened = 0
        compose.setContent {
            ShiguangTheme { DoorbellBell(nowMillis = 0L, onOpen = { opened += 1 }) }
        }

        compose.onNodeWithTag(DOORBELL_BELL_TAG).assertIsDisplayed()
        compose.onNodeWithContentDescription("打开菜单").assertExists()
        compose.onNodeWithTag(DOORBELL_BELL_TAG).performClick()

        assertEquals(1, opened)
    }

    @Test
    fun `彩蛋窗口里横杆的语义会说有鸟`() {
        compose.setContent {
            ShiguangTheme { DoorbellBell(nowMillis = BirdVisit.OFFSET_MS, onOpen = {}) }
        }

        compose.onNodeWithContentDescription("打开菜单（轴上有只鸟）").assertExists()
        compose.onNodeWithContentDescription("打开菜单").assertDoesNotExist()
    }

    /**
     * 鸟是预烘贴图：同一张 `ImageBitmap` 反复取到的是**同一个实例**，不是每次重画。
     * 这条是「预烘」唯一的可测判据——画得好不好看只能上真机看。
     */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `鸟的贴图预烘且只烘一张`() {
        BirdSprite.resetForTest()
        val a = BirdSprite.image()
        val b = BirdSprite.image()

        assertSame("两次取到的必须是同一张预烘贴图", a, b)
        assertEquals(BirdSprite.WIDTH, a.width)
        assertEquals(BirdSprite.HEIGHT, a.height)
    }

    /**
     * 包一层 @Composable：`setContent` 的 lambda 是 composable，辅助函数也必须标。
     *
     * 名字首字母大写是 lint 的 `ComposableNaming` 要求的（@Composable 返回 Unit 的函数
     * 应当像类名那样大写开头）；上一版写成 `drawer` 直接让 lint 从 4 条 warning 变成 5 条。
     *
     * P7：原来的 `VineDrawer` 已变成独立的时光轴页 `AxisBody`（同样的藤蔓布局）。
     */
    @Composable
    private fun AxisBodyUnderTest(items: List<Item>) = AxisBody(
        items = items,
        onOpenItem = {},
    )

    /**
     * 5 条同一时刻的便签。
     *
     * 时间刻意取同一个值而不是「逐条减一分钟」：后者在 00:00 附近会跨日，
     * 那时这条用例会变成两个段、数量对不上，而失败信息完全看不出是日期边界。
     */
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
