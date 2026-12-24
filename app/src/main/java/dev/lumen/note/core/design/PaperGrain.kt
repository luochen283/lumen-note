package dev.lumen.note.core.design

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * 1.1.0：纸面颗粒（用户原话：「大背景可以加一点手写颗粒感」）。
 *
 * 不打包位图、不引入噪声库：用固定的栅格 + 哈希散出细点与极短的纤维。
 * 同一个 seed 每次画出来完全一样——重组或转屏不会让纸「抖一下」，
 * 截图对比也稳定（纯函数 [grainHash] 可单测）。
 *
 * 作为**覆盖层**而不是背景层：先画正常页面，再在最上面薄薄铺一层。
 * 若画在背景层，会被 Scaffold / Surface 的不透明底色整块盖住，加不加看不出区别。
 * 透明度默认压得很低（~0.045），文字仍要能看清；要把纸纹调浓就改 alpha。
 *
 * **P13：缓存主题无关的遮罩，而不是按主题色烘死的位图。**
 * 颗粒的几何（位置、形状、每个点的 alpha 权重）与主题无关，只有最终颜色与全局
 * alpha 随主题变。这里把几何一次性画进一张**白色** [ImageBitmap]（每像素的 alpha
 * 就是该点的权重），绘制时再用 [ColorFilter.tint] + [BlendMode.SrcIn] 按当前
 * [color] 着色；`color.copy(alpha = alpha)` 与原实现里每点 `color.copy(alpha = alpha * 权重)`
 * 的合成结果一致。
 *
 * 缓存挂在 [PaperGrainNode] 上（不是 `drawWithCache`）：`drawWithCache` 的元素在重组时
 * 会因 lambda 实例变化而失效（`DrawWithCacheElement.equals` 比较 lambda 引用 → update →
 * invalidateDrawCache），等于整屏几千个点每次重组都要重烘（纯重绘不会失效，但每次重组会）；
 * 自定义节点只在 **尺寸 / density / spacingDp / seed** 变化时重烘。主题色与 alpha 变化
 * 只更新字段并重绘（会重建 [ColorFilter]，但不重算颗粒几何）。
 *
 * 颜色/alpha 仍从调用方当前主题传进来，因此没有「缓存里留着旧主题色」的路径。
 */
fun Modifier.paperGrain(
    color: Color,
    alpha: Float = 0.045f,
    spacingDp: Float = 8f,
    seed: Int = 1101,
): Modifier = this then PaperGrainElement(color, alpha, spacingDp, seed)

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
 *
 * 该函数仍按传入的 [color] 直接上色（公开 API 与旧行为不变）；[paperGrain]
 * 会用白色 + `alpha = 1` 调用它来烘主题无关的遮罩。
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

/**
 * 颗粒遮罩的 `Modifier.Node`。颜色/alpha 只影响绘制；几何参数（尺寸、density、
 * spacingDp、seed）才需要重烘遮罩。每次重组默认会创建新的 [PaperGrainElement]，
 * 其 [equals] 比较全部参数，参数没变时不会被更新，更不会重烘。
 */
private class PaperGrainNode(
    color: Color,
    alpha: Float,
    spacingDp: Float,
    seed: Int,
) : Modifier.Node(), DrawModifierNode {

    private var color = color
    private var alpha = alpha
    private var spacingDp = spacingDp
    private var seed = seed

    /** 主题无关的白色 alpha 遮罩。 */
    private var mask: ImageBitmap? = null
    private var maskWidth = 0
    private var maskHeight = 0
    private var maskSpacingPx = 0f
    private var maskDensity = 0f
    private var maskSeed = 0

    /** 主题色 + alpha 的着色器；只有颜色/alpha 变化时才重建。 */
    private var tint: ColorFilter? = null

    fun update(color: Color, alpha: Float, spacingDp: Float, seed: Int) {
        val colorChanged = this.color != color || this.alpha != alpha
        val geometryChanged = this.spacingDp != spacingDp || this.seed != seed
        if (colorChanged) tint = null
        if (geometryChanged) mask = null
        this.color = color
        this.alpha = alpha
        this.spacingDp = spacingDp
        this.seed = seed
        if (colorChanged || geometryChanged) invalidateDraw()
    }

    override fun ContentDrawScope.draw() {
        drawContent()

        val width = size.width.roundToInt().coerceAtLeast(1)
        val height = size.height.roundToInt().coerceAtLeast(1)
        val spacingPx = spacingDp.dp.toPx()
        // 间距 <= 0 时 drawPaperGrain 本就不画任何东西；不为此分配位图。
        if (spacingPx <= 0f) return
        val densityValue = density

        val grain = mask?.takeIf {
            maskWidth == width &&
                maskHeight == height &&
                maskSpacingPx == spacingPx &&
                maskDensity == densityValue &&
                maskSeed == seed
        } ?: bakeMask(
            width = width,
            height = height,
            spacingPx = spacingPx,
            seed = seed,
            density = this,
            layoutDirection = layoutDirection,
        ).also {
            mask = it
            maskWidth = width
            maskHeight = height
            maskSpacingPx = spacingPx
            maskDensity = densityValue
            maskSeed = seed
        }

        val filter = tint ?: ColorFilter
            .tint(color = color.copy(alpha = alpha), blendMode = BlendMode.SrcIn)
            .also { tint = it }
        drawImage(
            image = grain,
            dstSize = IntSize(grain.width, grain.height),
            colorFilter = filter,
        )
    }

    private fun bakeMask(
        width: Int,
        height: Int,
        spacingPx: Float,
        seed: Int,
        density: Density,
        layoutDirection: LayoutDirection,
    ): ImageBitmap {
        val bitmap = ImageBitmap(width, height)
        CanvasDrawScope().draw(
            density = density,
            layoutDirection = layoutDirection,
            canvas = Canvas(bitmap),
            size = Size(width.toFloat(), height.toFloat()),
        ) {
            // 几何与权重烘成白色遮罩；主题色在 draw() 里用 ColorFilter 着色。
            drawPaperGrain(color = Color.White, alpha = 1f, spacingPx = spacingPx, seed = seed)
        }
        return bitmap
    }
}

private class PaperGrainElement(
    private val color: Color,
    private val alpha: Float,
    private val spacingDp: Float,
    private val seed: Int,
) : ModifierNodeElement<PaperGrainNode>() {

    override fun create(): PaperGrainNode = PaperGrainNode(color, alpha, spacingDp, seed)

    override fun update(node: PaperGrainNode) {
        node.update(color, alpha, spacingDp, seed)
    }

    override fun equals(other: Any?): Boolean =
        other is PaperGrainElement &&
            color == other.color &&
            alpha == other.alpha &&
            spacingDp == other.spacingDp &&
            seed == other.seed

    override fun hashCode(): Int {
        var result = color.hashCode()
        result = 31 * result + alpha.hashCode()
        result = 31 * result + spacingDp.hashCode()
        result = 31 * result + seed
        return result
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "paperGrain"
        properties["color"] = color
        properties["alpha"] = alpha
        properties["spacingDp"] = spacingDp
        properties["seed"] = seed
    }
}
