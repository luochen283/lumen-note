package dev.lumen.note.feature.timeline

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.lumen.note.core.design.Motion
import dev.lumen.note.core.design.RabitMood
import dev.lumen.note.core.design.isolatedDrawLayer
import kotlinx.coroutines.delay

/** 1.1.0：拖出屏幕删除时「兔子跑向树桩」动画层的 testTag。 */
const val DELETE_RABIT_TAG = "delete-rabit"

/**
 * P13 真机反馈（1.2.0）后新增：树桩中心到左右安全区边缘的最小距离（dp，树桩中心坐标）。
 *
 * 之前只按「树桩半径 + 4dp」夹取，树桩根须和兔子会被屏幕边缘截掉。这里要覆盖的
 * 不只是静止的树桩（根须最远 22.5dp），还有：
 * - STUCK 前 200ms 的 180° 翻转：耳朵/礼帽绕兔心扫过（最远约 34.2dp），再加 ±1.36dp 的拉扯；
 * - RUN 末段的前倾与 STUCK 翻转中的横向摆动。
 * 44dp = 34.2dp 扫掠半径 + 1.4dp 拉扯 + 约 8.4dp 余量。
 */
internal const val DELETE_STUMP_SIDE_SAFE_DP: Float = 44f

/**
 * P13 修复：树桩中心到顶部安全区边缘的最小距离（dp，树桩中心坐标）。
 *
 * 兔子在 STUCK 时的中心比树桩中心高 8.5 + 26/2 = 21.5dp；RUN 收尾与 STUCK 起始时
 * 耳朵/礼帽仍竖着（8° 前倾下最高约 34.1dp），RUN 末段还有最大 1.7dp 的上下颠：
 * 21.5 + 34.1 + 1.7 ≈ 57.3dp，取 62dp 留约 4.7dp 空气。这个值比左右边距大，
 * 因为树桩中心本身在兔子中心下方，不能只按兔子半径留边。
 */
internal const val DELETE_STUMP_TOP_SAFE_DP: Float = 62f

/**
 * P13 修复：树桩中心到底部安全区边缘的最小距离（dp，树桩中心坐标）。
 *
 * 树桩根须最低点在中心下方 26/2 + 4 + 1.5（圆帽）= 18.5dp；STUCK/ENTER 时
 * 兔子的耳朵虽然翻到下方，但一直藏在桩身里（最低约 +12.5dp），不会先露出桩底。
 * 取 24dp 留 5.5dp 空气；系统导航条高度另由 [WindowInsets] 的安全区叠加。
 */
internal const val DELETE_STUMP_BOTTOM_SAFE_DP: Float = 24f

/**
 * 纯函数（输入输出都是画布像素）：把松手点夹进删除动画的安全区，返回树桩中心。
 *
 * 安全区四边 = 系统栏/刘海（[insetLeft] 等，像素）+ 上面三个按树桩中心计的 dp 边距，
 * 因此兔子在 RUN / STUCK / ENTER 的任一瞬间、树桩本体的根须，都不会被屏幕或导航栏裁切。
 * [unit] 是 1dp 对应的像素数；测试时传 `unit = 1f` 即可把下面注释里的 dp 当像素用。
 *
 * 之前这里只按「树桩半径 + 4dp」夹取（上边 10dp、下边 4dp），完全没算兔子：3x 屏上
 * 树桩中心离右边只剩 60px，树桩根须与 180° 翻转中的耳朵会贴边/出屏。调用方仍用
 * 原始 [localX] 与画布中线判方向（见 [drawDeleteRabit]），本函数不会改变奔跑方向。
 *
 * 窄屏/极端分屏导致安全区装不下（min > max）时退回安全区中心，既不抛异常，
 * 也至少让树桩和兔子落在可见区域的中间而不是被夹到屏幕外。
 *
 * 三个 dp 常量是按当前 [drawRabit] / [drawStump] 的几何形状推出来的；以后改耳朵长度、
 * 树桩尺寸或翻转幅度时，要同步重算，否则这里留的边距会重新变成截断。
 */
internal fun deleteStumpCenter(
    localX: Float,
    localY: Float,
    viewWidth: Float,
    viewHeight: Float,
    unit: Float,
    insetLeft: Float = 0f,
    insetTop: Float = 0f,
    insetRight: Float = 0f,
    insetBottom: Float = 0f,
): Offset {
    val side = DELETE_STUMP_SIDE_SAFE_DP * unit
    val top = DELETE_STUMP_TOP_SAFE_DP * unit
    val bottom = DELETE_STUMP_BOTTOM_SAFE_DP * unit
    val minX = insetLeft + side
    val maxX = viewWidth - insetRight - side
    val minY = insetTop + top
    val maxY = viewHeight - insetBottom - bottom
    val x = if (minX <= maxX) {
        localX.coerceIn(minX, maxX)
    } else {
        (insetLeft + viewWidth - insetRight) / 2f
    }
    val y = if (minY <= maxY) {
        localY.coerceIn(minY, maxY)
    } else {
        (insetTop + viewHeight - insetBottom) / 2f
    }
    return Offset(x, y)
}

/**
 * 1.1.0：删除动画（用户原话：「一个穿戴整齐、带怀表的兔子跳进树桩」）。
 *
 * 用户真机反馈后的新时间线（[Motion.RABIT_TOTAL_MS] = 1640ms）：
 * 奔跑（加速起跑 → 匀速 → 到桩前收速）→ 钻入桩口卡住蹬腿 → 被吸进树桩。
 * 纯函数在 [Motion.rabitPoseAt] 里：RUN / STUCK / ENTER 三段的姿态、倾斜、摆腿与蹬腿相位都由它给出，
 * 这里只按 phase 画兔子与树桩。
 *
 * [windowPoint] 是松手时的窗口坐标（[dev.lumen.note.core.design.ItemDragController.position]），
 * [rootOrigin] 是根容器的窗口原点；两者相减得到画布坐标。动画放在根 Box 最上层、
 * 不接收点击；自己用 16ms 一跳推进，播完调 [onFinished] 移除。
 *
 * 树桩位置取松手点并夹进 [deleteStumpCenter] 的安全区：安全区把兔子 RUN/STUCK/ENTER 的
 * 耳朵、翻转扫掠、踢腿、树桩根须，以及系统栏（状态栏/导航栏/刘海）都算进去，
 * 拖到屏幕外时仍看得到完整的树桩与兔子，而不是动画贴着边缘被裁掉。
 */
@Composable
fun DeleteRabitOverlay(
    windowPoint: Offset,
    rootOrigin: Offset,
    startedAt: Long,
    onFinished: () -> Unit,
) {
    var nowMs by remember(startedAt) { mutableLongStateOf(startedAt) }
    LaunchedEffect(startedAt) {
        while (true) {
            val current = System.currentTimeMillis()
            nowMs = current
            if (Motion.rabitAnimationDone(current - startedAt)) break
            delay(16)
        }
        onFinished()
    }
    val local = windowPoint - rootOrigin
    val elapsed = (nowMs - startedAt).coerceAtLeast(0L)
    // 根 Box 是全屏 edge-to-edge 的，Canvas 也盖到状态栏/导航栏下面；
    // 把 safeDrawing（系统栏、刘海、瀑布屏）的高度交给纯函数，
    // 夹取出来的树桩与兔子才不会被导航条、状态栏或刘海挡住。
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val bars = WindowInsets.safeDrawing
    val insetLeft = bars.getLeft(density, layoutDirection).toFloat()
    val insetTop = bars.getTop(density).toFloat()
    val insetRight = bars.getRight(density, layoutDirection).toFloat()
    val insetBottom = bars.getBottom(density).toFloat()
    Canvas(
        modifier = Modifier
            .fillMaxSize()
            // P14：16ms 一帧的兔子层单独成层：它自己重录不再连带整屏（同屏卡片越多越贵）。
            .isolatedDrawLayer()
            .testTag(DELETE_RABIT_TAG),
    ) {
        drawDeleteRabit(local, elapsed, insetLeft, insetTop, insetRight, insetBottom)
    }
}

private fun DrawScope.drawDeleteRabit(
    local: Offset,
    elapsedMs: Long,
    insetLeft: Float,
    insetTop: Float,
    insetRight: Float,
    insetBottom: Float,
) {
    val unit = 1.dp.toPx()
    val stumpW = 32f * unit
    val stumpH = 26f * unit
    // 树桩中心：安全区覆盖兔子各阶段包围盒 + 树桩根须 + 系统栏；方向仍用原始 local.x 判定。
    val center = deleteStumpCenter(
        localX = local.x,
        localY = local.y,
        viewWidth = size.width,
        viewHeight = size.height,
        unit = unit,
        insetLeft = insetLeft,
        insetTop = insetTop,
        insetRight = insetRight,
        insetBottom = insetBottom,
    )
    val sx = center.x
    val sy = center.y
    val topY = sy - stumpH / 2f
    // 从屏幕中间那一侧跑向边缘的树桩；拖到左右边缘都由方向决定，落点不固定。
    val direction = if (local.x < size.width / 2f) 1f else -1f
    val fromX = sx + direction * 72f * unit
    val fromY = sy - 16f * unit
    // STUCK 时兔子绕自己的中心翻成 180°（头下尾上）：中心放在桩口上方 8.5dp，
    // 这样耳朵/礼帽都躲在桩身里，屁股、尾巴、两只后腿与半截外套留在桩口上面；
    // ENTER 下沉同时又缩到 0.55，耳朵也不会从桩底露出来。
    val stuckY = topY - 8.5f * unit
    // 旧的 heigh 参数保留，但现在只决定跑动上下颠、拉扯抖动与进入下沉的小幅比例。
    val runHop = 34f * unit
    val pose = Motion.rabitPoseAt(
        elapsingMs = elapsedMs,
        fromX = fromX,
        fromY = fromY,
        toX = sx,
        toY = stuckY,
        heigh = runHop,
    )
    // 先画兔子、后画树桩：RUN 靠近桩时下身自然被桩挡一点；
    // STUCK/ENTER 时桩面在前层盖住头/前半，只露后半身；翻上去的腿/尾巴在桩口上方，
    // 不会被桩面盖住（保持 P12 的遮挡层次，边缘安全区不改变它）。
    if (pose.visibel && pose.alpha > 0f) {
        drawRabit(
            center = Offset(pose.x, pose.y),
            u = unit * pose.scale,
            alpha = pose.alpha,
            mood = pose.mood,
            legSwing = pose.legSwing,
            kick = pose.kick,
            tiltDeg = pose.tiltDeg,
        )
    }
    drawStump(Offset(sx, sy), stumpW, stumpH, unit)
}

/**
 * 一只穿戴整齐的兔子：小礼帽、深色外套、领结、怀表链，奶油色身体。
 *
 * [legSwing] / [kick] 驱动两条后腿交替前后摆（跑）或左右蹬（卡住），
 * [tiltDeg] 绕身体中心旋转（RUN 前倾、STUCK/ENTER 头下尾上）；圆耳、礼帽、外套与怀表链全程保留。
 */
private fun DrawScope.drawRabit(
    center: Offset,
    u: Float,
    alpha: Float,
    mood: RabitMood = RabitMood.RUN,
    legSwing: Float = 0f,
    kick: Float = 0f,
    tiltDeg: Float = 0f,
) {
    fun p(x: Float, y: Float): Offset = Offset(center.x + x * u, center.y + y * u)

    val cream = Color(0xFFFFF7E8).copy(alpha = alpha)
    val coat = Color(0xFF3D4A43).copy(alpha = alpha)
    val gold = Color(0xFFC9A86A).copy(alpha = alpha)
    val pink = Color(0xFFD8A7A0).copy(alpha = alpha)
    val ink = Color(0xFF2F2B27).copy(alpha = alpha)

    // 卡住时用 kick（正弦左右交替），奔跑时用 legSwing（交替前后摆）；其余姿态腿归位。
    val swing = if (mood == RabitMood.STUCK) kick else legSwing
    val leftForward = if (swing > 0f) swing else 0f
    val rightForward = if (swing < 0f) -swing else 0f

    rotate(tiltDeg, pivot = center) {
        // 长耳朵（在头与帽子后面）
        drawLine(cream, p(-3.5f, -15f), p(-6.5f, -31f), strokeWidth = 5f * u, cap = StrokeCap.Round)
        drawLine(cream, p(3.5f, -15f), p(6f, -31f), strokeWidth = 5f * u, cap = StrokeCap.Round)
        drawLine(pink, p(-3.8f, -17f), p(-5.8f, -28f), strokeWidth = 1.4f * u, cap = StrokeCap.Round)
        drawLine(pink, p(3.8f, -17f), p(5.4f, -28f), strokeWidth = 1.4f * u, cap = StrokeCap.Round)

        // 尾巴与后脚：左右交替前后摆（legSwing）或蹬动（kick）
        drawCircle(cream, radius = 3.4f * u, center = p(-10f, 7f))
        val leftX = -9f + swing * 3.5f
        val rightX = 1f - swing * 3.5f
        val leftY = 11f + leftForward * 4f
        val rightY = 11f + rightForward * 4f
        drawOval(cream, topLeft = p(leftX, leftY), size = Size(8f * u, 4.5f * u))
        drawOval(cream, topLeft = p(rightX, rightY), size = Size(8f * u, 4.5f * u))

        // 身体与外套
        drawOval(cream, topLeft = p(-10f, -3f), size = Size(20f * u, 19f * u))
        drawRoundRect(coat, topLeft = p(-7f, -3f), size = Size(14f * u, 14f * u), cornerRadius = CornerRadius(4f * u))
        // 衬衫领口
        drawLine(cream, p(0f, -2f), p(-2.6f, 2.5f), strokeWidth = 1.5f * u, cap = StrokeCap.Round)
        drawLine(cream, p(0f, -2f), p(2.6f, 2.5f), strokeWidth = 1.5f * u, cap = StrokeCap.Round)
        // 领结
        drawCircle(Color(0xFFB07D76).copy(alpha = alpha), radius = 1.6f * u, center = p(-1.7f, -3.2f))
        drawCircle(Color(0xFFB07D76).copy(alpha = alpha), radius = 1.6f * u, center = p(1.7f, -3.2f))

        // 怀表与表链（外套右下口袋）
        drawLine(gold, p(4.2f, -1f), p(9f, 4f), strokeWidth = 0.9f * u, cap = StrokeCap.Round)
        drawCircle(gold, radius = 2.7f * u, center = p(10.2f, 5.2f))
        drawCircle(Color(0xFFF4E6C4).copy(alpha = alpha), radius = 1.7f * u, center = p(10.2f, 5.2f))
        drawLine(ink, p(10.2f, 5.2f), p(10.2f, 4f), strokeWidth = 0.6f * u, cap = StrokeCap.Round)
        drawLine(ink, p(10.2f, 5.2f), p(11.2f, 5.6f), strokeWidth = 0.6f * u, cap = StrokeCap.Round)

        // 头、眼睛、鼻子
        drawCircle(cream, radius = 7f * u, center = p(0f, -11f))
        drawCircle(ink, radius = 0.9f * u, center = p(-2.5f, -12f))
        drawCircle(ink, radius = 0.9f * u, center = p(2.5f, -12f))
        drawCircle(pink, radius = 1.1f * u, center = p(0f, -9f))

        // 小礼帽
        drawRoundRect(coat, topLeft = p(-4.5f, -25f), size = Size(9f * u, 6.5f * u), cornerRadius = CornerRadius(2f * u))
        drawLine(coat, p(-8f, -18.5f), p(8f, -18.5f), strokeWidth = 1.8f * u, cap = StrokeCap.Round)
        drawLine(gold, p(-4.5f, -20.6f), p(4.5f, -20.6f), strokeWidth = 0.8f * u, cap = StrokeCap.Round)
    }
}

private fun DrawScope.drawStump(center: Offset, w: Float, h: Float, unit: Float) {
    val wood = Color(0xFF8A6F58)
    val dark = Color(0xFF5C4636)
    val face = Color(0xFFB99A78)
    val left = center.x - w / 2f
    val top = center.y - h / 2f
    // 树桩根须
    drawLine(dark, Offset(left + 2f * unit, center.y + h / 2f), Offset(left - 5f * unit, center.y + h / 2f + 4f * unit), strokeWidth = 3f * unit, cap = StrokeCap.Round)
    drawLine(dark, Offset(center.x + w / 2f - 2f * unit, center.y + h / 2f), Offset(center.x + w / 2f + 5f * unit, center.y + h / 2f + 4f * unit), strokeWidth = 3f * unit, cap = StrokeCap.Round)
    // 桩身
    drawRoundRect(wood, topLeft = Offset(left, top), size = Size(w, h), cornerRadius = CornerRadius(6f * unit))
    drawLine(dark.copy(alpha = 0.45f), Offset(left + 6f * unit, top + 8f * unit), Offset(left + 6f * unit, top + h - 4f * unit), strokeWidth = 1f * unit)
    drawLine(dark.copy(alpha = 0.35f), Offset(center.x + 3f * unit, top + 9f * unit), Offset(center.x + 3f * unit, top + h - 3f * unit), strokeWidth = 1f * unit)
    // 桩口年轮与黑洞
    drawOval(face, topLeft = Offset(left, top - 4f * unit), size = Size(w, 10f * unit))
    drawOval(dark, topLeft = Offset(center.x - w * 0.24f, top - 1f * unit), size = Size(w * 0.48f, 5.4f * unit))
}
