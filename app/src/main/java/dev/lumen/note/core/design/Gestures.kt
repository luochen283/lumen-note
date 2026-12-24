package dev.lumen.note.core.design

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/**
 * 1.1.0：全应用统一的水平滑动方向（[[D-005]] §16.3）。
 *
 * 为什么重写而不是用 `ModalNavigationDrawer` 自带手势：
 * 用户真机反馈「长按拖条目到右边缘时二级菜单会展开」——那是 drawer 默认的横向手势，
 * 它跟「拖出屏幕删除」和「返回」抢同一条轨迹。现在 drawer 的 `gesturesEnabled = false`，
 * 手势统一由本文件承担：
 * - 非主页面：左→右滑过阈值 = `onBack()`；
 * - 主页面：左→右滑 = 打开现有**左侧**玻璃门菜单（用户原话纠正：「不是挪到右边」）；
 * - 主页面玻璃门菜单已打开：右→左滑 = 关闭菜单、回主页面；
 * - 主页面内容区（P16 恢复）：右→左滑 = 进入关联选择态（[swipeHorizontal] 的 onSwipeLeft）。
 *
 * 只识别水平方向，垂直滚动列表不会触发；起点在每屏的**内容区**，不抢顶部返回按钮。
 * 阈值与方向做成纯函数 [isBackSwipe] / [isCloseSwipe] / [isSelectSwipe]，测试能直接钉住
 * 两个方向，避免重演 P9 右→左滑选与返回冲突的错位，也避免 1.1.0 抽屉打开后右→左关不掉。
 */
enum class SwipeGesture {
    /** 左 → 右（手指向右移，dx 为正）：二级页返回 / 主页面打开玻璃门菜单。 */
    BACK,

    /** 右 → 左（手指向左移，dx 为负）：关闭已打开的玻璃门菜单。 */
    CLOSE,
}

/**
 * 触发返回/召唤菜单的水平位移阈值，单位 **dp**（不是 px）。
 *
 * 1.1.0 审查时从 64px 改成 64dp：固定像素在高 dpi 屏上只有 ~21dp，手指轻轻一划就退出，
 * 正是「硬编码特解」的典型。调用方把它按当前 density 换成像素再交给纯函数。
 * 太短会把轻点/选中文字误判成滑动，太长则像拖不动。
 */
const val BACK_SWIPE_THRESHOLD_DP: Float = 64f

/** 纯函数：累计水平位移（像素）是否构成一次「左→右」滑动。 */
fun isBackSwipe(totalDx: Float, thresholdPx: Float): Boolean = totalDx >= thresholdPx

/**
 * 纯函数：累计水平位移（像素）是否构成一次「右→左」滑动（关闭玻璃门菜单）。
 *
 * 与 [isBackSwipe] 共用同一阈值但方向相反；dx 为负，所以用 `<= -thresholdPx`。
 * 左→右的手势（正 dx）永远不能触发关闭，反之亦然，避免两个方向互相误伤。
 */
fun isCloseSwipe(totalDx: Float, thresholdPx: Float): Boolean = totalDx <= -thresholdPx

/**
 * P16：纯函数——累计水平位移是否构成一次「右→左」的**选择**手势（进入关联选择态）。
 *
 * 与 [isCloseSwipe] 同方向（dx 为负）、同阈值（[BACK_SWIPE_THRESHOLD_DP]）。
 * 1.1.0 把 P9 的 `swipeLeftToSelect` 删掉时，主页面右→左就再没有语义；P16 用户反馈
 * 「主界面从右往左滑 无法正常唤起文档关联」→ 在**主页面内容区**这一层把它恢复。
 * 单独起名（不复用 isCloseSwipe）是为了让两条用途的测试断言各自可读。
 */
fun isSelectSwipe(totalDx: Float, thresholdPx: Float): Boolean = totalDx <= -thresholdPx

/**
 * 左→右滑动回调。在拖动期间消费事件，避免同一条轨迹被下层的点击/横向滚动当成别的手势。
 * 回调用 `rememberUpdatedState` 保鲜：界面重组换了 lambda 不用重建 pointerInput。
 */
fun Modifier.swipeRightTo(onSwipe: () -> Unit): Modifier = composed {
    val latest by rememberUpdatedState(onSwipe)
    val thresholdPx = with(LocalDensity.current) { BACK_SWIPE_THRESHOLD_DP.dp.toPx() }
    pointerInput(thresholdPx) {
        var total = 0f
        detectHorizontalDragGestures(
            onDragStart = { total = 0f },
            onHorizontalDrag = { change, amount ->
                total += amount
                change.consume()
            },
            onDragEnd = { if (isBackSwipe(total, thresholdPx)) latest() },
        )
    }
}

/**
 * 右→左滑动回调（手指向左移，dx 为负）：只在玻璃门菜单打开态挂在菜单/遮罩上，用来关菜单。
 *
 * 与 [swipeRightTo] 同一套手势检测与 dp 阈值，只把方向判定换成 [isCloseSwipe]。
 * 拖动期间同样消费水平事件，避免同一条轨迹漏到底下的主页面内容区再触发「左→右打开菜单」；
 * 纵向滚动不消费，所以门牌列表照常上下滚。
 */
fun Modifier.swipeLeftTo(onSwipe: () -> Unit): Modifier = composed {
    val latest by rememberUpdatedState(onSwipe)
    val thresholdPx = with(LocalDensity.current) { BACK_SWIPE_THRESHOLD_DP.dp.toPx() }
    pointerInput(thresholdPx) {
        var total = 0f
        detectHorizontalDragGestures(
            onDragStart = { total = 0f },
            onHorizontalDrag = { change, amount ->
                total += amount
                change.consume()
            },
            onDragEnd = { if (isCloseSwipe(total, thresholdPx)) latest() },
        )
    }
}

/**
 * P16：主界面**内容区**的双向水平手势——左→右 = 打开左侧玻璃门（[isBackSwipe]），
 * 右→左 = 进入关联选择态（[isSelectSwipe]）。
 *
 * **为什么合成一个检测器**：`detectHorizontalDragGestures` 在过阈值时会 `change.consume()`，
 * 同一条触摸轨迹只能被第一个认出的检测器消费。如果外层挂 [swipeRightTo]、里层（条目）再挂
 * 一个 `swipeLeftToSelect`，先到的那个把事件吃掉，另一个方向就永远收不到 → 两个方向必须
 * 由**同一个**检测器按总位移的正负分派。
 *
 * 只在主页面内容区（时光流列表 / 空态那个 Box）挂；二级页的 `swipeRightTo` 返回不受影响。
 */
fun Modifier.swipeHorizontal(onSwipeRight: () -> Unit, onSwipeLeft: () -> Unit): Modifier = composed {
    val latestRight by rememberUpdatedState(onSwipeRight)
    val latestLeft by rememberUpdatedState(onSwipeLeft)
    val thresholdPx = with(LocalDensity.current) { BACK_SWIPE_THRESHOLD_DP.dp.toPx() }
    pointerInput(thresholdPx) {
        var total = 0f
        detectHorizontalDragGestures(
            onDragStart = { total = 0f },
            onHorizontalDrag = { change, amount ->
                total += amount
                change.consume()
            },
            onDragEnd = {
                if (isBackSwipe(total, thresholdPx)) latestRight()
                else if (isSelectSwipe(total, thresholdPx)) latestLeft()
            },
        )
    }
}
