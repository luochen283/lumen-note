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
 * 1.1.0：全应用统一的「左 → 右滑动 = 返回」手势（[[D-005]] §16.3）。
 *
 * 为什么重写而不是用 `ModalNavigationDrawer` 自带手势：
 * 用户真机反馈「长按拖条目到右边缘时二级菜单会展开」——那是 drawer 默认的横向手势，
 * 它跟「拖出屏幕删除」和「返回」抢同一条轨迹。现在 drawer 的 `gesturesEnabled = false`，
 * 手势统一由本文件的 [swipeRightTo] 承担：
 * - 非主页面：左→右滑过阈值 = `onBack()`；
 * - 主页面：左→右滑 = 打开现有**左侧**玻璃门菜单（用户原话纠正：「不是挪到右边」）。
 *
 * 只识别水平方向，垂直滚动列表不会触发；起点在每屏的**内容区**，不抢顶部返回按钮。
 * 阈值与方向做成纯函数 [isBackSwipe]，测试能直接钉住「向左滑不会触发」，
 * 避免重演 P9 右→左滑选与返回冲突的错位。
 */
enum class SwipeGesture {
    /** 左 → 右（手指向右移，dx 为正）。 */
    BACK,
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
