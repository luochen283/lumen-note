package dev.lumen.note.core.design

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 2.0 · F7：干燥标本罐（缓冲区入口）与顶栏搁板插画的 Compose 画法。
 *
 * 规格逐条照抄 `P17-plan/jar.html`（v14 口径）：
 * - 玻璃本体高 / 宽 = 1.35，软木塞高 / 宽 = 0.14；
 * - 颈半宽 0.375w，t&lt;0.050 直颈 → 0.170 肩收完 → 0.900 起底圆角；
 * - 四态填充 0 / 0.20 / 0.50 / 0.78（1–2 条浅底、3–5 条半满、6+ 全满）；
 * - 彩蛋按到达顺序画在堆面上：银杏（≥1）→ 橡子（≥2）→ 芒草（≥6）；
 * - 一面光：右内壁高光 0.084w、左内壁阴影 0.094w；
 * - 萤火 9 颗，固定种子，只在深色且 fill &gt; 0.4 时出现。
 *
 * 所有坐标以 **dp 为单位**：调用方用 `scale(density, density, pivot = Offset.Zero)` 把画布
 * 放大到像素，这样 jar.html 里的 1 个单位就是 1dp，几何数值可以 1:1 对照原型。
 * 颜色全部来自 [SpecimenPalette]，深浅两套只换调色板不换几何。
 *
 * 无设备，未验证真机观感；本文件只保证几何/配色与原型一致。
 */

/** 顶栏罐子的设计宽度（dp）。 */
internal const val SPECIMEN_JAR_W_DP = 34f

private const val AR_GLASS = 1.35f
private const val AR_CORK = 0.14f
private const val NECK_HW = 0.375f
private const val T_LIP = 0.050f
private const val T_SHLD = 0.170f
private const val T_BOT = 0.900f

/** 四态填充比例：0 / 1–2 / 3–5 / 6+。 */
internal fun specimenFillRatio(count: Int): Float = when {
    count <= 0 -> 0f
    count <= 2 -> 0.20f
    count <= 5 -> 0.50f
    else -> 0.78f
}

internal fun specimenGlassHeight(w: Float): Float = w * AR_GLASS

internal fun specimenTotalHeight(w: Float): Float = specimenGlassHeight(w) + w * AR_CORK

private fun specimenHw(t: Float): Float {
    if (t < T_LIP) return NECK_HW
    if (t < T_SHLD) {
        val u = (t - T_LIP) / (T_SHLD - T_LIP)
        return NECK_HW + (0.5f - NECK_HW) * (0.5f - 0.5f * cos((PI * u).toFloat()))
    }
    if (t < T_BOT) return 0.5f
    val u = (t - T_BOT) / (1f - T_BOT)
    return 0.5f * sqrt(max(0f, 1f - u * u * 0.90f))
}

/** 罐体轮廓：左半自顶向下 + 右半自底向上，闭合成一个口沿平齐的轮廓。 */
private fun jarOutlinePath(x: Float, yTop: Float, w: Float, gh: Float, inset: Float, n: Int = 200): Path {
    val cx = x + w / 2f
    val left = ArrayList<Offset>(n + 1)
    val right = ArrayList<Offset>(n + 1)
    for (i in 0..n) {
        val t = i / n.toFloat()
        val h = specimenHw(t) * w - inset
        if (h <= 0.3f) continue
        left += Offset(cx - h, yTop + t * gh)
        right += Offset(cx + h, yTop + t * gh)
    }
    return Path().apply {
        if (left.isEmpty()) return@apply
        moveTo(left[0].x, left[0].y)
        for (i in 1 until left.size) lineTo(left[i].x, left[i].y)
        for (i in right.indices.reversed()) lineTo(right[i].x, right[i].y)
        close()
    }
}

private fun jarBodyRightPoints(x: Float, yTop: Float, w: Float, gh: Float, n: Int = 110): List<Offset> {
    val cx = x + w / 2f
    val out = ArrayList<Offset>(n + 1)
    for (i in 0..n) {
        val t = i / n.toFloat()
        val h = specimenHw(t) * w
        if (h <= 0.3f) continue
        out += Offset(cx + h, yTop + t * gh)
    }
    return out
}

/**
 * 2.0 · F7：调色板（来自 jar.html 的 LIGHT / DARK）。
 *
 * 不引主题色：插画是固定的一套莫兰迪标本罐，深浅两套只换这里的颜色。
 */
internal data class SpecimenPalette(
    val dark: Boolean,
    val plankL: Color,
    val plank: Color,
    val plankD: Color,
    val glass: Color,
    val glassFill: Color,
    val wall: Color,
    val wallA: Float,
    val cav0: Color,
    val cav1: Color,
    val cork: Color,
    val corkD: Color,
    val corkT: Color,
    val lay: List<Color>,
    val line: Color,
    val leaf: List<Color>,
    val rib: Color,
    val twig: Color,
    val ginkgo: Color,
    val ginkgoD: Color,
    val acorn: Color,
    val acornL: Color,
    val cap: Color,
    val capL: Color,
    val capD: Color,
    val quill: Color,
    val quillE: Color,
    val quillL: Color,
    val ink: Color,
    val fire: Color,
    val rim: Color?,
    val moss: Color,
    val mossL: Color,
    val mossD: Color,
    val brass: Color,
    val brassD: Color,
    val brassL: Color,
    val wax: Color,
    val waxD: Color,
    val waxHi: Color,
    val letter: Color,
    val letterE: Color,
    val letterInk: Color,
)

internal object SpecimenPalettes {
    fun of(dark: Boolean): SpecimenPalette = if (dark) Dark else Light

    val Light = SpecimenPalette(
        dark = false,
        plankL = Color(0xFFC8AB88),
        plank = Color(0xFFAB8D68),
        plankD = Color(0xFF6B5540),
        glass = Color(0xFF8C9C8E),
        glassFill = Color(0x29FFFFFF),
        wall = Color(0xFF6F7F6F),
        wallA = 0.20f,
        cav0 = Color(0xFFFBFBF6),
        cav1 = Color(0xFFE9EFE6),
        cork = Color(0xFFC6A882),
        corkD = Color(0xFF8A6C4C),
        corkT = Color(0xFFD9C0A0),
        lay = listOf(Color(0xFFC4A472), Color(0xFFA1834F), Color(0xFF77603C)),
        line = Color(0xFF8B7350),
        leaf = listOf(Color(0xFFC3A574), Color(0xFFA98B5A), Color(0xFF8E8659)),
        rib = Color(0xFF7A6039),
        twig = Color(0xFF8A7256),
        ginkgo = Color(0xFFE0B24E),
        ginkgoD = Color(0xFF7E5A0C),
        acorn = Color(0xFFC19A66),
        acornL = Color(0xFFE4C28D),
        cap = Color(0xFF7E5C38),
        capL = Color(0xFFB08A58),
        capD = Color(0xFF3B2915),
        quill = Color(0xFFF2E5C8),
        quillE = Color(0xFF9C8557),
        quillL = Color(0xFFFCF4DE),
        ink = Color(0xFF241F19),
        fire = Color(0xFFF5C76B),
        rim = null,
        moss = Color(0xFF7E9166),
        mossL = Color(0xFFA6B88A),
        mossD = Color(0xFF516643),
        brass = Color(0xFFB5945B),
        brassD = Color(0xFF77592A),
        brassL = Color(0xFFCAAE78),
        wax = Color(0xFFA8554A),
        waxD = Color(0xFF7C3B34),
        waxHi = Color(0xFFD68C7D),
        letter = Color(0xFFFBF8F2),
        letterE = Color(0xFFD8CCB8),
        letterInk = Color(0xFFB3A794),
    )

    val Dark = SpecimenPalette(
        dark = true,
        plankL = Color(0xFF9E805F),
        plank = Color(0xFF7B5F45),
        plankD = Color(0xFF3A2A1C),
        glass = Color(0xFFAEB8AB),
        glassFill = Color(0x0DFFFFFF),
        wall = Color(0xFF000000),
        wallA = 0.34f,
        cav0 = Color(0xFF4A4234),
        cav1 = Color(0xFF2A251C),
        cork = Color(0xFFA08054),
        corkD = Color(0xFF54401F),
        corkT = Color(0xFFB58F62),
        lay = listOf(Color(0xFF9A7C4C), Color(0xFF85693E), Color(0xFF5F4B2C)),
        line = Color(0xFF6E5735),
        leaf = listOf(Color(0xFFA98C5C), Color(0xFF8F7448), Color(0xFF77724A)),
        rib = Color(0xFF5E4526),
        twig = Color(0xFF7A6344),
        ginkgo = Color(0xFFE8BC55),
        ginkgoD = Color(0xFF8A6410),
        acorn = Color(0xFFBE9862),
        acornL = Color(0xFFD9B37A),
        cap = Color(0xFF7E5C38),
        capL = Color(0xFF96714A),
        capD = Color(0xFF31200F),
        quill = Color(0xFFE8DEC6),
        quillE = Color(0xFF8A7E5F),
        quillL = Color(0xFFF7EFD9),
        ink = Color(0xFF141009),
        fire = Color(0xFFF5C76B),
        rim = Color(0xFFE6B86A),
        moss = Color(0xFF63764F),
        mossL = Color(0xFF8A9E6C),
        mossD = Color(0xFF37482C),
        brass = Color(0xFFA98C58),
        brassD = Color(0xFF67501F),
        brassL = Color(0xFFC0A170),
        wax = Color(0xFF8E4941),
        waxD = Color(0xFF5E2E28),
        waxHi = Color(0xFFB06A5C),
        letter = Color(0xFFCFC7B2),
        letterE = Color(0xFF7C7766),
        letterInk = Color(0xFF8A8374),
    )
}

// ------------------------------------------------------------------ 小工具

private inline fun DrawScope.withLocal(
    cx: Float,
    cy: Float,
    rotDeg: Float = 0f,
    scale: Float = 1f,
    block: DrawScope.() -> Unit,
) {
    withTransform({
        translate(cx, cy)
        if (rotDeg != 0f) rotate(rotDeg, pivot = Offset.Zero)
        if (scale != 1f) scale(scale, scale, pivot = Offset.Zero)
    }) { block() }
}

private fun DrawScope.drawPolyline(
    points: List<Offset>,
    color: Color,
    width: Float,
    cap: StrokeCap = StrokeCap.Round,
) {
    if (points.size < 2) return
    val path = Path().apply {
        moveTo(points[0].x, points[0].y)
        for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
    }
    drawPath(path, color, style = Stroke(width = width, cap = cap, join = StrokeJoin.Round))
}

// ------------------------------------------------------------------ 叶片 / 彩蛋

private fun DrawScope.drawLeafAt(
    cx: Float,
    cy: Float,
    L: Float,
    W: Float,
    rotDeg: Float,
    fill: Color,
    p: SpecimenPalette,
    rib: Boolean = true,
) {
    withLocal(cx, cy) {
        withLocal(0f, 0f, rotDeg) {
            val n = 22
            val up = ArrayList<Offset>(n + 1)
            val dn = ArrayList<Offset>(n + 1)
            for (i in 0..n) {
                val t = i / n.toFloat()
                val x = (t - 0.5f) * L
                val bend = 0.10f * L * sin((PI * t).toFloat())
                val h = (W / 2f) * sin((PI * t).toFloat()).coerceAtLeast(0f).pow(0.62f)
                up += Offset(x, -h + bend)
                dn += Offset(x, h + bend)
            }
            val path = Path().apply {
                moveTo(up[0].x, up[0].y)
                for (i in 1..n) lineTo(up[i].x, up[i].y)
                for (i in n downTo 0) lineTo(dn[i].x, dn[i].y)
                close()
            }
            drawPath(path, fill)
            drawPath(path, p.line.copy(alpha = 0.45f), style = Stroke(width = 0.55f))
            if (rib) {
                val ribPath = Path().apply {
                    moveTo(up[0].x * 0.74f, up[0].y * 0.74f)
                    for (i in 1..n) lineTo(up[i].x * 0.74f, up[i].y * 0.74f)
                }
                drawPath(ribPath, p.rib.copy(alpha = 0.72f), style = Stroke(width = 0.6f))
            }
        }
    }
}

private fun DrawScope.drawLeafMosaic(
    x0: Float,
    x1: Float,
    y0: Float,
    y1: Float,
    p: SpecimenPalette,
    n: Int,
    seed: Long,
    k: Float = 1f,
) {
    var st = seed
    fun rnd(): Float {
        st = (st * 1103515245L + 12345L) and 0x7fffffffL
        return st.toFloat() / 0x7fffffffL.toFloat()
    }
    val items = ArrayList<FloatArray>(n)
    for (i in 0 until n) {
        val px = x0 + (x1 - x0) * (0.02f + 0.96f * rnd())
        val py = y0 + (y1 - y0) * rnd()
        val L = (x1 - x0) * (0.15f + 0.09f * rnd()) * k
        items += floatArrayOf(px, py, L, -70f + 145f * rnd(), (i % 3).toFloat())
    }
    items.sortBy { it[1] }
    for (item in items) {
        val px = item[0]
        val py = item[1]
        val L = item[2]
        val rot = item[3]
        val ti = item[4].toInt()
        drawLeafAt(px, py, L, L * 0.50f, rot, p.leaf[ti], p, rib = L > 9f)
    }
}

private fun DrawScope.drawGinkgoLocal(r: Float, p: SpecimenPalette, rotDeg: Float, edgeCol: Color) {
    withLocal(0f, 0f, rotDeg) {
        val oy = 0.52f * r
        fun edge(a: Float): Offset {
            val rad = a * PI.toFloat() / 180f
            return Offset(sin(rad) * r, oy - cos(rad) * r)
        }
        val pts = ArrayList<Offset>()
        var a = -63f
        while (a <= -7f) {
            pts += edge(a)
            a += 3.5f
        }
        pts += Offset(-0.075f * r, oy - 0.905f * r)
        pts += Offset(0f, oy - 0.795f * r)
        pts += Offset(0.075f * r, oy - 0.905f * r)
        a = 7f
        while (a <= 63f) {
            pts += edge(a)
            a += 3.5f
        }
        pts += Offset(0.075f * r, oy + 0.02f * r)
        pts += Offset(0f, oy + 0.26f * r)
        pts += Offset(-0.075f * r, oy + 0.02f * r)
        val path = Path().apply {
            moveTo(pts[0].x, pts[0].y)
            for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
            close()
        }
        drawPath(path, edgeCol, style = Stroke(width = r * 0.13f, join = StrokeJoin.Round))
        drawPath(path, p.ginkgo)
        for (va in floatArrayOf(-44f, -24f, 24f, 44f)) {
            drawLine(
                p.ginkgoD.copy(alpha = 0.45f),
                Offset(0f, oy - 0.22f * r),
                edge(va),
                strokeWidth = r * 0.035f,
            )
        }
        drawLine(
            p.ginkgoD.copy(alpha = 0.5f),
            Offset(0f, oy - 0.30f * r),
            Offset(0f, oy - 0.80f * r),
            strokeWidth = r * 0.032f,
        )
        drawLine(
            p.ginkgoD,
            Offset(0f, oy + 0.02f * r),
            Offset(0f, oy + 0.30f * r),
            strokeWidth = r * 0.055f,
            cap = StrokeCap.Round,
        )
    }
}

private fun DrawScope.drawAcornLocal(r: Float, p: SpecimenPalette, tiltDeg: Float = 20f) {
    withLocal(0f, 0f, tiltDeg) {
        val nw = 0.335f * r
        val nut = Path().apply {
            moveTo(-nw, -0.18f * r)
            cubicTo(-nw, -0.52f * r, -nw * 0.62f, -0.60f * r, 0f, -0.60f * r)
            cubicTo(nw * 0.62f, -0.60f * r, nw, -0.52f * r, nw, -0.18f * r)
            cubicTo(nw, 0.14f * r, nw * 0.72f, 0.30f * r, 0f, 0.575f * r)
            cubicTo(-nw * 0.72f, 0.30f * r, -nw, 0.14f * r, -nw, -0.18f * r)
            close()
        }
        drawPath(nut, p.acorn)
        drawPath(nut, p.capD, style = Stroke(width = r * 0.05f, join = StrokeJoin.Round))
        drawOval(
            p.capD.copy(alpha = 0.18f),
            topLeft = Offset(0.05f * r - 0.24f * r, 0.30f * r - 0.22f * r),
            size = Size(0.48f * r, 0.44f * r),
        )
        val rim = Path().apply {
            moveTo(-nw * 0.08f, -0.565f * r)
            cubicTo(-nw * 0.68f, -0.50f * r, -nw * 1.02f, -0.34f * r, -nw * 1.02f, -0.12f * r)
        }
        drawPath(rim, p.acornL, style = Stroke(width = r * 0.12f, cap = StrokeCap.Round))

        val cw = nw * 1.20f
        val ch = 0.30f * r
        val cy = -0.56f * r
        val cap = Path().apply {
            moveTo(-cw, cy)
            cubicTo(-cw, cy - ch * 1.9f, cw, cy - ch * 1.9f, cw, cy)
            cubicTo(cw * 0.72f, cy + ch * 1.02f, cw * 0.34f, cy + ch * 1.18f, 0f, cy + ch * 1.22f)
            cubicTo(-cw * 0.34f, cy + ch * 1.18f, -cw * 0.72f, cy + ch * 1.02f, -cw, cy)
            close()
        }
        drawPath(cap, p.cap)
        drawPath(cap, p.capD, style = Stroke(width = r * 0.05f, join = StrokeJoin.Round))
        val capHi = Path().apply {
            moveTo(-cw * 0.78f, cy - ch * 0.28f)
            quadraticTo(-cw * 0.30f, cy - ch * 1.50f, 0f, cy - ch * 1.46f)
            quadraticTo(cw * 0.42f, cy - ch * 1.42f, cw * 0.78f, cy - ch * 0.28f)
        }
        drawPath(capHi, p.capL.copy(alpha = 0.55f), style = Stroke(width = r * 0.10f, cap = StrokeCap.Round))
        for (k in floatArrayOf(0.30f, 0.62f, 0.90f)) {
            val grain = Path().apply {
                moveTo(-cw * 0.86f, cy - ch * (1.05f - k))
                quadraticTo(0f, cy - ch * (0.30f - k * 0.7f), cw * 0.86f, cy - ch * (1.05f - k))
            }
            drawPath(grain, p.capL.copy(alpha = 0.55f), style = Stroke(width = r * 0.034f))
        }
        val stem = Path().apply {
            moveTo(0f, cy - ch * 0.86f)
            quadraticTo(r * 0.05f, cy - ch * 1.5f, r * 0.10f, cy - ch * 1.95f)
        }
        drawPath(stem, p.capD, style = Stroke(width = r * 0.055f, cap = StrokeCap.Round))
    }
}

private fun DrawScope.drawMiscanthusLocal(r: Float, p: SpecimenPalette, tiltDeg: Float = 0f) {
    withLocal(0f, 0f, tiltDeg) {
        val stem = Path().apply {
            moveTo(-0.08f * r, 0.95f * r)
            cubicTo(0f, 0.30f * r, 0.10f * r, -0.15f * r, 0.16f * r, -0.50f * r)
        }
        drawPath(stem, p.twig, style = Stroke(width = 0.075f * r, cap = StrokeCap.Round))
        withLocal(0.16f * r, -0.50f * r, 30f, 1.45f) {
            drawOval(
                p.quill.copy(alpha = 0.45f),
                topLeft = Offset((0.05f - 0.24f) * r, (-0.50f - 0.42f) * r),
                size = Size(0.48f * r, 0.84f * r),
            )
            var seed = 20261226L
            fun rnd(): Float {
                seed = (seed * 1103515245L + 12345L) and 0x7fffffffL
                return seed.toFloat() / 0x7fffffffL.toFloat()
            }
            for (i in 0 until 46) {
                val t = (i + 0.2f + rnd() * 0.6f) / 46f
                val y = (-0.06f - 0.86f * t) * r + (rnd() - 0.5f) * 0.07f * r
                val bx = 0.10f * r * sin((PI * t).toFloat()) + (rnd() - 0.5f) * 0.05f * r
                val side = if (i % 2 == 0) -1f else 1f
                val sideK = if (side < 0f) 0.55f else 1.15f
                val hl = (0.14f + 0.26f * sin((PI * t).toFloat())) * r * (0.65f + 0.55f * rnd())
                val ex = bx + side * hl * sideK
                val ey = y - hl * (0.25f + 0.40f * rnd())
                val c1 = rnd()
                val col = if (c1 < 0.22f) p.quillE else if (rnd() < 0.5f) p.quill else p.quillL
                val wd = (0.035f + 0.025f * rnd()) * r
                val strand = Path().apply {
                    moveTo(bx, y)
                    quadraticTo(bx + side * hl * sideK * 0.45f, y - hl * 0.12f, ex, ey)
                }
                drawPath(strand, col.copy(alpha = 0.75f), style = Stroke(width = wd, cap = StrokeCap.Round))
            }
        }
        drawLeafAt(-0.20f * r, 0.72f * r, 0.78f * r, 0.16f * r, -50f, p.leaf[1], p)
        drawLeafAt(0.08f * r, 0.80f * r, 0.66f * r, 0.14f * r, 30f, p.leaf[0], p)
    }
}

private fun DrawScope.drawFireflies(
    xl: Float,
    xr: Float,
    yt: Float,
    yb: Float,
    p: SpecimenPalette,
    phase: Float,
) {
    var seed = 17L
    fun rnd(): Float {
        seed = (seed * 1103515245L + 12345L) and 0x7fffffffL
        return seed.toFloat() / 0x7fffffffL.toFloat()
    }
    val cw = xr - xl
    val ch = yb - yt
    for (i in 0 until 9) {
        val px = xl + cw * (0.16f + 0.68f * rnd())
        val py = yt + ch * (0.14f + 0.66f * rnd())
        val core = 0.42f + 0.50f * rnd()
        val dur = 2.6f + 2.8f * rnd()
        val beg = -3.2f * rnd()
        val amp = 0.30f + 0.70f * rnd()
        val local = (((phase + (-beg / dur)) % 1f) + 1f) % 1f
        val pulse = 0.35f + 0.65f * (0.5f - 0.5f * cos((2f * PI.toFloat() * local)))
        drawCircle(p.fire.copy(alpha = 0.16f * amp * pulse), radius = core * 3.4f, center = Offset(px, py))
        drawCircle(p.fire.copy(alpha = 0.06f * amp * pulse), radius = core * 5.2f, center = Offset(px, py))
        drawCircle(Color(0xFFFFF3CF).copy(alpha = 0.30f + 0.65f * pulse), radius = core * 0.72f, center = Offset(px, py))
    }
}

// ------------------------------------------------------------------ 标本罐

/**
 * 画一只标本罐（设计单位 = dp）。
 *
 * [x] / [yBot] 是罐体左沿与罐底；[w] 是罐宽（34dp 顶栏版也走完整叶堆，无 simple 分支）；
 * [count] 决定四态填充与彩蛋；[fire] 只在深色下传 true。
 */
internal fun DrawScope.drawSpecimenJar(
    x: Float,
    yBot: Float,
    w: Float,
    count: Int,
    p: SpecimenPalette,
    fire: Boolean = false,
    firePhase: Float = 0f,
) {
    val cx = x + w / 2f
    val gh = specimenGlassHeight(w)
    val gTop = yBot - gh
    val inset = max(1.2f, w * 0.032f)
    val body = jarOutlinePath(x, gTop, w, gh, 0f)
    val cavity = jarOutlinePath(x, gTop, w, gh, inset)

    val cxl = x + inset + 0.3f
    val cxr = x + w - inset - 0.3f
    val ct = gTop
    val cb = yBot - w * 0.030f
    val cw = cxr - cxl
    val ch = cb - ct
    val fill = specimenFillRatio(count)

    // 12-28 深夜（用户：34dp 顶栏的罐子是「泥水」，「层次感去哪里了」）：
    // 旧版 `simple = w < 48f` 分支把拼贴和层界全砍了，只剩三块平色 → 泥水。
    // 现在 34dp 顶栏罐也走完整叶堆（叶拼贴 + 层界叶尖 + 表层叶），没有 simple 分支。

    // 玻璃本体
    drawPath(body, p.glassFill)
    drawPath(body, p.glass.copy(alpha = 0.92f), style = Stroke(width = 1f, join = StrokeJoin.Round))

    clipPath(cavity) {
        drawRect(
            brush = Brush.horizontalGradient(
                0f to p.cav1,
                0.62f to p.cav0,
                1f to p.cav1,
                startX = cxl,
                endX = cxr,
            ),
            topLeft = Offset(cxl, ct),
            size = Size(cw, ch),
        )
        if (p.dark) {
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color(0x00E6B86A),
                    1f to Color(0x2BE6B86A),
                    startY = ct + ch * 0.42f,
                    endY = ct + ch,
                ),
                topLeft = Offset(cxl, ct + ch * 0.42f),
                size = Size(cw, ch * 0.58f),
            )
        }

        if (fill > 0.01f) {
            val fh = ch * fill
            val top = cb - fh
            fun edge(y0: Float, u: Float): Float =
                y0 + cw * 0.030f * (0.5f - u) + cw * 0.015f * sin((u * 5.2f + 0.8f))

            fun band(y0: Float): Path {
                val path = Path()
                for (i in 0..40) {
                    val u = i / 40f
                    val px = cxl + cw * u
                    val py = edge(y0, u)
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.lineTo(cxr + 4f, cb + 10f)
                path.lineTo(cxl - 4f, cb + 10f)
                path.close()
                return path
            }

            fun shade(y0: Float): Brush = Brush.verticalGradient(
                0f to Color(0x002A2013),
                0.72f to Color(0x1A2A2013),
                1f to Color(0x472A2013),
                startY = y0 - cw * 0.04f,
                endY = cb + 10f,
            )

            val y3 = top + fh * 0.62f
            val y2 = top + fh * 0.31f

            val deep = band(y3)
            drawPath(deep, p.lay[2])
            drawPath(deep, shade(y3))
            drawLeafMosaic(cxl, cxr, y3 - fh * 0.01f, y3 + (y2 - y3) * 0.96f, p, 6, 11L)

            val middle = band(y2)
            drawPath(middle, p.lay[1])
            drawPath(middle, shade(y2))
            drawLeafMosaic(cxl, cxr, y2 - fh * 0.01f, y2 + (top - y2) * 0.96f, p, 6, 29L)

            val surface = band(top)
            drawPath(surface, p.lay[0])
            drawPath(surface, shade(top))
            drawLeafMosaic(
                cxl, cxr, top + 1f, cb - 1f, p,
                n = 15,
                seed = 47L,
                k = 1.12f,
            )

            run {
                val layers = arrayOf(y3 to 0.50f, y2 to 0.50f, top to 0.85f)
                for ((y0, op) in layers) {
                    val n = max(5, (cw / 9f).roundToInt())
                    for (i in 0 until n) {
                        val u0 = i / n.toFloat()
                        val u1 = (i + 1) / n.toFloat()
                        val um = (u0 + u1) / 2f
                        val y0a = edge(y0, u0)
                        val y1a = edge(y0, u1)
                        val ym = edge(y0, um)
                        val q = Path().apply {
                            moveTo(cxl + cw * u0, y0a)
                            quadraticTo(cxl + cw * um, ym - cw * 0.028f, cxl + cw * u1, y1a)
                        }
                        withTransform({ translate(0f, 1.15f) }) {
                            drawPath(
                                q,
                                Color(0xFF2A2013).copy(alpha = op * 0.34f),
                                style = Stroke(width = 1.5f, cap = StrokeCap.Round),
                            )
                        }
                        drawPath(q, p.line.copy(alpha = op), style = Stroke(width = 0.55f, cap = StrokeCap.Round))
                    }
                }
            }

            // 表层叶子
            val nl = if (count <= 2) 2 else 3
            val leafLen = cw * 0.255f
            val rots = intArrayOf(26, -30, 14)
            for (i in 0 until nl) {
                val lx = cxl + cw * (0.28f + 0.22f * i)
                val ly = top + fh * (0.055f + 0.030f * i)
                drawLeafAt(
                    cx = lx,
                    cy = ly,
                    L = leafLen * (0.94f + 0.06f * i),
                    W = leafLen * 0.44f,
                    rotDeg = rots[i % 3].toFloat(),
                    fill = p.leaf[i % 3],
                    p = p,
                )
            }

            // 彩蛋：按到达顺序踩在堆面上
            if (count >= 1) {
                val gr = cw * 0.185f
                val gx = cxl + cw * 0.300f
                val gy = top + fh * 0.198f
                withLocal(gx, gy, -14f, gr / 10f) { drawGinkgoLocal(10f, p, 0f, p.ginkgoD) }
            }
            if (count >= 2) {
                val ar = cw * 0.155f
                val ax = cxl + cw * 0.795f
                val ay = top + fh * 0.115f
                withLocal(ax, ay, 20f, ar / 10f) { drawAcornLocal(10f, p, 0f) }
            }
            if (count >= 6) {
                val pr = cw * 0.190f
                val px = cxl + cw * 0.515f
                val py = top + pr * 0.50f
                withLocal(px, py, -4f, pr / 10f) { drawMiscanthusLocal(10f, p, 0f) }
                val twig1 = Path().apply {
                    moveTo(cxl + cw * 0.24f, top + fh * 0.10f)
                    quadraticTo(cxl + cw * 0.20f, top - fh * 0.04f, cxl + cw * 0.172f, top - fh * 0.17f)
                }
                drawPath(twig1, p.twig, style = Stroke(width = 0.9f, cap = StrokeCap.Round))
                val twig2 = Path().apply {
                    moveTo(cxl + cw * 0.78f, top + fh * 0.08f)
                    quadraticTo(cxl + cw * 0.81f, top - fh * 0.03f, cxl + cw * 0.838f, top - fh * 0.13f)
                }
                drawPath(twig2, p.twig, style = Stroke(width = 0.8f, cap = StrokeCap.Round))
            }
        }

        if (fire && fill > 0.4f) drawFireflies(cxl, cxr, ct, cb, p, firePhase)

        // 一面光：右高光带、左阴影带
        val hlAlpha = if (p.dark) 0.20f else 0.46f
        val hlX = cxr - w * 0.084f
        drawRect(
            brush = Brush.horizontalGradient(
                0f to Color(0x00FFFFFF),
                0.72f to Color.White.copy(alpha = hlAlpha),
                1f to Color(0x00FFFFFF),
                startX = hlX,
                endX = cxr,
            ),
            topLeft = Offset(hlX, ct),
            size = Size(w * 0.084f, ch),
        )
        val shAlpha = if (p.dark) 0.30f else 0.16f
        drawRect(
            brush = Brush.horizontalGradient(
                0f to Color(0x00141610),
                0.55f to Color(0xFF141610).copy(alpha = shAlpha),
                1f to Color(0x00141610),
                startX = cxl,
                endX = cxl + w * 0.094f,
            ),
            topLeft = Offset(cxl, ct),
            size = Size(w * 0.094f, ch),
        )

        // 内壁轮廓
        drawPath(cavity, p.wall.copy(alpha = p.wallA), style = Stroke(width = 0.6f))
        // 夜间内壁玻璃光
        val rim = p.rim
        if (rim != null) {
            drawPath(
                cavity,
                rim.copy(alpha = 0.30f),
                style = Stroke(
                    width = 1.1f,
                    cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(26f, 14f), 0f),
                ),
            )
        }
    }

    // 口沿（v14 平口）：口线 + 口内玻璃厚度细线 + 口沿下高光
    val lipW = NECK_HW * w - inset
    drawLine(
        p.glass.copy(alpha = 0.62f),
        Offset(cx - lipW, gTop + ch * 0.026f),
        Offset(cx + lipW, gTop + ch * 0.026f),
        strokeWidth = 0.55f,
        cap = StrokeCap.Round,
    )
    drawLine(
        Color.White.copy(alpha = 0.55f),
        Offset(cx - lipW + 0.6f, gTop + 0.9f),
        Offset(cx + lipW - 0.6f, gTop + 0.9f),
        strokeWidth = 0.5f,
        cap = StrokeCap.Round,
    )

    // 软木塞
    val corkH = w * AR_CORK
    val ty = gTop - corkH
    val tW = w * 0.60f
    val bW = w * 0.70f
    val by = gTop + w * 0.02f
    val corkTopY = ty + corkH * 0.18f
    val corkPath = Path().apply {
        moveTo(cx - tW / 2f, corkTopY)
        lineTo(cx + tW / 2f, corkTopY)
        lineTo(cx + bW / 2f, by)
        lineTo(cx - bW / 2f, by)
        close()
    }
    drawPath(corkPath, p.cork)
    drawPath(corkPath, p.corkD, style = Stroke(width = 0.85f, join = StrokeJoin.Round))
    val corkEllipseTop = Offset(cx - tW / 2f, corkTopY - corkH * 0.18f)
    val corkEllipseSize = Size(tW, corkH * 0.36f)
    drawOval(p.corkT, topLeft = corkEllipseTop, size = corkEllipseSize)
    drawOval(p.corkD, topLeft = corkEllipseTop, size = corkEllipseSize, style = Stroke(width = 0.75f))
    drawLine(
        p.corkD.copy(alpha = 0.28f),
        Offset(cx - tW * 0.34f, ty + corkH * 0.42f),
        Offset(cx + tW * 0.34f, ty + corkH * 0.42f),
        strokeWidth = 0.5f,
    )

    // 受光侧外缘反光
    val rightPts = jarBodyRightPoints(x, gTop, w, gh).drop(10).take(36)
    if (rightPts.size > 2) drawPolyline(rightPts, Color.White.copy(alpha = 0.55f), 0.5f)

    // 底足两条弧
    drawJarFoot(cx, yBot, w, 0.020f, 0.300f, 0.020f, 0.55f, 0.55f, p.glass)
    drawJarFoot(cx, yBot, w, 0.056f, 0.238f, 0.015f, 0.30f, 0.40f, p.glass)
}

private fun DrawScope.drawJarFoot(
    cx: Float,
    yBot: Float,
    w: Float,
    dy: Float,
    hwq: Float,
    sag: Float,
    alpha: Float,
    sw: Float,
    color: Color,
) {
    val pts = ArrayList<Offset>(17)
    for (i in 0..16) {
        val u = i / 16f
        val px = cx + w * hwq * (1f - 2f * u)
        val py = yBot - w * dy + w * sag * sin((PI * u).toFloat()).coerceAtLeast(0f).pow(0.8f)
        pts += Offset(px, py)
    }
    drawPolyline(pts, color.copy(alpha = alpha), sw)
}

// ------------------------------------------------------------------ 苔藓

internal fun DrawScope.drawMossBand(
    a0: Float,
    a1: Float,
    b: Float,
    p: SpecimenPalette,
    seed: Int = 5,
    hMax: Float = 5f,
    vert: Boolean = false,
) {
    val n = max(28, (abs(a1 - a0) * 2.2f).roundToInt())
    var st = seed * 7919L + 13L
    fun rnd(): Float {
        st = (st * 1103515245L + 12345L) and 0x7fffffffL
        return st.toFloat() / 0x7fffffffL.toFloat()
    }
    val ph = rnd() * 6.283f
    val ph2 = rnd() * 6.283f
    fun hAt(i: Int): Float {
        val u = i / n.toFloat()
        val env = sin((PI * u).toFloat()).coerceAtLeast(0f).pow(0.38f)
        val wob = 0.58f + 0.30f * sin(u * 12.5f + ph) + 0.18f * sin(u * 29f + ph2)
        return max(0.32f, hMax * env * wob)
    }
    fun pt(u: Float, v: Float): Offset =
        if (vert) Offset(b + v, a0 + (a1 - a0) * u) else Offset(a0 + (a1 - a0) * u, b - v)

    val path = Path()
    val p0 = pt(0f, 0f)
    path.moveTo(p0.x, p0.y)
    for (i in 1..n) {
        val q = pt(i / n.toFloat(), hAt(i))
        path.lineTo(q.x, q.y)
    }
    for (i in n downTo 0) {
        val q = pt(i / n.toFloat(), -1.15f)
        path.lineTo(q.x, q.y)
    }
    path.close()
    drawPath(path, p.moss)

    val hi = Path()
    val h1 = pt(1f / n, hAt(1) - 0.22f)
    hi.moveTo(h1.x, h1.y)
    for (i in 2 until n) {
        val q = pt(i / n.toFloat(), hAt(i) - 0.22f)
        hi.lineTo(q.x, q.y)
    }
    drawPath(hi, p.mossL.copy(alpha = 0.8f), style = Stroke(width = 0.5f, cap = StrokeCap.Round))

    val lo = Path()
    val l1 = pt(1f / n, -0.9f)
    lo.moveTo(l1.x, l1.y)
    for (i in 2 until n) {
        val q = pt(i / n.toFloat(), -0.9f)
        lo.lineTo(q.x, q.y)
    }
    drawPath(lo, p.mossD.copy(alpha = 0.45f), style = Stroke(width = 0.5f, cap = StrokeCap.Round))

    for (k in 0 until 7) {
        val i = ((0.1f + 0.8f * rnd()) * n).roundToInt()
        val q = pt(i / n.toFloat(), hAt(i) * (0.25f + 0.5f * rnd()))
        val r = 0.25f + 0.35f * rnd()
        if (k % 2 == 1) {
            drawCircle(p.mossL.copy(alpha = 0.55f), radius = r, center = q)
        } else {
            drawCircle(p.mossD.copy(alpha = 0.4f), radius = r, center = q)
        }
    }
}

internal fun DrawScope.drawMossDrip(x: Float, y: Float, len: Float, p: SpecimenPalette, sway: Float = 1f) {
    val d = Path().apply {
        moveTo(x, y)
        quadraticTo(x - sway, y + len * 0.55f, x + sway * 0.4f, y + len)
    }
    drawPath(d, p.mossD, style = Stroke(width = 1.1f, cap = StrokeCap.Round))
    drawPath(d, p.mossL.copy(alpha = 0.5f), style = Stroke(width = 0.4f, cap = StrokeCap.Round))
}

internal fun DrawScope.drawMossPatch(cx: Float, cy: Float, r: Float, p: SpecimenPalette, seed: Int = 3) {
    val n = 44
    val path = Path()
    for (i in 0 until n) {
        val a = i / n.toFloat() * (2f * PI.toFloat())
        val rr = r * (1f + 0.10f * sin(a * 3f + seed * 0.9f) + 0.06f * sin(a * 7f + 2f))
        val px = cx + cos(a) * rr
        val py = cy + sin(a) * rr
        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
    }
    path.close()
    drawPath(path, p.moss)
}

// ------------------------------------------------------------------ 文具组

private fun DrawScope.drawWaxSeal(cx: Float, cy: Float, r: Float, p: SpecimenPalette) {
    val pts = ArrayList<Offset>(44)
    for (i in 0 until 44) {
        val a = i / 44f * (2f * PI.toFloat())
        val rr = r * (1f + 0.055f * sin(a * 6f + 0.7f) + 0.03f * sin(a * 11f + 1.9f))
        pts += Offset(cx + cos(a) * rr, cy + sin(a) * rr)
    }
    val path = Path().apply {
        moveTo(pts[0].x, pts[0].y)
        for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
        close()
    }
    drawPath(path, p.waxD)
    drawCircle(p.wax, radius = r * 0.78f, center = Offset(cx, cy))
    val hi = Path().apply {
        moveTo(cx - r * 0.62f, cy - r * 0.18f)
        quadraticTo(cx - r * 0.45f, cy - r * 0.62f, cx + r * 0.15f, cy - r * 0.62f)
    }
    drawPath(hi, p.waxHi.copy(alpha = 0.7f), style = Stroke(width = r * 0.30f, cap = StrokeCap.Round))
    drawCircle(p.waxD.copy(alpha = 0.45f), radius = r * 0.40f, center = Offset(cx, cy), style = Stroke(width = 0.7f))
    drawCircle(p.waxD.copy(alpha = 0.55f), radius = r * 0.12f, center = Offset(cx, cy))
}

private fun DrawScope.drawWaxStamp(cx: Float, cy: Float, p: SpecimenPalette) {
    withLocal(cx, cy, -24f) {
        val body = Path().apply {
            moveTo(8.6f, -3.3f)
            cubicTo(12f, -6.6f, 20.5f, -6.4f, 25f, -3.4f)
            cubicTo(26.2f, -1.2f, 26.2f, 1.2f, 25f, 3.4f)
            cubicTo(20.5f, 6.4f, 12f, 6.6f, 8.6f, 3.3f)
            close()
        }
        drawPath(body, p.cork)
        drawPath(body, p.corkD, style = Stroke(width = 0.7f))
        val hi = Path().apply {
            moveTo(12.6f, -4.4f)
            cubicTo(16f, -5.6f, 20.5f, -5.4f, 23.6f, -3.4f)
        }
        drawPath(hi, p.corkT.copy(alpha = 0.8f), style = Stroke(width = 1.2f, cap = StrokeCap.Round))
        val lo = Path().apply {
            moveTo(13f, 3.6f)
            cubicTo(16f, 4.6f, 20f, 4.5f, 23f, 3.1f)
        }
        drawPath(lo, p.corkD.copy(alpha = 0.45f), style = Stroke(width = 0.7f, cap = StrokeCap.Round))
        drawRoundRect(
            p.brassD,
            topLeft = Offset(5.4f, -4.7f),
            size = Size(3.4f, 9.4f),
            cornerRadius = CornerRadius(1.1f),
        )
        val die = Path().apply {
            moveTo(0f, -4.6f)
            lineTo(5.4f, -4.0f)
            lineTo(5.4f, 4.0f)
            lineTo(0f, 4.6f)
            close()
        }
        drawPath(die, p.brass)
        drawPath(die, p.brassD, style = Stroke(width = 0.6f))
        drawOval(p.brassL, topLeft = Offset(-1.9f, -4.6f), size = Size(3.8f, 9.2f))
        drawOval(p.brassD, topLeft = Offset(-1.9f, -4.6f), size = Size(3.8f, 9.2f), style = Stroke(width = 0.6f))
        drawOval(
            p.brassD.copy(alpha = 0.7f),
            topLeft = Offset(-1.0f, -3.0f),
            size = Size(2.0f, 6.0f),
            style = Stroke(width = 0.45f),
        )
    }
}

private fun DrawScope.drawQuill(x0: Float, y0: Float, x1: Float, y1: Float, W: Float, p: SpecimenPalette) {
    val len = hypot(x1 - x0, y1 - y0)
    val bow = len * 0.14f
    val ctl = Offset((x0 + x1) / 2f - bow * 0.6f, (y0 + y1) / 2f - bow * 0.3f)
    fun at(t: Float): Offset {
        val u = 1f - t
        return Offset(
            u * u * x0 + 2f * u * t * ctl.x + t * t * x1,
            u * u * y0 + 2f * u * t * ctl.y + t * t * y1,
        )
    }
    fun wAt(t: Float): Float {
        val t0 = 0.20f
        if (t < t0) return 0f
        val u = (t - t0) / (1f - t0)
        return W * sin((PI * (0.04f + 0.93f * u)).toFloat()).coerceAtLeast(0f).pow(0.46f) * (1f - 0.58f * u)
    }
    fun norm(t: Float): Offset {
        val q = at(t)
        val q2 = at(minOf(1f, t + 0.02f))
        val dx = q2.x - q.x
        val dy = q2.y - q.y
        val l = hypot(dx, dy).takeIf { it > 0f } ?: 1f
        return Offset(-dy / l, dx / l)
    }
    val n = 30
    val up = ArrayList<Offset>(n + 1)
    val dn = ArrayList<Offset>(n + 1)
    val mid = ArrayList<Offset>(n + 1)
    for (i in 0..n) {
        val t = i / n.toFloat()
        val q = at(t)
        val w = wAt(t)
        val nn = norm(t)
        mid += q
        up += Offset(q.x + nn.x * w, q.y + nn.y * w)
        dn += Offset(q.x - nn.x * w * 0.72f, q.y - nn.y * w * 0.72f)
    }
    val outline = Path().apply {
        moveTo(up[0].x, up[0].y)
        for (i in 1..n) lineTo(up[i].x, up[i].y)
        for (i in n downTo 0) lineTo(dn[i].x, dn[i].y)
        close()
    }
    drawPath(outline, p.quill)
    drawPath(outline, p.quillE, style = Stroke(width = 0.8f, join = StrokeJoin.Round))

    val shade = Path().apply {
        moveTo(mid[0].x, mid[0].y)
        for (i in 1..n) lineTo(mid[i].x, mid[i].y)
        for (i in n downTo 0) lineTo(dn[i].x, dn[i].y)
        close()
    }
    drawPath(shade, p.quillE.copy(alpha = 0.26f))

    var i = 7
    while (i < n) {
        val t = i / n.toFloat()
        val q = at(t)
        val w = wAt(t)
        val nn = norm(t)
        drawLine(
            p.quillE.copy(alpha = 0.45f),
            q,
            Offset(q.x + nn.x * w * 0.92f, q.y + nn.y * w * 0.92f),
            strokeWidth = 0.4f,
        )
        i += 2
    }
    val hi = Path()
    for (k in 7..n) {
        val q = up[k]
        if (k == 7) hi.moveTo(q.x, q.y) else hi.lineTo(q.x, q.y)
    }
    drawPath(hi, p.quillL, style = Stroke(width = 1.15f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    val t0 = at(0f)
    val t1 = at(1f)
    val midLine = Path().apply {
        moveTo(t0.x, t0.y)
        quadraticTo(ctl.x, ctl.y, t1.x, t1.y)
    }
    drawPath(midLine, p.quillE, style = Stroke(width = 0.8f, cap = StrokeCap.Round))
    drawLine(p.ink.copy(alpha = 0.75f), t0, Offset(t0.x - 1.1f, t0.y + 3.4f), strokeWidth = 0.85f)
}

/** 2.0 · F7：顶栏缠藤上的叶片（[drawLeafAt] 的 internal 出口，供搜索框右上角苔使用）。 */
internal fun DrawScope.drawVineLeaf(
    cx: Float,
    cy: Float,
    L: Float,
    W: Float,
    rotDeg: Float,
    fill: Color,
    p: SpecimenPalette,
) = drawLeafAt(cx, cy, L, W, rotDeg, fill, p, rib = true)

/** 2.0 · F7：顶栏缠藤末端的银杏（[drawGinkgoLocal] 的 internal 出口）。 */
internal fun DrawScope.drawVineGinkgo(
    cx: Float,
    cy: Float,
    r: Float,
    rotDeg: Float,
    p: SpecimenPalette,
) {
    withLocal(cx, cy) { drawGinkgoLocal(r, p, rotDeg, p.ginkgoD) }
}

/**
 * 顶栏右热区二：信 + 火漆 + 印章 + 黄铜墨水瓶 + 羽毛笔（彼此贴紧，但热区独立）。
 *
 * [x0] 是信纸左沿，[base] 是搁板上沿（所有物件都坐在/插在这条线上）。
 */
internal fun DrawScope.drawStationeryCluster(x0: Float, base: Float, p: SpecimenPalette) {
    val lw = 52f
    val lh = 26f
    val ly = base - lh

    // 后面那页，略转
    withTransform({ rotate(4f, pivot = Offset(x0 + 24f, base)) }) {
        drawRoundRect(
            p.letter.copy(alpha = 0.85f),
            topLeft = Offset(x0 + 3f, ly - 2f),
            size = Size(lw - 4f, lh - 2f),
            cornerRadius = CornerRadius(1.2f),
        )
        drawRoundRect(
            p.letterE,
            topLeft = Offset(x0 + 3f, ly - 2f),
            size = Size(lw - 4f, lh - 2f),
            cornerRadius = CornerRadius(1.2f),
            style = Stroke(width = 0.6f),
        )
    }

    // 前面那页 + 右上折角
    withTransform({ rotate(-4f, pivot = Offset(x0 + 24f, base)) }) {
        drawRoundRect(
            p.letter,
            topLeft = Offset(x0, ly),
            size = Size(lw, lh),
            cornerRadius = CornerRadius(1.2f),
        )
        drawRoundRect(
            p.letterE,
            topLeft = Offset(x0, ly),
            size = Size(lw, lh),
            cornerRadius = CornerRadius(1.2f),
            style = Stroke(width = 0.7f),
        )
        val fold = Path().apply {
            moveTo(x0 + lw - 9f, ly)
            lineTo(x0 + lw, ly)
            lineTo(x0 + lw, ly + 9f)
            close()
        }
        drawPath(fold, p.letterE.copy(alpha = 0.5f))
    }

    // 字迹
    for (k in 0 until 4) {
        val y = ly + 6f + k * 4.6f
        drawLine(
            p.letterInk.copy(alpha = 0.40f),
            Offset(x0 + 6f, y),
            Offset(x0 + 6f + if (k == 3) 22f else 38f, y),
            strokeWidth = 0.5f,
        )
    }

    // 火漆 + 火漆印章
    drawWaxSeal(x0 + 46f, base - 9f, 6.4f, p)
    drawWaxStamp(x0 + 58f, base - 7f, p)

    // 黄铜墨水瓶：下宽上窄
    val iw = 20f
    val ih = 19f
    val ix = x0 + 78f
    val bottle = Path().apply {
        moveTo(ix, base)
        lineTo(ix + 1.6f, base - ih + 5f)
        lineTo(ix + iw - 1.6f, base - ih + 5f)
        lineTo(ix + iw, base)
        close()
    }
    drawPath(bottle, p.brass)
    drawPath(bottle, p.brassD, style = Stroke(width = 0.8f))
    drawRoundRect(
        p.brassD.copy(alpha = 0.45f),
        topLeft = Offset(ix + 1.2f, base - ih + 3.6f),
        size = Size(iw - 2.4f, 2.6f),
        cornerRadius = CornerRadius(1f),
    )
    drawRoundRect(
        p.brassD,
        topLeft = Offset(ix + 4.2f, base - ih - 6f),
        size = Size(iw - 8.4f, 10.2f),
        cornerRadius = CornerRadius(1.2f),
    )
    val inkRx = (iw - 8.4f) / 2f - 0.2f
    val inkRy = 1.5f
    drawOval(
        p.ink,
        topLeft = Offset(ix + iw / 2f - inkRx, base - ih - 5.4f - inkRy),
        size = Size(inkRx * 2f, inkRy * 2f),
    )
    val sheen = Path().apply {
        moveTo(ix + 2.6f, base - ih + 4.5f)
        quadraticTo(ix + 1.6f, base - ih * 0.5f, ix + 2.0f, base - 2f)
    }
    drawPath(sheen, Color.White.copy(alpha = 0.30f), style = Stroke(width = 1.5f, cap = StrokeCap.Round))

    // 羽毛笔：笔杆插进瓶里，从瓶口斜向右上
    drawQuill(
        x0 = ix + iw / 2f - 1f,
        y0 = base - 5f,
        x1 = ix + iw / 2f + 18f,
        y1 = base - ih - 44f,
        W = 7.0f,
        p = p,
    )
}
