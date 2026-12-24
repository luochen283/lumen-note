package dev.lumen.note.feature.timeline

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.lumen.note.core.design.Motion
import dev.lumen.note.core.design.RabitMood
import kotlinx.coroutines.delay

/** 1.1.0：拖出屏幕删除时「兔子跑向树桩」动画层的 testTag。 */
const val DELETE_RABIT_TAG = "delete-rabit"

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
 * 树桩位置取松手点并夹进屏幕内边距：拖到屏幕外时仍然看得到树桩与兔子，而不是动画跑到屏幕外。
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
    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .testTag(DELETE_RABIT_TAG),
    ) {
        drawDeleteRabit(local, elapsed)
    }
}

private fun DrawScope.drawDeleteRabit(local: Offset, elapsedMs: Long) {
    val unit = 1.dp.toPx()
    val stumpW = 32f * unit
    val stumpH = 26f * unit
    val sx = local.x.coerceIn(stumpW / 2f + 4f * unit, (size.width - stumpW / 2f - 4f * unit).coerceAtLeast(stumpW / 2f + 4f * unit))
    val sy = local.y.coerceIn(stumpH / 2f + 10f * unit, (size.height - stumpH / 2f - 4f * unit).coerceAtLeast(stumpH / 2f + 10f * unit))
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
    // STUCK/ENTER 时桩面在前层盖住头/前半，只露后半身。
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
