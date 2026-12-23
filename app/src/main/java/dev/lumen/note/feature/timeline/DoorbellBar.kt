package dev.lumen.note.feature.timeline

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.lumen.note.core.design.BirdSprite
import dev.lumen.note.core.design.BirdVisit
import dev.lumen.note.core.design.CrowSprite

/** 顶栏左上角「轴 + 铃」的 testTag。 */
const val DOORBELL_BELL_TAG = "doorbell-bell"

/**
 * 顶栏左上角的「轴 + 铃」——左侧玻璃门菜单的入口（P7）。
 *
 * 用户第二轮反馈的原话：*「这里需要放到左边绿色框框住的地方。只露一个轴和铃铛就行」*。
 * 所以 P6 那根全宽的横杆门铃**收成一个小图标**，挂在顶栏的 navigationIcon 位（「拾光」标题左边），
 * 并且把藤、叶、玻璃底、「时光轴」文字全部去掉了——**只剩一根轴和一只铃**。
 *
 * 保留的只有 P6 的鸟彩蛋：`BirdVisit.perchAt(now)` 为真时，轴上停一只小鸟
 * （`contentDescription` 同时改口，读屏也能知道）。`BirdSprite` 的预烘贴图不浪费。
 *
 * 为什么还用 Canvas 手画而不是图标库：同一套莫兰迪配色、同一个黄铜铃；
 * 引一个 material-icons 依赖只为这一只铃不值。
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
    val perched = BirdVisit.perchAt(nowMillis)
    val visitorDesc = if (dark) "灯上停着乌鸦" else "轴上有只鸟"

    Box(
        modifier = modifier
            .size(width = 52.dp, height = 44.dp)
            .testTag(DOORBELL_BELL_TAG)
            .semantics {
                contentDescription = if (perched) "打开菜单（$visitorDesc）" else "打开菜单"
                stateDescription = if (dark) "深色·灯" else "浅色·铃"
            }
            .clickable(onClick = onOpen),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            if (dark) {
                drawNightLamp(brass)
                if (perched) {
                    val sprite = CrowSprite.image()
                    val dstW = 22.dp.toPx().toInt()
                    val dstH = (dstW * sprite.height) / sprite.width
                    drawImage(
                        image = sprite,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(sprite.width, sprite.height),
                        dstOffset = IntOffset((size.width * 0.50f - dstW / 2f).toInt(), 0),
                        dstSize = IntSize(dstW, dstH),
                    )
                }
            } else {
                drawDayBell(brass)
                if (perched) {
                    val sprite = BirdSprite.image()
                    val dstW = 22.dp.toPx().toInt()
                    val dstH = (dstW * sprite.height) / sprite.width
                    val rodY = size.height * 0.30f
                    drawImage(
                        image = sprite,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(sprite.width, sprite.height),
                        dstOffset = IntOffset((size.width - dstW - 2.dp.toPx()).toInt(), (rodY - dstH + 1.dp.toPx()).toInt()),
                        dstSize = IntSize(dstW, dstH),
                    )
                }
            }
        }
    }
}

/**
 * 浅色模式：一把「轴 + 铃」——P7/P8 的样子原样保留（用户没否它）。
 * 与 [drawNightLamp] 一样，全是 Canvas 手画（不引图标库），颜色取主题 secondary。
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDayBell(brass: Color) {
    val w = size.width
    val h = size.height
    val rodY = h * 0.30f

    // ---- 轴（一小段黄铜杆）----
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

/**
 * 深色模式：一盏西式挂灯（P9）。
 *
 * 造型：左墙的托架 → 横臂 → 吊链 → 灯顶盖 → 玻璃灯罩（带十字窗棂）→ 底座 → 小坠子。
 * 玻璃里画一团暖色径向光晕（`#E8C98C`，深底上对比 10.4:1）——这是「灯」的辨识点，
 * 不是一盏没有光的铁壳。
 *
 * **动画**：这里没有任何 `animate*` / `InfiniteTransition`。灯/铃切换只是 `if (dark)` 的
 * 静态分支；`perched` 仍是上一秒的 `doorbellClock` 算出来的 Boolean，切换是离散的。
 * P8 的白屏就来自「转场里前一屏还能被点到」，所以 P9 不给顶栏加任何过渡动画。
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawNightLamp(metal: Color) {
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

    // 托架：墙上一小块 + 一根横臂 + 一个小卷
    drawLine(metal.copy(alpha = 0.85f), Offset(w * 0.08f, armY), Offset(cx, armY), strokeWidth = 2.2.dp.toPx(), cap = StrokeCap.Round)
    drawLine(metal.copy(alpha = 0.85f), Offset(w * 0.08f, armY - 5.dp.toPx()), Offset(w * 0.08f, armY + 9.dp.toPx()), strokeWidth = 2.2.dp.toPx(), cap = StrokeCap.Round)
    drawCircle(metal.copy(alpha = 0.9f), radius = 1.8.dp.toPx(), center = Offset(w * 0.08f, armY))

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

    // 玻璃罩里的暖光（径向渐变，中心亮、边缘化开）
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(glow.copy(alpha = 0.55f), glow.copy(alpha = 0.10f), Color.Transparent),
            center = Offset(cx, (glassTop + glassBottom) / 2f),
            radius = glassW * 1.05f,
        ),
        radius = glassW * 1.05f,
        center = Offset(cx, (glassTop + glassBottom) / 2f),
    )

    // 玻璃罩：圆角矩形 + 十字窗棂（西式灯罩的格子）
    drawRoundRect(
        color = glow.copy(alpha = 0.16f),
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
