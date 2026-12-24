package dev.lumen.note.feature.timeline

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.lumen.note.core.design.BirdMood
import dev.lumen.note.core.design.BirdPose
import dev.lumen.note.core.design.BirdSprite
import dev.lumen.note.core.design.BirdVisit
import dev.lumen.note.core.design.CrowSprite
import dev.lumen.note.core.design.Ease
import dev.lumen.note.core.design.Motion
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** 顶栏左上角「轴 + 铃」的 testTag。 */
const val DOORBELL_BELL_TAG = "doorbell-bell"

/**
 * 顶栏左上角的「轴 + 铃」——左侧玻璃门菜单的入口（P7）。
 *
 * 用户第二轮反馈：「这里需要放到左边绿色框框住的地方。只露一个轴和铃铛就行」。
 * P9 起深色模式换成西式挂灯 + 乌鸦。
 *
 * **1.1.0 动画（[[D-005]] §16.2）**：
 * - 鸟/乌鸦不再瞬间出现/消失：[BirdVisit.poseAt] 给出 ABSENT / FLING_IN / PERCHED / FLING_OUT，
 *   飞入从左上方弧线落到轴上，飞离向右上方飞走，途中按姿态 alpha 淡入淡出；
 * - 点铃：铃（深色下是灯）绕悬点按 [Motion.bellShakeDeg] 阻尼摇晃（520ms），
 *   菜单延迟 [Motion.MENU_OPEN_DELAY_MS]（300ms）再展开——先看见铃摆，菜单已在路上；
 * - 深色灯的暖光按 [Motion.lampGlow] 做 3.8 秒一呼一吸的呼吸（内部 60ms 一帧，只重组这个小画布）。
 *
 * 时间全部由纯函数算；`nowMillis` 由顶栏按 [BirdVisit.nextClockDelayMs] 送来（飞行时密帧，平时省电）。
 */
@Composable
fun DoorbellBell(
    nowMillis: Long,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // P9：深色模式换「西式灯 + 乌鸦」。判据用背景相对亮度（不是 isSystemInDarkTheme：
    // 设置里的「深色」是显式 ThemeMode.DARK，跟系统无关）。
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val brass = MaterialTheme.colorScheme.secondary
    val pose = BirdVisit.poseAt(nowMillis)
    val perched = pose.perching
    val visitorDesc = if (dark) "灯上停着乌鸦" else "轴上有只鸟"

    // 点击摇晃：本地时钟只在这一只小画布上 30ms 跳一次，播完自动停。
    var shakeStart by remember { mutableStateOf<Long?>(null) }
    var shakeElapsed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(shakeStart) {
        val start = shakeStart ?: return@LaunchedEffect
        while (true) {
            val elapsing = System.currentTimeMillis() - start
            shakeElapsed = elapsing
            if (elapsing >= Motion.BELL_SHAKE_MS) break
            delay(30)
        }
        shakeStart = null
        shakeElapsed = Motion.BELL_SHAKE_MS
    }
    val shakeDeg = if (shakeStart != null) Motion.bellShakeDeg(shakeElapsed) else 0f

    // 灯的呼吸：只在深色下 60ms 一帧。浅色下没有灯，这个 effect 直接结束。
    var breatheNow by remember { mutableLongStateOf(nowMillis) }
    LaunchedEffect(dark) {
        if (!dark) {
            breatheNow = nowMillis
            return@LaunchedEffect
        }
        while (true) {
            breatheNow = System.currentTimeMillis()
            delay(60)
        }
    }
    val glaw = Motion.lampGlow(breatheNow)

    Box(
        modifier = modifier
            .size(width = 52.dp, height = 44.dp)
            .testTag(DOORBELL_BELL_TAG)
            .semantics {
                contentDescription = if (perched) "打开菜单（$visitorDesc）" else "打开菜单"
                stateDescription = if (dark) "深色·灯" else "浅色·铃"
            }
            .clickable(onClick = {
                shakeStart = System.currentTimeMillis()
                shakeElapsed = 0L
                onOpen()
            }),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            if (dark) {
                drawNightLamp(brass, glaw, shakeDeg * 0.55f)
                drawVisitBird(dark = true, pose = pose, w = size.width, h = size.height)
            } else {
                drawDayBell(brass, shakeDeg)
                drawVisitBird(dark = false, pose = pose, w = size.width, h = size.height)
            }
        }
    }
}

/**
 * 鸟/乌鸦按姿态画：飞入从左上方弧线落到停点，停住时在原位，飞离向右上方飞走。
 * 不可见时什么都不画（不是「画在某个默认位置然后透明」，避免测试/读屏把它当成停着）。
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawVisitBird(
    dark: Boolean,
    pose: BirdPose,
    w: Float,
    h: Float,
) {
    if (!pose.visibel || pose.alpha <= 0f) return
    val sprite = if (dark) CrowSprite.image() else BirdSprite.image()
    val dstW = 22.dp.toPx().toInt()
    val dstH = (dstW * sprite.height) / sprite.width
    val rodY = h * 0.30f
    // 停点：与 P9 的摆位一致（深色在灯罩上沿，浅色在轴右端上方）。
    val perchX = if (dark) {
        w * 0.50f - dstW / 2f
    } else {
        w - dstW - 2.dp.toPx()
    }
    val perchY = if (dark) {
        0f
    } else {
        rodY - dstH + 1.dp.toPx()
    }
    val offX = -dstW * 0.35f
    val offY = -dstH * 0.85f
    val exitX = w + dstW * 0.35f
    val exitY = -dstH * 0.85f

    val x: Float
    val y: Float
    when (pose.mood) {
        BirdMood.FLING_IN -> {
            // x 用 cubicOut 先快后慢，y 用 quadIn 轻轻加速落下；arc 只添一点上扬曲线
            val kx = Ease.cubicOut(pose.progress)
            val ky = Ease.quadIn(pose.progress)
            val arc = 4f * pose.progress * (1f - pose.progress)
            x = offX + (perchX - offX) * kx
            y = offY + (perchY - offY) * ky + dstH * 0.25f * arc
        }
        BirdMood.FLING_OUT -> {
            val kx = Ease.quadIn(pose.progress)
            val ky = Ease.quadIn(pose.progress)
            x = perchX + (exitX - perchX) * kx
            y = perchY + (exitY - perchY) * ky - dstH * 0.35f * (4f * pose.progress * (1f - pose.progress))
        }
        BirdMood.PERCHED -> {
            x = perchX
            y = perchY
        }
        BirdMood.ABSENT -> return
    }
    drawImage(
        image = sprite,
        srcOffset = IntOffset.Zero,
        srcSize = IntSize(sprite.width, sprite.height),
        dstOffset = IntOffset(x.roundToInt(), y.roundToInt()),
        dstSize = IntSize(dstW, dstH),
        alpha = Ease.clamp01(pose.alpha),
    )
}

/**
 * 浅色模式：一把「轴 + 铃」——P7/P8 的样子保留，1.1.0 给铃加上绕悬点 [shakeDeg] 的摇晃。
 * 与 [drawNightLamp] 一样，全是 Canvas 手画（不引图标库），颜色取主题 secondary。
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDayBell(brass: Color, shakeDeg: Float) {
    val w = size.width
    val h = size.height
    val rodY = h * 0.30f

    // ---- 轴（一小段黄铜杆，静态；铃绕着悬点摇晃）----
    drawLine(
        color = brass,
        start = Offset(4.dp.toPx(), rodY),
        end = Offset(w - 4.dp.toPx(), rodY),
        strokeWidth = 3.dp.toPx(),
        cap = StrokeCap.Round,
    )
    drawCircle(brass, radius = 2.5.dp.toPx(), center = Offset(4.dp.toPx(), rodY))
    drawCircle(brass, radius = 2.5.dp.toPx(), center = Offset(w - 4.dp.toPx(), rodY))

    // ---- 铃（老式咖啡店门铃的钟形铃，弹簧收到最短）----
    val bellX = w * 0.55f
    val springTop = rodY + 1.dp.toPx()
    val springBottom = rodY + 7.dp.toPx()
    rotate(shakeDeg, pivot = Offset(bellX, springTop)) {
        val spring = Path().apply {
            moveTo(bellX, springTop)
            cubicTo(bellX - 4.dp.toPx(), springTop + 2.dp.toPx(), bellX + 4.dp.toPx(), springBottom - 2.dp.toPx(), bellX, springBottom)
        }
        drawPath(spring, brass.copy(alpha = 0.85f), style = Stroke(width = 1.1.dp.toPx()))
        val dome = Path().apply {
            moveTo(bellX - 7.dp.toPx(), springBottom + 14.dp.toPx())
            cubicTo(
                bellX - 7.dp.toPx(), springBottom + 4.dp.toPx(),
                bellX - 3.dp.toPx(), springBottom,
                bellX, springBottom,
            )
            cubicTo(
                bellX + 3.dp.toPx(), springBottom,
                bellX + 7.dp.toPx(), springBottom + 4.dp.toPx(),
                bellX + 7.dp.toPx(), springBottom + 14.dp.toPx(),
            )
            close()
        }
        drawPath(dome, brass)
        drawCircle(brass.copy(alpha = 0.7f), radius = 1.6.dp.toPx(), center = Offset(bellX, springBottom + 15.dp.toPx()))
    }
}

/**
 * 深色模式：一盏西式挂灯（P9），1.1.0 加呼吸暖光与点击后绕横臂末端的轻晃。
 *
 * 造型：左墙的托架 → 横臂 → 吊链 → 灯顶盖 → 玻璃灯罩（带十字窗棂）→ 底座 → 小坠子。
 * [glaw] 是 [Motion.lampGlow] 的 0.84..1.12 倍率：乘在暖光 alpha 与光晕半径上。
 * [swayDeg] 只转吊链及以下的部分（墙托与横臂不动），否则整个托架会像松脱。
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawNightLamp(
    metal: Color,
    glaw: Float,
    swayDeg: Float,
) {
    val w = size.width
    val h = size.height
    val cx = w * 0.52f
    val armY = h * 0.18f
    val top = h * 0.30f
    val glassTop = h * 0.40f
    val glassBottom = h * 0.80f
    val glassLeft = cx - 9.dp.toPx()
    val glassW = 18.dp.toPx()
    val glow = Color(0xFFE8C98C)
    val strength = Ease.clamp01((glaw - 0.84f) / 0.28f) // 0..1 呼吸相位

    // 托架：墙上一小块 + 一根横臂 + 一个小卷（静态）
    drawLine(metal.copy(alpha = 0.85f), Offset(w * 0.08f, armY), Offset(cx, armY), strokeWidth = 2.2.dp.toPx(), cap = StrokeCap.Round)
    drawLine(metal.copy(alpha = 0.85f), Offset(w * 0.08f, armY - 5.dp.toPx()), Offset(w * 0.08f, armY + 9.dp.toPx()), strokeWidth = 2.2.dp.toPx(), cap = StrokeCap.Round)
    drawCircle(metal.copy(alpha = 0.9f), radius = 1.8.dp.toPx(), center = Offset(w * 0.08f, armY))

    rotate(swayDeg, pivot = Offset(cx, armY)) {
        // 吊链：从横臂垂到灯顶
        drawLine(metal.copy(alpha = 0.7f), Offset(cx, armY), Offset(cx, top), strokeWidth = 1.2.dp.toPx())

        // 灯顶盖（梯形）+ 小圆钮
        val cap = Path().apply {
            moveTo(cx - 3.dp.toPx(), top)
            lineTo(cx + 3.dp.toPx(), top)
            lineTo(cx + 8.dp.toPx(), glassTop)
            lineTo(cx - 8.dp.toPx(), glassTop)
            close()
        }
        drawPath(cap, metal)
        drawCircle(metal, radius = 1.5.dp.toPx(), center = Offset(cx, top - 1.dp.toPx()))

        // 玻璃罩里的暖光（径向渐变，中心亮、边缘化开；半径与透明度随呼吸 0.84..1.12 倍变化）
        val glowCenter = Offset(cx, (glassTop + glassBottom) / 2f)
        val glowRadius = glassW * (0.94f + 0.16f * strength)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    glow.copy(alpha = 0.46f + 0.18f * strength),
                    glow.copy(alpha = 0.08f + 0.05f * strength),
                    Color.Transparent,
                ),
                center = glowCenter,
                radius = glowRadius,
            ),
            radius = glowRadius,
            center = glowCenter,
        )

        // 玻璃罩：圆角矩形 + 十字窗棂（西式灯罩的格子）
        drawRoundRect(
            color = glow.copy(alpha = 0.14f + 0.05f * strength),
            topLeft = Offset(glassLeft, glassTop),
            size = Size(glassW, glassBottom - glassTop),
            cornerRadius = CornerRadius(5.dp.toPx()),
        )
        drawRoundRect(
            color = metal.copy(alpha = 0.9f),
            topLeft = Offset(glassLeft, glassTop),
            size = Size(glassW, glassBottom - glassTop),
            cornerRadius = CornerRadius(5.dp.toPx()),
            style = Stroke(width = 1.4.dp.toPx()),
        )
        drawLine(metal.copy(alpha = 0.65f), Offset(cx, glassTop), Offset(cx, glassBottom), strokeWidth = 1.dp.toPx())
        drawLine(metal.copy(alpha = 0.65f), Offset(glassLeft, (glassTop + glassBottom) / 2f), Offset(glassLeft + glassW, (glassTop + glassBottom) / 2f), strokeWidth = 1.dp.toPx())

        // 底座与坠子
        drawLine(metal.copy(alpha = 0.95f), Offset(glassLeft - 2.dp.toPx(), glassBottom), Offset(glassLeft + glassW + 2.dp.toPx(), glassBottom), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(metal.copy(alpha = 0.85f), radius = 1.3.dp.toPx(), center = Offset(cx, glassBottom + 2.5.dp.toPx()))
    }
}
