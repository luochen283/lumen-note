package dev.lumen.note.core.design

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow

/**
 * 条目拖拽（[[D-005]] §8.5）。
 *
 * **P6 从系统 drag-and-drop 换成应用内拖拽**，原因是被真实使用打了回来：
 * 之前用 `Modifier.dragAndDropSource` + `dragAndDropTarget`，真机上长按条目拖不上去。
 * 系统那套要过 `View.startDragAndDrop` → 窗口级 `DragEvent` 分发，中间任何一层
 * （列表对手指轨迹的消费、`Surface(onClick)` 的点击探测器、输入法窗口）都能把它吃掉，
 * 而且**在 JVM/Robolectric 里根本没法复现**——无设备时等于一条无法验证的路径。
 *
 * 换成本文件这套之后，拖拽全程是普通的 Compose 指针事件：
 * 长按起拖 → 记录手指位置 → 用落点的窗口矩形做命中测试 → 松手派发。
 * 好处三条，都是本项目当下真正缺的：
 * 1. **可测**：命中测试是纯函数（[ItemDragController.hitTest]），不依赖系统框架；
 * 2. **可控**：拖到一半、拖出列表、松手在空白处，行为都由我们决定；
 * 3. **有反馈**：跟手的幽灵卡片与落点高亮都是本层状态，不必等系统回调。
 *
 * 两条路径仍然都要存在（[[D-006]] F8）：拖拽在长列表里要先滚到顶部才好拖，
 * 行内「移入盒子…」对话框在任何滚动位置都只有一次点击的距离。两者最终调用
 * 同一个 `TimelineViewModel.moveTo(...)`。
 */

/** 拖拽载荷。[label] 只用于幽灵卡片上的字，不参与判定。 */
data class DraggedItem(val itemId: String, val label: String)

/** 1.1.0：删除区（窗口边缘内缩 [deleteEdgePx] 或窗口外）的虚拟落点 key，不会与盒子 id 相撞。 */
const val DELETE_ZONE_KEY = "\u0000delete-zone"

/**
 * 纯函数：拖拽点是否在「垃圾桶」区（任意超出屏幕边框的部分 + 贴边的一圈）。
 *
 * 用户原话：「垃圾桶位置不固定 = 任意超过屏幕边框的部分」。窗口外的点在某些系统上
 * 收不到事件，所以把窗口边缘内缩 [edgePx] 也算进去；盒子落点优先于删除区（见 [ItemDragController.hitTest]）。
 */
fun isInDeleteZone(point: Offset, window: Rect, edgePx: Float): Boolean {
    if (!window.contains(point)) return true
    val edge = if (edgePx < 0f) 0f else edgePx
    return point.x <= window.left + edge ||
        point.x >= window.right - edge ||
        point.y <= window.top + edge ||
        point.y >= window.bottom - edge
}

/**
 * 一个落点（盒子芯片）。
 *
 * [bounds] 是**窗口坐标**：拖拽位置也换算到窗口坐标再比，两边同一个参考系，
 * 不必关心各自嵌了几层 Box。
 */
data class DropTarget(
    val key: String,
    val bounds: Rect,
    val onDrop: (itemId: String) -> Unit,
)

/**
 * 拖拽状态机（[Stable]，不含 Android 依赖，可直接单测）。
 *
 * 三个状态字段都由 `mutableStateOf` 承载：界面读它们就自动重组——
 * [dragging] 决定要不要画幽灵，[hoveredKey] 决定哪块芯片高亮。
 */
@Stable
class ItemDragController {

    var dragging: DraggedItem? by mutableStateOf(null)
        private set

    var position: Offset by mutableStateOf(Offset.Zero)
        private set

    /** 当前手指压在哪块芯片上。null 表示不在任何落点上。 */
    var hoveredKey: String? by mutableStateOf(null)
        private set

    private val targets = mutableStateMapOf<String, DropTarget>()

    /** 1.1.0：整个窗口的边界（窗口坐标），用于判「拖出屏幕 / 贴边 = 删除区」。 */
    private var windowBounds: Rect? = null

    /** 删除区响应边宽（像素）；由界面按 [Motion.DELETE_EDGE_DP] 转成像素后设置。 */
    var deleteEdgePx: Float = 16f

    /** 1.1.0：松在删除区时执行（软删进回收站）。 */
    private var onDelete: ((DraggedItem) -> Unit)? = null

    fun setWindowBounds(bounds: Rect) {
        windowBounds = bounds
    }

    fun setDeleteHandler(handler: (DraggedItem) -> Unit) {
        onDelete = handler
    }

    fun start(itemId: String, label: String, windowPosition: Offset) {
        dragging = DraggedItem(itemId, label)
        position = windowPosition
        hoveredKey = hitTest(windowPosition)
    }

    fun move(windowPosition: Offset) {
        if (dragging == null) return
        position = windowPosition
        hoveredKey = hitTest(windowPosition)
    }

    /**
     * 松手。
     *
     * 只有「按在某个落点上」才算归类/删除成功；松在空白处一律视为取消——
     * 拖到一半又反悔的用户不该被静默归类进某个盒子或删掉。
     * 盒子优先于删除区：芯片/落点先命中就先算盒子。
     */
    fun end(): String? {
        val dragged = dragging ?: return null
        val key = hoveredKey
        reset()
        if (key == null) return null
        if (key == DELETE_ZONE_KEY) {
            onDelete?.invoke(dragged)
            return key
        }
        targets[key]?.onDrop?.invoke(dragged.itemId)
        return key
    }

    fun cancel() = reset()

    fun register(target: DropTarget) {
        targets[target.key] = target
    }

    fun unregister(key: String) {
        targets.remove(key)
        if (hoveredKey == key) hoveredKey = null
    }

    /**
     * 用当前已注册的落点做命中测试；都不中再看是否在窗口边缘删除区。
     *
     * 优先级：盒子落点 > 删除区 > 空白（取消）。先删后组会撞出「想拖进盒子却删了」，
     * 所以先算盒子。
     */
    fun hitTest(point: Offset): String? {
        val target = hitTest(point, targets.values)
        if (target != null) return target
        val window = windowBounds ?: return null
        return if (isInDeleteZone(point, window, deleteEdgePx)) DELETE_ZONE_KEY else null
    }

    private fun reset() {
        dragging = null
        hoveredKey = null
    }

    companion object {
        /**
         * 纯函数版本的命中测试。
         *
         * 抽成静态函数是为了不起界面就能断言：`Rect.contains` 的边界行为
         * （点在边上算不算命中）在这里钉死，界面层不必再想一遍。
         */
        fun hitTest(point: Offset, targets: Collection<DropTarget>): String? =
            targets.lastOrNull { it.bounds.contains(point) }?.key
    }
}

/**
 * 让一个可组合项成为拖拽源。长按起拖，手指位置换算成窗口坐标交给 [controller]。
 *
 * 为什么**不**在这里再挂 `onLongClick`：两者都吃长按，会出现「一拖就弹菜单」
 * 或「弹了菜单却没开始拖」的二选一缺陷。列表归类走行内的显式按钮。
 */
fun Modifier.itemDragSource(
    itemId: String,
    label: String,
    controller: ItemDragController,
): Modifier = composed {
    // 节点的窗口位置每次布局都可能变（滚动、插入新行），用状态接住，起拖时现取。
    var originInWindow by remember { mutableStateOf(Offset.Zero) }
    this
        .onGloballyPositioned { coords -> originInWindow = coords.positionInWindow() }
        .pointerInput(itemId, controller) {
            detectDragGesturesAfterLongPress(
                onDragStart = { local -> controller.start(itemId, label, originInWindow + local) },
                onDrag = { change, _ ->
                    // 必须消费：否则同一条手指轨迹还会被下面的列表当成滚动。
                    change.consume()
                    controller.move(originInWindow + change.position)
                },
                onDragEnd = { controller.end() },
                onDragCancel = { controller.cancel() },
            )
        }
}

/**
 * 让一个可组合项成为拖拽落点。
 *
 * 用 `boundsInWindow()` 而不是 `boundsInRoot()`：幽灵卡片画在根 `Box` 里，
 * 两者在 edge-to-edge 下可能差一个状态栏高度，混用会造成「看着对准了却没命中」。
 */
fun Modifier.boxDropTarget(
    controller: ItemDragController,
    key: String,
    onDrop: (String) -> Unit,
): Modifier = composed {
    val latest by rememberUpdatedState(onDrop)
    DisposableEffect(key) {
        onDispose { controller.unregister(key) }
    }
    this.onGloballyPositioned { coords ->
        controller.register(
            DropTarget(
                key = key,
                bounds = coords.boundsInWindow(),
                onDrop = { itemId -> latest(itemId) },
            )
        )
    }
}
