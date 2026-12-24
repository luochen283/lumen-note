package dev.lumen.note.core.design

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * 1.1.0：纸面颗粒（用户原话：「大背景可以加一点手写颗粒感」）。
 *
 * 不打包位图、不引入噪声库：用固定的栅格 + 哈希散出细点与极短的纤维。
 * 同一个 seed 每次画出来完全一样——重组或转屏不会让纸「抖一下」，
 * 截图对比也稳定（纯函数 [grainHash] 可单测）。
 *
 * 作为**覆盖层**而不是背景层：`drawWithCache` 先画正常页面，再在最上面薄薄铺一层。
 * 若画在背景层，会被 Scaffold / Surface 的不透明底色整块盖住，加不加看不出区别。
 * 透明度默认压得很低（~0.04），文字仍要能看清；要把纸纹调浓就改 alpha。
 *
 * 颗粒先画进一张与画布同尺寸的 [ImageBitmap] 并缓存在 `drawWithCache` 里：
 * 页面上的动画（灯呼吸、鸟飞、兔子跳）一帧一帧重绘时，只做一次 `drawImage`，
 * 不用每帧重算几千个点。尺寸变化/主题换色时缓存自动重建。
 */
fun Modifier.paperGrain(
    color: Color,
    alpha: Float = 0.045f,
    spacingDp: Float = 8f,
    seed: Int = 1101,
): Modifier = drawWithCache {
    val width = size.width.roundToInt().coerceAtLeast(1)
    val height = size.height.roundToInt().coerceAtLeast(1)
    val grain = ImageBitmap(width, height)
    val spacingPx = spacingDp.dp.toPx()
    CanvasDrawScope().draw(
        density = this,
        layoutDirection = layoutDirection,
        canvas = Canvas(grain),
        size = Size(width.toFloat(), height.toFloat()),
    ) {
        drawPaperGrain(color = color, alpha = alpha, spacingPx = spacingPx, seed = seed)
    }
    onDrawWithContent {
        drawContent()
        drawImage(image = grain, dstSize = IntSize(width, height))
    }
}

/** 把 [n] 散成一个 0..1 的确定性小数（32 位整数运算，跨设备一致）。 */
fun grainHash(n: Int): Float {
    var x = n * 374761393 + 668265263
    x = (x xor (x ushr 13)) * 1274126177
    x = x xor (x ushr 16)
    return (x and 0x7fffffff) / 2147483647f
}

/**
 * 在画布上铺颗粒。[spacingPx] 是栅格间距，每格最多一个点或一根短纤维。
 * 点在 0.86 以上的格子画成纤维，其余画成半径 0.3~1.3dp 的细点。
 */
fun DrawScope.drawPaperGrain(
    color: Color,
    alpha: Float = 0.045f,
    spacingPx: Float = 8.dp.toPx(),
    seed: Int = 1101,
) {
    if (size.width <= 0f || size.height <= 0f || spacingPx <= 0f) return
    val cols = (size.width / spacingPx).toInt() + 1
    val rows = (size.height / spacingPx).toInt() + 1
    val dot = 1.dp.toPx()
    for (row in 0 until rows) {
        for (col in 0 until cols) {
            val cell = seed + row * 7919 + col * 104729
            val h1 = grainHash(cell)
            val h2 = grainHash(cell + 17)
            val h3 = grainHash(cell + 31)
            val x = col * spacingPx + h1 * spacingPx
            val y = row * spacingPx + h2 * spacingPx
            if (h3 > 0.86f) {
                // 短纤维：略斜的一小截，像纸里混进的细麻丝。
                drawLine(
                    color = color.copy(alpha = alpha * (0.35f + 0.45f * h1)),
                    start = Offset(x, y),
                    end = Offset(x + (h2 - 0.5f) * spacingPx * 0.9f, y + spacingPx * 0.22f * (h1 - 0.5f)),
                    strokeWidth = dot * 0.7f,
                    cap = StrokeCap.Round,
                )
            } else {
                drawCircle(
                    color = color.copy(alpha = alpha * (0.22f + 0.68f * h3)),
                    radius = (0.3f + 1.0f * h2) * dot,
                    center = Offset(x, y),
                )
            }
        }
    }
}
