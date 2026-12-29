package dev.lumen.note.core.design

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * 藤蔓与银杏叶的绘制（[[D-005]] §8.7）。
 *
 * 全部用 `Path` + `drawPath` 画，**不引图片资源**：银杏叶是装饰，不是品牌资产。
 * 放 `res/drawable` 就得为 mdpi…xxxhdpi 各出一份，四份文件换来一片叶子不划算；
 * 矢量路径在任何密度下都不会糊。
 *
 * 颜色一律由调用方传入（取莫兰迪色板），本文件**不硬编码颜色**：
 * 写死一个浅灰在深色模式下会亮得刺眼，而「深色下也朴素」是 [[D-005]] §8.1 的要求。
 */

/**
 * 一片银杏叶的轮廓：扇形、上缘中间有缺口、叶柄朝下。
 *
 * [radius] 是「扇形的名义半径」，叶子最宽约 1.6 倍、最高约 1.7 倍。
 * 不按正方形外接框画：银杏叶本来就不是圆的，按外接框摆会让中间那道缺口看起来偏。
 */
fun ginkgoLeafPath(center: Offset, radius: Float): Path {
    val w = radius * 1.6f
    val h = radius * 1.7f
    val cx = center.x
    val baseY = center.y + h * 0.55f
    return Path().apply {
        moveTo(cx, baseY)
        // 左半：叶柄 → 左外缘 → 左上角
        cubicTo(
            cx - w * 0.06f, baseY - h * 0.35f,
            cx - w * 0.42f, baseY - h * 0.62f,
            cx - w * 0.50f, baseY - h * 0.98f,
        )
        // 左上叶缘：银杏叶边缘是圆的，不是尖的
        quadraticTo(cx - w * 0.30f, baseY - h * 1.16f, cx - w * 0.08f, baseY - h * 1.02f)
        // 中间缺口：两片叶瓣在这里分开
        lineTo(cx, baseY - h * 0.86f)
        lineTo(cx + w * 0.08f, baseY - h * 1.02f)
        quadraticTo(cx + w * 0.30f, baseY - h * 1.16f, cx + w * 0.50f, baseY - h * 0.98f)
        cubicTo(
            cx + w * 0.42f, baseY - h * 0.62f,
            cx + w * 0.06f, baseY - h * 0.35f,
            cx, baseY,
        )
        close()
    }
}

/**
 * 画一片叶子。[rotationDeg] 绕 [center] 旋转，叶柄方向随之变化。
 *
 * 叶脉是 5 条从叶柄射向扇缘的细线：没有它们，一片纯色扇面看起来像一块污渍，
 * 而银杏的辨识度几乎全在平行叶脉上。
 */
fun DrawScope.drawGinkgoLeaf(
    center: Offset,
    radius: Float,
    rotationDeg: Float,
    fill: Color,
    stroke: Color,
    strokeWidth: Float,
) {
    val path = ginkgoLeafPath(center, radius)
    val stem = Offset(center.x, center.y + radius * 1.7f * 0.55f)
    val tipY = center.y - radius * 0.95f
    rotate(rotationDeg, pivot = center) {
        // P9：纹理细化——叶面先铺一层错位的淡影（像纸上的压痕），再上正色与描边。
        drawPath(path, fill.copy(alpha = 0.45f), style = Stroke(width = strokeWidth * 1.8f))
        drawPath(path, fill)
        // 叶脉：7 条（原 5 条）从叶柄射向扇缘，中间的加粗
        listOf(-0.50f, -0.32f, -0.16f, 0f, 0.16f, 0.32f, 0.50f).forEach { factor ->
            drawLine(
                color = stroke,
                start = stem,
                end = Offset(
                    center.x + radius * 1.6f * factor,
                    tipY + kotlin.math.abs(factor) * radius * 0.55f,
                ),
                strokeWidth = strokeWidth * if (factor == 0f) 0.9f else 0.55f,
            )
        }
        drawPath(path, stroke, style = Stroke(width = strokeWidth))
    }
}

/**
 * 一根竖向藤：从 [top] 到 [bottom] 的波形主干。
 *
 * 用三次贝塞尔而不是折线：藤的辨识度在曲率连续，折线画出来像电线。
 * [waves] 决定摆动几次，调用方按高度给（每 160dp 一次）。
 *
 * 振幅刻意很小（调用方还给上限）：藤在列表里是**背景**，摆得太开就会和两侧文字打架。
 *
 * P9 纹理细化：一根藤改成三层画法——底层宽而淡的阴影、主色藤身、细的高光条，
 * 再在每节的拐点长一小卷须（[tendril]）。三层的宽度/透明度都是相对于传入的 [width]，
 * 调用方不用改。这是「质感」的实质：细线不会比一条粗线更有层次。
 */
fun DrawScope.drawVineSpine(
    top: Offset,
    bottom: Offset,
    color: Color,
    width: Float,
    waves: Int = 4,
    amplitude: Float = 6f,
) {
    val safeWaves = waves.coerceAtLeast(1)
    val stepY = (bottom.y - top.y) / safeWaves
    if (stepY == 0f) return
    val path = vineSpinePath(top, bottom, safeWaves, amplitude)

    // ① 背后阴影：宽 2.4 倍、很淡（叠影）
    drawPath(path, color.copy(alpha = 0.14f), style = Stroke(width = width * 2.4f))
    // ② 主藤身
    drawPath(path, color, style = Stroke(width = width))
    // ③ 高光细线（偏亮一档但不改色相）
    drawPath(path, color.copy(alpha = 0.30f), style = Stroke(width = width * 0.45f))

    // ④ 小卷须：每节拐点伸出一根短藤（P9 的纹理细节）
    for (i in 1 until safeWaves) {
        val y = top.y + stepY * i
        val dir = if (i % 2 == 0) 1f else -1f
        val tendril = Path().apply {
            moveTo(top.x, y)
            quadraticTo(
                top.x + amplitude * 2.1f * dir, y - stepY * 0.08f,
                top.x + amplitude * 2.0f * dir, y + stepY * 0.14f,
            )
        }
        drawPath(tendril, color.copy(alpha = 0.55f), style = Stroke(width = width * 0.55f))
    }
}

/** 藤主干路径（[drawVineSpine] 的几何部分，抽出来便于复用）。 */
private fun vineSpinePath(top: Offset, bottom: Offset, waves: Int, amplitude: Float): Path {
    val stepY = (bottom.y - top.y) / waves
    return Path().apply {
        moveTo(top.x, top.y)
        for (i in 0 until waves) {
            val y0 = top.y + stepY * i
            val y1 = top.y + stepY * (i + 1)
            val dir = if (i % 2 == 0) 1f else -1f
            cubicTo(
                top.x + amplitude * dir, y0 + stepY * 0.33f,
                top.x - amplitude * dir, y1 - stepY * 0.33f,
                top.x, y1,
            )
        }
    }
}

/**
 * 画一个「节」：一段的标题挂在这片叶子上。
 *
 * 与 [drawVineSpine] 分开，是为了让节点能不带主干单独画（例如抽屉顶部那一簇），
 * 也让测试只需关心「叶子画了没有」。
 */
fun DrawScope.drawGinkgoNode(
    center: Offset,
    radius: Float,
    fill: Color,
    stroke: Color,
    strokeWidth: Float,
) = drawGinkgoLeaf(
    center = center,
    radius = radius,
    rotationDeg = 0f,
    fill = fill,
    stroke = stroke,
    strokeWidth = strokeWidth,
)

/**
 * P9：关联文档的「背后叠置藤蔓」。
 *
 * 24dp 的空档里画三根从卡片中线往下爬的藤：中间一根主藤（不透明度最高），两侧各一根淡影。
 * 用三条不同振幅的贝塞尔让它们看起来是叠在一起的，而不是一条粗线。
 * 调用方（`ItemRow.LinkedVineStrip`）已经把这块空档算进了卡片高度。
 */
fun DrawScope.drawLinkedVineStack(count: Int, color: Color, strokeWidth: Float) {
    val cx = size.width / 2f
    val h = size.height
    val layers = if (count >= 2) 3 else 2
    for (i in 0 until layers) {
        val sep = (i - 1) * strokeWidth * 5.0f
        val alpha = if (i == 1) 0.75f else 0.28f
        val path = Path().apply {
            moveTo(cx, 0f)
            cubicTo(
                cx + sep * 0.5f, h * 0.35f,
                cx - sep * 0.6f, h * 0.65f,
                cx + sep, h,
            )
        }
        drawPath(
            path = path,
            color = color.copy(alpha = alpha),
            style = Stroke(width = strokeWidth * if (i == 1) 1f else 0.7f),
        )
    }
}

// =====================================================================
// 1.1.0：爬山虎（Boston ivy，五裂叶）——取代 P9 的银杏叶（用户第七轮 ⑦）。
// 图 2 的时间轴、图 4 的关联藤蔓覆盖/相邻连接都走这一套叶形，不再各画一份。
// =====================================================================

/**
 * 一片爬山虎叶的轮廓：五裂（左/右各两个侧裂 + 顶裂），基部在叶柄处收拢。
 *
 * 1.1.1 重画：叶形加宽并加深裂间凹口（原来侧裂像圆耳，现在有清楚的五裂尖），
 * 叶宽约 1.8r、高约 1.45r；轮廓顺时针从叶柄基画回叶柄基。
 * 不用圆/椭圆近似——爬山虎的辨识度就在「五裂 + 裂间凹口」。
 * [radius] 是名义半径，整片叶（含叶柄）约 1.05r 向下、0.78r 向上。
 */
fun bostonIvyLeafPath(center: Offset, radius: Float): Path {
    val r = radius
    val cx = center.x
    val cy = center.y
    return Path().apply {
        moveTo(cx, cy + r * 0.64f)
        // 左下裂片：外缘 → 叶尖 → 裂间凹口
        cubicTo(cx - r * 0.17f, cy + r * 0.50f, cx - r * 0.50f, cy + r * 0.60f, cx - r * 0.76f, cy + r * 0.41f)
        quadraticTo(cx - r * 0.91f, cy + r * 0.34f, cx - r * 0.89f, cy + r * 0.23f)
        quadraticTo(cx - r * 0.86f, cy + r * 0.13f, cx - r * 0.74f, cy + r * 0.10f)
        quadraticTo(cx - r * 0.65f, cy + r * 0.06f, cx - r * 0.56f, cy + r * 0.02f)
        quadraticTo(cx - r * 0.50f, cy - r * 0.02f, cx - r * 0.44f, cy - r * 0.05f)
        // 左上裂片：外缘 → 叶尖 → 靠顶裂的凹口
        cubicTo(cx - r * 0.57f, cy - r * 0.12f, cx - r * 0.73f, cy - r * 0.32f, cx - r * 0.67f, cy - r * 0.50f)
        quadraticTo(cx - r * 0.63f, cy - r * 0.61f, cx - r * 0.57f, cy - r * 0.53f)
        quadraticTo(cx - r * 0.38f, cy - r * 0.39f, cx - r * 0.22f, cy - r * 0.28f)
        quadraticTo(cx - r * 0.16f, cy - r * 0.23f, cx - r * 0.13f, cy - r * 0.19f)
        // 顶裂片（叶尖是全叶最高点）
        cubicTo(cx - r * 0.09f, cy - r * 0.40f, cx - r * 0.06f, cy - r * 0.67f, cx, cy - r * 0.78f)
        // 右侧按左侧镜像画回叶柄基
        cubicTo(cx + r * 0.06f, cy - r * 0.67f, cx + r * 0.09f, cy - r * 0.40f, cx + r * 0.13f, cy - r * 0.19f)
        quadraticTo(cx + r * 0.16f, cy - r * 0.23f, cx + r * 0.22f, cy - r * 0.28f)
        quadraticTo(cx + r * 0.38f, cy - r * 0.39f, cx + r * 0.57f, cy - r * 0.53f)
        quadraticTo(cx + r * 0.63f, cy - r * 0.61f, cx + r * 0.67f, cy - r * 0.50f)
        cubicTo(cx + r * 0.73f, cy - r * 0.32f, cx + r * 0.57f, cy - r * 0.12f, cx + r * 0.44f, cy - r * 0.05f)
        quadraticTo(cx + r * 0.50f, cy - r * 0.02f, cx + r * 0.56f, cy + r * 0.02f)
        quadraticTo(cx + r * 0.65f, cy + r * 0.06f, cx + r * 0.74f, cy + r * 0.10f)
        quadraticTo(cx + r * 0.86f, cy + r * 0.13f, cx + r * 0.89f, cy + r * 0.23f)
        quadraticTo(cx + r * 0.91f, cy + r * 0.34f, cx + r * 0.76f, cy + r * 0.41f)
        cubicTo(cx + r * 0.50f, cy + r * 0.60f, cx + r * 0.17f, cy + r * 0.50f, cx, cy + r * 0.64f)
        close()
    }
}

/**
 * 叶面左半的暗部（叶脉之间的水墨阴影）。
 *
 * 直接把「左侧半边轮廓」以叶脉汇点为原点缩到 0.86 倍：爬山虎叶从叶脉汇点看是星形，
 * 缩完的边界必然整个落在原叶内，不依赖 clip，也不会从裂口处漏出去。
 */
private fun bostonIvyShadePath(center: Offset, radius: Float): Path {
    val r = radius
    val cx = center.x
    val cy = center.y
    val hub = Offset(cx, cy + r * 0.16f)
    val scale = 0.86f
    fun p(x: Float, y: Float): Offset {
        val px = cx + x * r
        val py = cy + y * r
        return Offset(hub.x + (px - hub.x) * scale, hub.y + (py - hub.y) * scale)
    }
    return Path().apply {
        moveTo(hub.x, hub.y)
        val base = p(0f, 0.64f)
        lineTo(base.x, base.y)
        // 左下裂片
        val a1 = p(-0.17f, 0.50f)
        val a2 = p(-0.50f, 0.60f)
        val a3 = p(-0.76f, 0.41f)
        cubicTo(a1.x, a1.y, a2.x, a2.y, a3.x, a3.y)
        val a4 = p(-0.91f, 0.34f)
        val a5 = p(-0.89f, 0.23f)
        quadraticTo(a4.x, a4.y, a5.x, a5.y)
        val a6 = p(-0.86f, 0.13f)
        val a7 = p(-0.74f, 0.10f)
        quadraticTo(a6.x, a6.y, a7.x, a7.y)
        val a8 = p(-0.65f, 0.06f)
        val a9 = p(-0.56f, 0.02f)
        quadraticTo(a8.x, a8.y, a9.x, a9.y)
        val a10 = p(-0.50f, -0.02f)
        val a11 = p(-0.44f, -0.05f)
        quadraticTo(a10.x, a10.y, a11.x, a11.y)
        // 左上裂片
        val a12 = p(-0.57f, -0.12f)
        val a13 = p(-0.73f, -0.32f)
        val a14 = p(-0.67f, -0.50f)
        cubicTo(a12.x, a12.y, a13.x, a13.y, a14.x, a14.y)
        val a15 = p(-0.63f, -0.61f)
        val a16 = p(-0.57f, -0.53f)
        quadraticTo(a15.x, a15.y, a16.x, a16.y)
        val a17 = p(-0.38f, -0.39f)
        val a18 = p(-0.22f, -0.28f)
        quadraticTo(a17.x, a17.y, a18.x, a18.y)
        val a19 = p(-0.16f, -0.23f)
        val a20 = p(-0.13f, -0.19f)
        quadraticTo(a19.x, a19.y, a20.x, a20.y)
        // 顶裂左缘
        val a21 = p(-0.09f, -0.40f)
        val a22 = p(-0.06f, -0.67f)
        val a23 = p(0f, -0.78f)
        cubicTo(a21.x, a21.y, a22.x, a22.y, a23.x, a23.y)
        close()
    }
}

/** 右上裂片的叶面高光（一小片透亮的叶肉，边缘仍在轮廓内）。 */
private fun bostonIvySheenPath(center: Offset, radius: Float): Path {
    val r = radius
    val cx = center.x
    val cy = center.y
    return Path().apply {
        moveTo(cx + r * 0.10f, cy + r * 0.14f)
        quadraticTo(cx + r * 0.22f, cy - r * 0.06f, cx + r * 0.28f, cy - r * 0.26f)
        quadraticTo(cx + r * 0.40f, cy - r * 0.38f, cx + r * 0.52f, cy - r * 0.48f)
        quadraticTo(cx + r * 0.44f, cy - r * 0.28f, cx + r * 0.38f, cy - r * 0.14f)
        quadraticTo(cx + r * 0.27f, cy + r * 0.02f, cx + r * 0.12f, cy + r * 0.18f)
        close()
    }
}

/**
 * 画一片爬山虎叶：[rotationDeg] 绕 [center] 旋转。
 *
 * 多层画法（图 4 的常春藤叶质感）：淡影 → 叶底色 → 左半暗部 → 右上高光 →
 * 五条主叶脉（顶裂略粗；大叶另有分叉细脉）→ 柔边描线 → 清晰轮廓 → 叶柄短梗。
 * 6 参数版本不另收暗部/高光色：暗部由 [stroke] 降透明得到，高光由 [fill] 得到。
 */
fun DrawScope.drawBostonIvyLeaf(
    center: Offset,
    radius: Float,
    rotationDeg: Float,
    fill: Color,
    stroke: Color,
    strokeWidth: Float,
) {
    drawBostonIvyLeaf(
        center = center,
        radius = radius,
        rotationDeg = rotationDeg,
        fill = fill,
        stroke = stroke,
        strokeWidth = strokeWidth,
        shade = stroke.copy(alpha = stroke.alpha * 0.38f),
        highlight = fill.copy(alpha = fill.alpha * 0.92f),
    )
}

/**
 * 带独立暗部/高光色的爬山虎叶。与 6 参数版本同源，供卡片覆盖、时间轴与衬底使用。
 *
 * 颜色一律来自调用方；[shade] / [highlight] 的不透明度会被内部各层按比例相乘，
 * 因此调用方可以用 `scrim.copy(alpha = …)` 控制深浅，深色模式不必另写一套色板。
 */
fun DrawScope.drawBostonIvyLeaf(
    center: Offset,
    radius: Float,
    rotationDeg: Float,
    fill: Color,
    stroke: Color,
    strokeWidth: Float,
    shade: Color,
    highlight: Color,
) {
    if (radius <= 0f || strokeWidth <= 0f) return
    val r = radius
    val cx = center.x
    val cy = center.y
    val body = bostonIvyLeafPath(center, radius)
    val cast = bostonIvyLeafPath(Offset(cx + r * 0.06f, cy + r * 0.07f), r * 0.97f)
    val shadePath = bostonIvyShadePath(center, radius)
    val sheenPath = bostonIvySheenPath(center, radius)
    val hub = Offset(cx, cy + r * 0.16f)
    val base = Offset(cx, cy + r * 0.64f)
    val stemTip = Offset(cx + r * 0.03f, cy + r * 1.04f)
    val petiole = Path().apply {
        moveTo(base.x, base.y)
        cubicTo(cx - r * 0.01f, cy + r * 0.75f, cx + r * 0.06f, cy + r * 0.88f, stemTip.x, stemTip.y)
    }
    // 五个裂片尖直接落到局部变量：原来每片叶都先建一个 5 元素列表再遍历，
    // 覆盖档 27 片叶时就是一帧 27 个列表 + 27 个迭代器；几何完全不变。
    val tipL1 = Offset(cx - r * 0.78f, cy + r * 0.16f)
    val tipL2 = Offset(cx - r * 0.56f, cy - r * 0.45f)
    val tipC = Offset(cx, cy - r * 0.76f)
    val tipR2 = Offset(cx + r * 0.56f, cy - r * 0.45f)
    val tipR1 = Offset(cx + r * 0.78f, cy + r * 0.16f)
    val veinColor = stroke.copy(alpha = stroke.alpha * 0.62f)
    val twigColor = stroke.copy(alpha = stroke.alpha * 0.36f)
    val outlined = stroke.copy(alpha = stroke.alpha * 0.92f)
    val detail = radius >= 8.5.dp.toPx()

    rotate(rotationDeg, pivot = center) {
        // 淡影
        drawPath(cast, shade.copy(alpha = shade.alpha * 0.20f))
        // 叶底色
        drawPath(body, fill)
        // 左半暗部与右上高光
        drawPath(shadePath, shade.copy(alpha = shade.alpha * 0.52f))
        drawPath(sheenPath, highlight.copy(alpha = highlight.alpha * 0.62f))
        // 叶柄（短梗）：先铺一道柔边，再画实线，视觉上像从藤上长出来
        drawPath(
            path = petiole,
            color = stroke.copy(alpha = stroke.alpha * 0.18f),
            style = Stroke(width = strokeWidth * 1.9f, cap = StrokeCap.Round),
        )
        drawPath(
            path = petiole,
            color = stroke.copy(alpha = stroke.alpha * 0.88f),
            style = Stroke(width = strokeWidth * 0.86f, cap = StrokeCap.Round),
        )
        // 主叶脉：从叶脉汇点射向五个裂片尖
        drawLine(color = veinColor, start = hub, end = tipL1, strokeWidth = strokeWidth * 0.50f, cap = StrokeCap.Round)
        drawLine(color = veinColor, start = hub, end = tipL2, strokeWidth = strokeWidth * 0.50f, cap = StrokeCap.Round)
        drawLine(color = veinColor, start = hub, end = tipC, strokeWidth = strokeWidth * 0.64f, cap = StrokeCap.Round)
        drawLine(color = veinColor, start = hub, end = tipR2, strokeWidth = strokeWidth * 0.50f, cap = StrokeCap.Round)
        drawLine(color = veinColor, start = hub, end = tipR1, strokeWidth = strokeWidth * 0.50f, cap = StrokeCap.Round)
        // 大叶再加分叉细脉；小叶画了也看不清，干脆不加，避免糊成一团。
        // 只画朝叶外的那一侧（朝叶心的一侧会越过叶缘），保证不依赖 clip 也不会探出叶子。
        if (detail) {
            // 顶裂不分叉，其余四裂各一条；大叶才需要，所以列表也只在 detail 分支里建。
            val detailTips = listOf(tipL1, tipL2, tipR2, tipR1)
            detailTips.forEach { tip ->
                val dx = tip.x - hub.x
                val dy = tip.y - hub.y
                val length = kotlin.math.sqrt((dx * dx + dy * dy).toDouble()).toFloat()
                if (length > 0f) {
                    val ux = dx / length
                    val uy = dy / length
                    val nx = -uy
                    val ny = ux
                    val sideSign = if (tip.x < center.x) -1f else 1f
                    val mx = hub.x + dx * 0.55f
                    val my = hub.y + dy * 0.55f
                    val arm = r * 0.17f
                    val forward = r * 0.11f
                    drawLine(
                        color = twigColor,
                        start = Offset(mx, my),
                        end = Offset(
                            mx + sideSign * nx * arm + ux * forward,
                            my + sideSign * ny * arm + uy * forward,
                        ),
                        strokeWidth = strokeWidth * 0.30f,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
        // 顶裂中脉上的一点亮色，让叶子不只是一块平涂
        drawLine(
            color = highlight.copy(alpha = highlight.alpha * 0.42f),
            start = Offset(cx, cy - r * 0.20f),
            end = Offset(cx, cy - r * 0.66f),
            strokeWidth = strokeWidth * 0.30f,
            cap = StrokeCap.Round,
        )
        // 叶脉汇点的小结
        drawCircle(
            color = stroke.copy(alpha = stroke.alpha * 0.72f),
            radius = strokeWidth * 0.62f,
            center = hub,
        )
        // 柔边 + 清晰轮廓
        drawPath(
            path = body,
            color = stroke.copy(alpha = stroke.alpha * 0.18f),
            style = Stroke(width = strokeWidth * 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(
            path = body,
            color = outlined,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

/** 爬山虎的「节」：三片叶托着一条小卷须，时间轴节点用。 */
fun DrawScope.drawIvyNode(
    center: Offset,
    radius: Float,
    fill: Color,
    stroke: Color,
    strokeWidth: Float,
) {
    drawIvyNode(
        center = center,
        radius = radius,
        fill = fill,
        stroke = stroke,
        strokeWidth = strokeWidth,
        shade = stroke.copy(alpha = stroke.alpha * 0.36f),
        highlight = fill.copy(alpha = fill.alpha * 0.92f),
    )
}

/**
 * 带独立暗部/高光色的时间轴节点。
 *
 * 主叶仍正立、压在文字正后方；左右两片小叶向外探出，右上再带一条小卷须，
 * 让「今天 / 09时」这类标签看起来是长在藤上的，而不是浮在一条线上。
 * P13：节点自己也带一小段藤——竖段压在时间轴主藤上，两条短枝分别接到左右小叶的
 * 叶柄末端，主叶的叶柄末端落在竖段下端；三片叶都不再悬空。叶数/位置/不透明度不变。
 * 三片叶都是低不透明度，文字仍读得清。
 */
fun DrawScope.drawIvyNode(
    center: Offset,
    radius: Float,
    fill: Color,
    stroke: Color,
    strokeWidth: Float,
    shade: Color,
    highlight: Color,
) {
    if (radius <= 0f) return

    val leftCenter = Offset(center.x - radius * 0.58f, center.y + radius * 0.10f)
    val leftRadius = radius * 0.50f
    val rightCenter = Offset(center.x + radius * 0.60f, center.y + radius * 0.08f)
    val rightRadius = radius * 0.46f
    val leftTip = ivyTipAt(leftCenter, leftRadius, -56f)
    val rightTip = ivyTipAt(rightCenter, rightRadius, 60f)
    val centerTip = ivyTipAt(center, radius, 0f)

    // 短藤：竖段在标签中线，向下收束；左右各一条短枝到叶柄末端。
    val stem = Path().apply {
        moveTo(center.x, center.y + radius * 0.18f)
        lineTo(center.x, center.y + radius * 0.90f)
        quadraticTo(center.x, center.y + radius * 1.02f, centerTip.x, centerTip.y)
        moveTo(center.x, leftTip.y)
        quadraticTo(center.x - radius * 0.12f, center.y + radius * 0.32f, leftTip.x, leftTip.y)
        moveTo(center.x, rightTip.y)
        quadraticTo(center.x + radius * 0.12f, center.y + radius * 0.28f, rightTip.x, rightTip.y)
    }
    drawIvyStem(stem, stroke.copy(alpha = stroke.alpha * 0.85f), strokeWidth * 0.58f)
    listOf(leftTip, rightTip, centerTip).forEach { point ->
        drawCircle(
            color = stroke.copy(alpha = stroke.alpha * 0.60f),
            radius = strokeWidth * 0.55f,
            center = point,
        )
    }

    drawBostonIvyLeaf(
        center = leftCenter,
        radius = leftRadius,
        rotationDeg = -56f,
        fill = fill.copy(alpha = fill.alpha * 0.72f),
        stroke = stroke.copy(alpha = stroke.alpha * 0.86f),
        strokeWidth = strokeWidth * 0.82f,
        shade = shade,
        highlight = highlight,
    )
    drawBostonIvyLeaf(
        center = rightCenter,
        radius = rightRadius,
        rotationDeg = 60f,
        fill = fill.copy(alpha = fill.alpha * 0.66f),
        stroke = stroke.copy(alpha = stroke.alpha * 0.82f),
        strokeWidth = strokeWidth * 0.78f,
        shade = shade,
        highlight = highlight,
    )
    drawBostonIvyLeaf(
        center = center,
        radius = radius,
        rotationDeg = 0f,
        fill = fill,
        stroke = stroke,
        strokeWidth = strokeWidth,
        shade = shade,
        highlight = highlight,
    )
    drawIvyTendril(
        start = Offset(center.x, center.y + radius * 0.22f),
        reach = radius * 0.66f,
        lift = radius * 0.46f,
        dirX = 1f,
        dirY = -1f,
        color = stroke.copy(alpha = stroke.alpha * 0.56f),
        strokeWidth = strokeWidth * 0.62f,
    )
}

/**
 * 组内藤蔓的「覆盖档」画法（图 4）：档位由 `GroupVineInfo.vineLevel` 给，1 轻 / 2 中 / 3 重。
 *
 * 档 1（Subtle Corner Border）：左上角一段蜿蜒藤 + 顶边几片叶，右上角一小段垂藤；
 * 档 2：顶边左右两段藤、左上/右上角成簇，左右边各垂下一小段；
 * 档 3（Heavy Wrapping Border / Header Frame）：整条顶边成藤框，左右边各垂到快到底，
 * 叶沿顶边与两侧成簇分布，并有卷须和小光点。
 *
 * P13：每档都先有沿顶/左右边爬的连续主藤，再分短枝，叶柄末端落在枝端；叶数仍为
 * 9/17/27，叶形与多层画法未改。为了叶柄能朝主藤长，叶的旋转角整体翻向卡内
 * （顶边叶再外扩 8°）。
 *
 * 画在卡片上层但透明底、不接收指针；颜色由调用方给主题色，不写死。
 * [anchor] 为真（组锚点）时在右上角加一枚小果点，作为「这一篇先被选定」的安静提示。
 * 4 参数版本保留原签名，用小果点直接用 [color] 派生；需要暖色果点/光点时用 7 参数版本，
 * 由调用方（`ItemRow`）从 `MaterialTheme.colorScheme` 传入 accent / shade / highlight。
 */
fun DrawScope.drawGroupIvyCoverage(
    level: Int,
    color: Color,
    strokeWidth: Float,
    anchor: Boolean = false,
) {
    drawGroupIvyCoverage(
        level = level,
        color = color,
        strokeWidth = strokeWidth,
        anchor = anchor,
        accent = color,
        shade = color.copy(alpha = color.alpha * 0.38f),
        highlight = color.copy(alpha = color.alpha * 0.92f),
    )
}

/**
 * 带独立果点/暗部/高光色的覆盖档版本。颜色全部来自调用方；
 * [accent] 用于锚点小果与克制的暖色小光点，阴影由 [shade]（通常是主题 scrim）按比例加深。
 */
fun DrawScope.drawGroupIvyCoverage(
    level: Int,
    color: Color,
    strokeWidth: Float,
    anchor: Boolean,
    accent: Color,
    shade: Color,
    highlight: Color,
    berrySeed: Int = 0,
    canvasHeight: Float = size.height,
) {
    if (level <= 0) return
    val w = size.width
    // P17 修复：卡片底部的留白（bottomGutter）不算进卡片本体，覆盖藤仍按卡片高度画。
    val h = canvasHeight
    if (w <= 0f || h <= 0f) return
    val safeLevel = level.coerceIn(1, 3)
    val u = 1.dp.toPx()
    val line = strokeWidth
    val fillAlpha = when (safeLevel) {
        1 -> 0.28f
        2 -> 0.30f
        else -> 0.33f
    }
    val leafFill = color.copy(alpha = color.alpha * fillAlpha)
    val leafStroke = color.copy(alpha = color.alpha * 0.84f)
    val plan = buildIvyCoverage(safeLevel, w, h, u)
    val leaves = plan.leaves
    val glints = plan.glints

    // P13：先把连续主藤画完整，再从主藤分短小枝；小枝末端就是叶柄末端。
    // 每片叶的叶心都由主藤锚点反推（ivyLeafFromAnchor），因此叶基→叶柄→小枝→主藤
    // 是一条不断开的线；覆盖档 1/2/3 的叶数仍为 9/17/27。
    val stemPath = Path()
    plan.stems.forEach { stemPath.appendIvySmooth(it) }
    drawIvyStem(stemPath, color, line)

    plan.tendrils.forEach { tendril ->
        drawIvyTendril(
            start = tendril.start,
            reach = tendril.reach,
            lift = tendril.lift,
            dirX = tendril.dirX,
            dirY = tendril.dirY,
            color = color.copy(alpha = color.alpha * tendril.alpha),
            strokeWidth = line * tendril.width,
        )
    }

    val twigPath = Path()
    var hasTwigs = false
    leaves.forEach { leaf ->
        val attach = leaf.attach
        if (attach != null) {
            val tip = ivyPetioleTip(leaf)
            twigPath.moveTo(attach.x, attach.y)
            twigPath.lineTo(tip.x, tip.y)
            hasTwigs = true
        }
    }
    if (hasTwigs) {
        // 小枝比主藤略细；叶自身的叶柄在 drawBostonIvyLeaf 里继续接到小枝末端。
        drawIvyStem(twigPath, color, line * 0.62f)
    }
    // 叶子画在藤茎之上；半透明底色让底下的文字仍然可读。
    leaves.forEach { leaf ->
        val opacity = leaf.opacity
        drawBostonIvyLeaf(
            center = leaf.at,
            radius = leaf.radius,
            rotationDeg = leaf.rotation,
            fill = leafFill.copy(alpha = leafFill.alpha * opacity),
            stroke = leafStroke.copy(alpha = leafStroke.alpha * opacity),
            strokeWidth = line * (if (leaf.radius < 6.2f * u) 0.70f else 0.82f),
            shade = shade.copy(alpha = shade.alpha * opacity),
            highlight = highlight.copy(alpha = highlight.alpha * opacity),
        )
    }
    // 克制的暖色小光点：对比不多，只在叶簇与藤茎的交接处点几下。
    glints.forEach { point ->
        drawCircle(
            color = accent.copy(alpha = accent.alpha * 0.12f),
            radius = 2.4f * u,
            center = point,
        )
        drawCircle(
            color = accent.copy(alpha = accent.alpha * 0.55f),
            radius = 1f * u,
            center = point,
        )
    }
    // 锚点果：右上角的一枚小果 + 高光，保留原来的位置语义。
    if (anchor) {
        val fruit = Offset(w - 11.5f * u, 11.5f * u)
        drawCircle(
            color = accent.copy(alpha = accent.alpha * 0.20f),
            radius = 4.2f * u,
            center = fruit,
        )
        drawCircle(
            color = accent.copy(alpha = accent.alpha * 0.92f),
            radius = 2.2f * u,
            center = fruit,
        )
        drawCircle(
            color = highlight.copy(alpha = highlight.alpha * 0.62f),
            radius = 0.8f * u,
            center = Offset(fruit.x - 0.7f * u, fruit.y - 0.8f * u),
        )
    }
    // F2：每张同组卡的果子 0–2 枚（按 seed 独立判定）；旧版只有锚点那一枚，太少。
    val berryCount = ivyBerryCount(berrySeed)
    if (berryCount > 0 && leaves.isNotEmpty()) {
        val size = leaves.size
        val i0 = ((berrySeed % size) + size) % size
        drawIvyBerry(leaves[i0].at, u, accent, highlight)
        if (berryCount > 1) {
            val span = size - 1
            val step = 1 + (((berrySeed / 7) % span) + span) % span
            drawIvyBerry(leaves[(i0 + step) % size].at, u, accent, highlight)
        }
    }
}

/** 一枚小果：暗底 + 果身 + 高光（和锚点果同一套三层的读法）。 */
private fun DrawScope.drawIvyBerry(center: Offset, u: Float, accent: Color, highlight: Color) {
    drawCircle(accent.copy(alpha = accent.alpha * 0.18f), radius = 4.2f * u, center = center)
    drawCircle(accent.copy(alpha = accent.alpha * 0.92f), radius = 2.1f * u, center = center)
    drawCircle(
        highlight.copy(alpha = highlight.alpha * 0.62f),
        radius = 0.8f * u,
        center = Offset(center.x - 0.7f * u, center.y - 0.8f * u),
    )
}

/**
 * 相邻同组卡片的「中间露出一点藤蔓」。
 *
 * [downward] 为真 = 从卡片底边向下伸（连向下一张）；为假 = 从卡片顶边向上伸（接上一张）。
 * 1.1.1 起不只是单线 + 一片叶：弯曲的双线藤茎、2~3 片五裂叶和一条卷须全部收在卡片
 * 顶/底边 22dp 的带状区域里，叶柄短梗还能接回茎上。两张卡片的段隔着 8dp 间距相望，
 * 视觉上像同一根藤从卡片背后爬过去。尺寸是整卡，所以这里的 22dp 一定落在 View 内。
 * P13：主藤/副藤在卡片边缘那一端改为竖直切线，上下相邻卡片的藤尖方向对接；
 * 三片叶的叶柄末端分别落在主藤 44%（左大叶）/ 34%（右叶）/ 62%（小叶）处，
 * 卷须从主藤 18% 处长出。
 * 3/5 参数版本都以 [color] 为基准；5 参数版本允许调用方另外传暗部色与高光色。
 */
/**
 * P17 / F2：贴边藤带能往卡片里压多深。
 *
 * 卡片形状是 `MaterialTheme.shapes.medium` = 16dp 圆角；旧值 `22f * u` 深过圆角，
 * 会压进卡片内容区并盖到「关联 n 篇」。改按圆角内收 2dp → 14dp（并保留 22 的上限）。
 */
internal fun ivyPeekDepth(unit: Float, cornerRadiusDp: Float = 16f): Float =
    minOf(22f, cornerRadiusDp - 2f).coerceAtLeast(0f) * unit

/** 封面覆盖的果子数（0–2）：按 seed 独立判定（`50% 有果，其中 15% 两枚`）。 */
internal fun ivyBerryCount(seed: Int): Int {
    val h = (seed * 1103515245 + 12345) and 0x7fffffff
    val r = (h % 1000) / 1000f
    return when {
        r < 0.15f -> 2
        r < 0.50f -> 1
        else -> 0
    }
}

fun DrawScope.drawIvyPeek(downward: Boolean, color: Color, strokeWidth: Float) {
    drawIvyPeek(
        downward = downward,
        color = color,
        strokeWidth = strokeWidth,
        shade = color.copy(alpha = color.alpha * 0.36f),
        highlight = color.copy(alpha = color.alpha * 0.90f),
    )
}

fun DrawScope.drawIvyPeek(
    downward: Boolean,
    color: Color,
    strokeWidth: Float,
    shade: Color,
    highlight: Color,
    cardHeight: Float = size.height,
    /** P17 修复：向下伸时，卡片底边以下还要继续画过多少像素的留白（接到下一张卡）。 */
    bridge: Float = 0f,
) {
    val w = size.width
    if (w <= 0f || cardHeight <= 0f) return
    val cx = w * 0.5f
    val u = 1.dp.toPx()
    val depth = ivyPeekDepth(u)   // F2：14dp（=16dp 圆角 − 2dp），不再 22dp 压进卡片
    // P17 修复：向下伸的藤要贴在卡片底边（而不是 Box 底边），底边以下留给留白桥接。
    val edgeY = if (downward) cardHeight else 0f
    val innerY = if (downward) cardHeight - depth else depth
    val dir = if (downward) 1f else -1f
    val leafFill = color.copy(alpha = color.alpha * 0.28f)
    val leafStroke = color.copy(alpha = color.alpha * 0.86f)

    // P13：主藤在卡片边缘那一端做成竖直切线（第二个控制点的 x 回到中轴），
    // 这样上下两张卡片隔着间距相望时，藤尖方向能对接，看起来是同一根藤穿过去。
    val swing = minOf(4.5f * u, w * 0.12f)
    val twinOffset = minOf(1.4f * u, w * 0.04f)
    // P17 修复：向下伸的藤带越过卡片底边，继续穿过留白（bridge），到下一张卡顶边。
    val bridgeEnd = if (downward) bridge.coerceAtLeast(0f) else 0f
    val mainStart = Offset(cx, innerY)
    val mainC1 = Offset(cx + swing, innerY + dir * depth * 0.30f)
    val mainC2 = Offset(cx, edgeY - dir * depth * 0.15f)
    val mainEnd = Offset(cx, edgeY + bridgeEnd)
    val mainStem = Path().apply {
        moveTo(mainStart.x, mainStart.y)
        cubicTo(mainC1.x, mainC1.y, mainC2.x, mainC2.y, mainEnd.x, mainEnd.y)
    }
    drawIvyStem(mainStem, color, strokeWidth)

    // 第二股细藤：与主茎在中间交叉，端点仍在中轴旁的固定偏移上，跨间距也能对上。
    val twinStart = Offset(cx + twinOffset, innerY)
    val twinC1 = Offset(cx + twinOffset - swing * 0.95f, innerY + dir * depth * 0.30f)
    val twinC2 = Offset(cx + twinOffset, edgeY - dir * depth * 0.15f)
    val twinEnd = Offset(cx + twinOffset, edgeY + bridgeEnd)
    val twinStem = Path().apply {
        moveTo(twinStart.x, twinStart.y)
        cubicTo(twinC1.x, twinC1.y, twinC2.x, twinC2.y, twinEnd.x, twinEnd.y)
    }
    drawPath(
        path = twinStem,
        color = color.copy(alpha = color.alpha * 0.46f),
        style = Stroke(width = strokeWidth * 0.58f, cap = StrokeCap.Round),
    )

    // 三片叶：叶柄末端直接落在主藤上（大叶 44% / 右叶 34% / 小叶 62%），
    // 不再把叶心随机摆到边缘。这个比例与旧 P12 叶心距边缘的深度基本对齐
    // （C 最靠边、A 居中、B 最靠内），不会比旧版更深地压进卡片标题。
    // 沿用原来的倾斜角与大小；叶尖仍朝卡片边缘外侧（向下接朝底边、向上接朝顶边），
    // 叶柄则朝主藤收拢，不再悬空。
    val anchorA = ivyCubicPoint(mainStart, mainC1, mainC2, mainEnd, 0.44f)
    val anchorB = ivyCubicPoint(mainStart, mainC1, mainC2, mainEnd, 0.34f)
    val anchorC = ivyCubicPoint(mainStart, mainC1, mainC2, mainEnd, 0.62f)
    val leafA = ivyLeafFromAnchor(anchorA, 5f * u, if (downward) 244f else -64f, 1f, 0f)
    val leafB = ivyLeafFromAnchor(anchorB, 4.2f * u, if (downward) 108f else 72f, 1f, 0f)
    val leafC = ivyLeafFromAnchor(anchorC, 3f * u, if (downward) 215f else -35f, 1f, 0f)

    // 卷须也从主藤上长出来（取主藤 18% 处），不再悬在带中央。
    drawIvyTendril(
        start = ivyCubicPoint(mainStart, mainC1, mainC2, mainEnd, 0.18f),
        reach = 6.4f * u,
        lift = 4f * u,
        dirX = 1f,
        dirY = -dir,
        color = color.copy(alpha = color.alpha * 0.56f),
        strokeWidth = strokeWidth * 0.64f,
    )

    // 叶柄与主藤的交接点加一颗小藤节。
    listOf(anchorA, anchorB, anchorC).forEach { point ->
        drawCircle(
            color = color.copy(alpha = color.alpha * 0.62f),
            radius = strokeWidth * 0.55f,
            center = point,
        )
    }

    drawBostonIvyLeaf(
        center = leafC.at,
        radius = leafC.radius,
        rotationDeg = leafC.rotation,
        fill = leafFill.copy(alpha = leafFill.alpha * 0.92f),
        stroke = leafStroke.copy(alpha = leafStroke.alpha * 0.92f),
        strokeWidth = strokeWidth * 0.62f,
        shade = shade,
        highlight = highlight,
    )
    drawBostonIvyLeaf(
        center = leafA.at,
        radius = leafA.radius,
        rotationDeg = leafA.rotation,
        fill = leafFill,
        stroke = leafStroke,
        strokeWidth = strokeWidth * 0.72f,
        shade = shade,
        highlight = highlight,
    )
    drawBostonIvyLeaf(
        center = leafB.at,
        radius = leafB.radius,
        rotationDeg = leafB.rotation,
        fill = leafFill,
        stroke = leafStroke,
        strokeWidth = strokeWidth * 0.70f,
        shade = shade,
        highlight = highlight,
    )
    // F2：贴边小叶片——盖住主藤在卡片边缘的断口，让「接头」看起来是长在边上的
    drawBostonIvyLeaf(
        center = Offset(cx, edgeY - dir * 2.8f * u),
        radius = 2.9f * u,
        rotationDeg = if (downward) 90f else -90f,
        fill = leafFill.copy(alpha = leafFill.alpha * 0.95f),
        stroke = leafStroke,
        strokeWidth = strokeWidth * 0.58f,
        shade = shade,
        highlight = highlight,
    )
}

// =====================================================================
// 1.1.1：公共小部件
// =====================================================================

/** 一片叶的规格；覆盖档与相邻连接共用，只为把「摆叶列表」与「按列表绘制」分开，不对外暴露。 */
private data class IvyLeafSpec(
    val at: Offset,
    val radius: Float,
    val rotation: Float,
    val opacity: Float = 1f,
    /**
     * P13：叶柄末端要接的主藤/短枝锚点。null 表示叶柄末端本身就直接落在藤上；
     * 非 null 时由绘制方从 [attach] 画一小段枝到叶柄末端（ivyPetioleTip）。
     */
    val attach: Offset? = null,
)

/**
 * 一根藤茎的三层画法：低透明度宽阴影 + 主色藤身 + 细高光。
 * 调用方传完整颜色即可；三层宽度与透明度都相对 [strokeWidth] 缩放。
 */
private fun DrawScope.drawIvyStem(path: Path, color: Color, strokeWidth: Float) {
    if (strokeWidth <= 0f) return
    drawPath(
        path = path,
        color = color.copy(alpha = color.alpha * 0.16f),
        style = Stroke(width = strokeWidth * 2.3f, cap = StrokeCap.Round),
    )
    drawPath(
        path = path,
        color = color.copy(alpha = color.alpha * 0.82f),
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
    )
    drawPath(
        path = path,
        color = color.copy(alpha = color.alpha * 0.28f),
        style = Stroke(width = strokeWidth * 0.42f, cap = StrokeCap.Round),
    )
}

/**
 * 画一条卷须：先朝 [dirX] 方向伸出去，再绕一个卷、回勾一点。
 *
 * [reach] 是伸出的水平距离，[lift] 是卷曲的上下幅度；[dirX] / [dirY] 为 ±1，
 * 用来镜像方向（例如从卡片顶边向上接时 dirY = +1，从底边向下垂时 dirY = -1）。
 * 颜色与线宽由调用方给；在卡片覆盖层里通常传主题色和主题色低透明度。
 */
fun DrawScope.drawIvyTendril(
    start: Offset,
    reach: Float,
    lift: Float,
    dirX: Float,
    dirY: Float,
    color: Color,
    strokeWidth: Float,
) {
    if (reach <= 0f || lift <= 0f || strokeWidth <= 0f) return
    val path = ivyTendrilPath(start, reach, lift, dirX, dirY)
    drawPath(
        path = path,
        color = color.copy(alpha = color.alpha * 0.26f),
        style = Stroke(width = strokeWidth * 1.8f, cap = StrokeCap.Round),
    )
    drawPath(
        path = path,
        color = color,
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
    )
}

/** 卷须路径：在局部坐标里向右上伸，再用五次二次曲线绕成卷。 */
private fun ivyTendrilPath(
    start: Offset,
    reach: Float,
    lift: Float,
    dirX: Float,
    dirY: Float,
): Path {
    fun point(along: Float, rise: Float) = Offset(
        start.x + dirX * reach * along,
        start.y + dirY * lift * rise,
    )
    val a = point(0.55f, -0.18f)
    val b = point(1.00f, -0.28f)
    val c = point(1.20f, 0.10f)
    val d = point(0.92f, 0.24f)
    val e = point(0.68f, 0.28f)
    val f = point(0.62f, -0.02f)
    val g = point(0.58f, -0.30f)
    val h = point(0.84f, -0.40f)
    val i = point(0.98f, -0.42f)
    val j = point(1.02f, -0.22f)
    return Path().apply {
        moveTo(start.x, start.y)
        quadraticTo(a.x, a.y, b.x, b.y)
        quadraticTo(c.x, c.y, d.x, d.y)
        quadraticTo(e.x, e.y, f.x, f.y)
        quadraticTo(g.x, g.y, h.x, h.y)
        quadraticTo(i.x, i.y, j.x, j.y)
    }
}

/**
 * 时间轴中轴藤：波状主茎 + 交缠的细副茎 + 沿茎交替的五裂叶 + 卷须 + 明显的节。
 *
 * 结构上仍由 `VineBucketRow` 在每一段自己的 `drawBehind` 里调用，[top] 从 `-2f` 开始、
 * [bottom] 到 `size.height + 2f`；主茎与副茎的端点都回到 x 轴上，相邻段首尾相接。
 * 叶长在藤茎两侧、但尽量收在卡片之间的中缝内（画在卡片下层，卡片内容不会被盖）。
 * P13：叶柄末端、额外卷须和光点都改从主藤真实波形上取点（vineSpinePointAt），
 * 主藤一摆也不会和叶脱开。
 *
 * 颜色全部由调用方从主题传入：[stemColor] 走 `onSurfaceVariant`，[leafFill] / [leafStroke]
 * 走 primary，[shade] 走 scrim，[highlight] / [accent] 走 secondary。
 */
fun DrawScope.drawIvyTimelineVine(
    top: Offset,
    bottom: Offset,
    stemColor: Color,
    leafFill: Color,
    leafStroke: Color,
    shade: Color,
    highlight: Color,
    accent: Color,
    width: Float,
    waves: Int,
    amplitude: Float,
) {
    val usable = bottom.y - top.y
    if (usable <= 1f || width <= 0f) return
    val safeWaves = waves.coerceAtLeast(1)
    val cx = top.x

    // 主茎（宽阴影 + 主色 + 高光 + 每节卷须）
    drawVineSpine(
        top = top,
        bottom = bottom,
        color = stemColor,
        width = width,
        waves = safeWaves,
        amplitude = amplitude,
    )
    // 第二股细茎：端点仍回到中轴，但中段与主茎反向摆动，像两股藤缠在一起。
    val twinStem = vineSpinePath(top, bottom, safeWaves, -amplitude * 0.62f)
    drawPath(
        path = twinStem,
        color = stemColor.copy(alpha = stemColor.alpha * 0.40f),
        style = Stroke(width = width * 0.55f, cap = StrokeCap.Round),
    )

    // 藤节：波浪拐点处加圆结，让「节」比原来的细弯线更明显。
    val stepY = usable / safeWaves
    if (stepY > 0f) {
        for (i in 1 until safeWaves) {
            val y = top.y + stepY * i
            drawCircle(
                color = stemColor.copy(alpha = stemColor.alpha * 0.62f),
                radius = width * 0.82f,
                center = Offset(cx, y),
            )
            drawCircle(
                color = highlight.copy(alpha = highlight.alpha * 0.30f),
                radius = width * 0.30f,
                center = Offset(cx - width * 0.26f, y - width * 0.26f),
            )
        }
    }

    // 额外卷须：放在波浪节之间，别和 drawVineSpine 自带的那几根挤在一起。
    val tendrilCount = if (usable > 180.dp.toPx()) 2 else 1
    for (i in 0 until tendrilCount) {
        val t = if (tendrilCount == 1) 0.48f else if (i == 0) 0.37f else 0.64f
        val side = if (i % 2 == 0) 1f else -1f
        drawIvyTendril(
            start = vineSpinePointAt(top, bottom, safeWaves, amplitude, top.y + usable * t),
            reach = 6.6.dp.toPx(),
            lift = 4.2.dp.toPx(),
            dirX = side,
            dirY = -1f,
            color = stemColor.copy(alpha = stemColor.alpha * 0.58f),
            strokeWidth = width * 0.60f,
        )
    }

    // 叶：从 42dp 起摆，避开节点标签；最后一片留出 14% 余量，段尾不堆叶。
    val leafCount = (usable / 46.dp.toPx()).toInt().coerceIn(2, 8)
    val firstY = top.y + maxOf(usable * 0.22f, 42.dp.toPx())
    val lastY = top.y + usable * 0.86f
    val rBig = 6.6.dp.toPx()
    val rMid = 6.0.dp.toPx()
    val rSmall = 5.2.dp.toPx()
    for (i in 0 until leafCount) {
        val t = if (leafCount == 1) 0.5f else i / (leafCount - 1).toFloat()
        val leafCenterY = firstY + (lastY - firstY) * t
        val side = if (i % 2 == 0) -1f else 1f
        // 叶的倾斜角与对应余弦（手写常量，避免在绘制热路径里做三角函数）。
        val tiltIndex = i % 4
        val tilt = when (tiltIndex) {
            0 -> 30f
            1 -> 44f
            2 -> 24f
            else -> 50f
        }
        val cosTilt = when (tiltIndex) {
            0 -> 0.866f
            1 -> 0.719f
            2 -> 0.914f
            else -> 0.643f
        }
        val radius = when (i % 3) {
            0 -> rBig
            1 -> rMid
            else -> rSmall
        }
        // P13：先把锚点落到真实的主藤波形上（不是中轴直线），再由锚点反推叶心，
        // 叶柄末端与主藤重合；节点圆结也画在主藤上。此前锚点在中轴上，藤一摆就脱开。
        val rotation = side * tilt
        val anchorY = leafCenterY + radius * 1.04f * cosTilt
        val anchor = vineSpinePointAt(top, bottom, safeWaves, amplitude, anchorY)
        val tip = ivyPetioleTipOffset(radius, rotation)
        val leafCenter = Offset(anchor.x - tip.x, anchor.y - tip.y)
        drawCircle(
            color = stemColor.copy(alpha = stemColor.alpha * 0.60f),
            radius = width * 0.58f,
            center = anchor,
        )
        drawBostonIvyLeaf(
            center = leafCenter,
            radius = radius,
            rotationDeg = rotation,
            fill = leafFill,
            stroke = leafStroke,
            strokeWidth = width * 0.56f,
            shade = shade,
            highlight = highlight,
        )
    }

    // 克制的暖色小光点：只在叶与茎的空隙里点三下，不写死深色判断。
    if (accent.alpha > 0f) {
        val glintRadius = 1.0.dp.toPx()
        val haloRadius = 2.4.dp.toPx()
        val fractions = listOf(0.30f, 0.54f, 0.74f)
        fractions.forEachIndexed { index, fraction ->
            val xOffset = if (index % 2 == 0) -2.8.dp.toPx() else 2.8.dp.toPx()
            val stemPoint = vineSpinePointAt(top, bottom, safeWaves, amplitude, top.y + usable * fraction)
            val point = Offset(stemPoint.x + xOffset, stemPoint.y)
            drawCircle(
                color = accent.copy(alpha = accent.alpha * 0.12f),
                radius = haloRadius,
                center = point,
            )
            drawCircle(
                color = accent.copy(alpha = accent.alpha * 0.55f),
                radius = glintRadius,
                center = point,
            )
        }
    }
}


// =====================================================================
// P13：藤叶连接用的几何小工具（私有）
// 公开函数签名全部保持原样；下面只被覆盖档 / 相邻连接 / 时间轴藤复用。
// =====================================================================

/** 叶柄末端相对叶心的偏移（与 drawBostonIvyLeaf 里叶柄曲线的终点严格同源）。 */
private fun ivyPetioleTipOffset(radius: Float, rotationDeg: Float): Offset {
    val s = Ease.shin(rotationDeg / 360f)
    val c = Ease.shin(rotationDeg / 360f + 0.25f)
    return Offset(
        radius * (0.03f * c - 1.04f * s),
        radius * (0.03f * s + 1.04f * c),
    )
}

/** 以 [center] 为叶心，算叶柄末端落在哪。 */
private fun ivyTipAt(center: Offset, radius: Float, rotationDeg: Float): Offset {
    val tip = ivyPetioleTipOffset(radius, rotationDeg)
    return Offset(center.x + tip.x, center.y + tip.y)
}

/**
 * 先有主藤锚点，再反推叶心：叶柄末端 = [anchor]（[twigLength] 为 0），
 * 或叶柄末端 = anchor 沿叶柄方向反退 [twigLength]（短枝末端，随后由短枝补上）。
 * 这样叶基→叶柄→短枝→主藤始终是一条连续的线，不再把叶心随机丢到边缘。
 */
private fun ivyLeafFromAnchor(
    anchor: Offset,
    radius: Float,
    rotationDeg: Float,
    opacity: Float = 1f,
    twigLength: Float = 0f,
): IvyLeafSpec {
    // 一次求 sin/cos，既算叶柄末端偏移也算叶柄方向；覆盖档 27 片叶时省一半三角近似调用。
    val s = Ease.shin(rotationDeg / 360f)
    val c = Ease.shin(rotationDeg / 360f + 0.25f)
    val tipX = radius * (0.03f * c - 1.04f * s)
    val tipY = radius * (0.03f * s + 1.04f * c)
    val dirX = -s
    val dirY = c
    val center = Offset(
        anchor.x - tipX - dirX * twigLength,
        anchor.y - tipY - dirY * twigLength,
    )
    return IvyLeafSpec(
        at = center,
        radius = radius,
        rotation = rotationDeg,
        opacity = opacity,
        attach = if (twigLength > 0f) anchor else null,
    )
}

/**
 * P13：顶边叶由 P12 的外向角翻成朝卡内，再额外外扩 8°。
 * 外扩是为了把叶子的竖向高度收一点，避免叶尖压到卡片标题的第一行。
 */
private fun ivyInwardTopRotation(p12Rotation: Float): Float {
    val flipped = p12Rotation + 180f
    return if (flipped < 180f) flipped - 8f else flipped + 8f
}

/** 一片叶的叶柄末端（叶柄曲线终点）。 */
private fun ivyPetioleTip(leaf: IvyLeafSpec): Offset = ivyTipAt(leaf.at, leaf.radius, leaf.rotation)

/** 一片叶要接回的主藤/短枝点；没有短枝时就是叶柄末端本身。 */
private fun ivyLeafStemPoint(leaf: IvyLeafSpec): Offset = leaf.attach ?: ivyPetioleTip(leaf)

/** 沿点列画一条经过所有点的平滑三次曲线（Catmull-Rom 转 cubic）。 */
private fun Path.appendIvySmooth(points: List<Offset>) {
    if (points.isEmpty()) return
    moveTo(points[0].x, points[0].y)
    if (points.size < 2) return
    for (i in 0 until (points.size - 1)) {
        val p0 = if (i == 0) points[0] else points[i - 1]
        val p1 = points[i]
        val p2 = points[i + 1]
        val p3 = if (i + 2 < points.size) points[i + 2] else points[points.size - 1]
        cubicTo(
            p1.x + (p2.x - p0.x) / 6f,
            p1.y + (p2.y - p0.y) / 6f,
            p2.x - (p3.x - p1.x) / 6f,
            p2.y - (p3.y - p1.y) / 6f,
            p2.x,
            p2.y,
        )
    }
}

/** 三次贝塞尔在 [t] 处的点。 */
private fun ivyCubicPoint(p0: Offset, p1: Offset, p2: Offset, p3: Offset, t: Float): Offset {
    val mt = 1f - t
    val b0 = mt * mt * mt
    val b1 = 3f * mt * mt * t
    val b2 = 3f * mt * t * t
    val b3 = t * t * t
    return Offset(
        b0 * p0.x + b1 * p1.x + b2 * p2.x + b3 * p3.x,
        b0 * p0.y + b1 * p1.y + b2 * p2.y + b3 * p3.y,
    )
}

/**
 * 主藤（vineSpinePath 的波形）在 y 处的真实点。
 *
 * 每个波段的 y 控制点取 1/3、2/3，y(t) 与 t 几乎线性，所以 x(t) 可直接用三次式求；
 * 时间轴的叶柄/卷须/光点都从这里取点，主藤一摆也不会脱开。
 */
private fun vineSpinePointAt(
    top: Offset,
    bottom: Offset,
    waves: Int,
    amplitude: Float,
    y: Float,
): Offset {
    val safeWaves = waves.coerceAtLeast(1)
    val usable = bottom.y - top.y
    if (usable <= 0f) return Offset(top.x, y)
    val stepY = usable / safeWaves
    val raw = (y - top.y) / stepY
    val waveIndex = raw.toInt().coerceIn(0, safeWaves - 1)
    val t = (raw - waveIndex.toFloat()).coerceIn(0f, 1f)
    val dir = if (waveIndex % 2 == 0) 1f else -1f
    val x = top.x + amplitude * dir * 3f * t * (1f - t) * (1f - 2f * t)
    return Offset(x, top.y + stepY * (waveIndex.toFloat() + t))
}

/** 覆盖档的一条卷须规格（颜色/线宽由调用方按比例乘）。 */
private data class IvyTendrilSpec(
    val start: Offset,
    val reach: Float,
    val lift: Float,
    val dirX: Float,
    val dirY: Float,
    val alpha: Float,
    val width: Float,
)

/** 覆盖档的骨架：主藤点列、叶（保持旧绘制顺序）、卷须与光点。 */
private class IvyCoveragePlan {
    val leaves = ArrayList<IvyLeafSpec>()
    val stems = ArrayList<ArrayList<Offset>>()
    val tendrils = ArrayList<IvyTendrilSpec>()
    val glints = ArrayList<Offset>()
}

/**
 * P13：覆盖档的骨架（纯几何，不绘制）。
 *
 * 先定一条沿卡片顶部/左右边爬的连续主藤，再把叶柄末端挂在主藤上，反推叶心；
 * 每片叶再从锚点伸一小段枝（twigLength）到叶柄末端。覆盖档 1/2/3 的叶数保持
 * 9/17/27，叶半径与透明度沿用 P12；旋转角整体翻向卡内，顶边叶再外扩 8° 以收竖向高度。
 */
private fun buildIvyCoverage(level: Int, w: Float, h: Float, u: Float): IvyCoveragePlan {
    val plan = IvyCoveragePlan()
    val rBig = 7.5f * u
    val rMid = 6.6f * u
    val rSmall = 5.6f * u
    val rTop = 6.9f * u
    val topBase = 2.1f * u
    val topAmp = 0.7f * u
    val sideInset = 1.6f * u
    val sideAmp = 0.6f * u
    val topTwig = 0.4f * u
    val sideTwig = 0.8f * u

    fun topY(x: Float): Float = topBase + topAmp * Ease.shin((x / w) * 2f)
    fun leftX(y: Float): Float = sideInset + sideAmp * Ease.shin((y / h) * 1.5f)
    fun rightX(y: Float): Float = w - sideInset - sideAmp * Ease.shin((y / h) * 1.5f)

    val cornerY = topY(sideInset)
    val leftCorner = Offset(leftX(cornerY), topY(leftX(cornerY)))
    val rightCorner = Offset(rightX(cornerY), topY(rightX(cornerY)))

    if (level == 1) {
        val reach = w * 0.44f
        val leftDrop = minOf(h * 0.34f, 40f * u)
        val rightDrop = minOf(h * 0.28f, 32f * u)

        val topXs = listOf(rBig * 0.95f, w * 0.115f, w * 0.195f, w * 0.275f, w * 0.35f)
        val topRadii = listOf(rBig, rTop, rSmall, rMid, rSmall)
        val topRotations = listOf(-34f, 38f, -18f, 42f, -26f)
        val topOpacities = listOf(1f, 1f, 0.94f, 0.96f, 0.90f)
        val topLeaves = ArrayList<IvyLeafSpec>()
        for (i in 0 until topXs.size) {
            val leaf = ivyLeafFromAnchor(
                anchor = Offset(topXs[i], topY(topXs[i])),
                radius = topRadii[i],
                rotationDeg = ivyInwardTopRotation(topRotations[i]),
                opacity = topOpacities[i],
                twigLength = topTwig,
            )
            topLeaves += leaf
            plan.leaves += leaf
        }

        val leftYs = listOf(leftDrop * 0.48f, leftDrop * 0.82f)
        val leftRadii = listOf(rSmall, rMid)
        val leftRotations = listOf(-62f, -88f)
        val leftOpacities = listOf(0.96f, 0.92f)
        val leftLeaves = ArrayList<IvyLeafSpec>()
        for (i in 0 until leftYs.size) {
            val y = leftYs[i]
            val leaf = ivyLeafFromAnchor(
                anchor = Offset(leftX(y), y),
                radius = leftRadii[i],
                rotationDeg = leftRotations[i] + 180f,
                opacity = leftOpacities[i],
                twigLength = sideTwig,
            )
            leftLeaves += leaf
            plan.leaves += leaf
        }

        // 右上角那片挂在右上角主藤点上；右侧垂藤再从角上往下爬。
        val rightTop = ivyLeafFromAnchor(
            anchor = rightCorner,
            radius = rTop,
            rotationDeg = ivyInwardTopRotation(34f),
            opacity = 0.96f,
            twigLength = topTwig,
        )
        plan.leaves += rightTop
        val rightSideY = rightDrop * 0.78f
        val rightSide = ivyLeafFromAnchor(
            anchor = Offset(rightX(rightSideY), rightSideY),
            radius = rSmall,
            rotationDeg = 72f + 180f,
            opacity = 0.92f,
            twigLength = sideTwig,
        )
        plan.leaves += rightSide

        val leftPts = ArrayList<Offset>()
        leftPts += Offset(leftX(leftDrop), leftDrop)
        leftPts += ivyLeafStemPoint(leftLeaves[1])
        leftPts += ivyLeafStemPoint(leftLeaves[0])
        leftPts += leftCorner
        for (i in 0 until topLeaves.size) leftPts += ivyLeafStemPoint(topLeaves[i])
        val leftEnd = Offset(reach, topY(reach))
        leftPts += leftEnd
        plan.stems += leftPts

        val rightPts = ArrayList<Offset>()
        rightPts += Offset(rightCorner.x, maxOf(0f, rightCorner.y - 1.4f * u))
        rightPts += rightCorner
        rightPts += ivyLeafStemPoint(rightSide)
        val rightEnd = Offset(rightX(rightDrop), rightDrop)
        rightPts += rightEnd
        plan.stems += rightPts

        plan.glints += ivyLeafStemPoint(topLeaves[1])
        plan.glints += ivyLeafStemPoint(rightSide)
        plan.tendrils += IvyTendrilSpec(
            start = leftEnd,
            reach = 7.2f * u,
            lift = 4.2f * u,
            dirX = 1f,
            dirY = 1f,
            alpha = 0.58f,
            width = 0.72f,
        )
        plan.tendrils += IvyTendrilSpec(
            start = rightEnd,
            reach = 5.8f * u,
            lift = 3.4f * u,
            dirX = -1f,
            dirY = 1f,
            alpha = 0.56f,
            width = 0.66f,
        )
        return plan
    }

    if (level == 2) {
        val reach = w * 0.62f
        val leftDrop = minOf(h * 0.38f, 44f * u)
        val rightDrop = minOf(h * 0.32f, 38f * u)

        val topXs = listOf(
            rBig * 0.95f, w * 0.10f, w * 0.18f, w * 0.26f, w * 0.34f,
            w * 0.42f, w * 0.50f, w * 0.57f, w * 0.72f, w * 0.80f,
            w * 0.87f, w * 0.93f, w - rTop * 0.85f,
        )
        val topRadii = listOf(
            rBig, rTop, rSmall, rMid, rSmall, rMid, rSmall, rTop,
            rTop, rMid, rSmall, rMid, rTop,
        )
        val topRotations = listOf(
            -34f, 34f, -16f, 38f, -22f, 30f, -28f, 14f,
            46f, -18f, 32f, -28f, 44f,
        )
        val topLeaves = ArrayList<IvyLeafSpec>()
        for (i in 0 until topXs.size) {
            val leaf = ivyLeafFromAnchor(
                anchor = Offset(topXs[i], topY(topXs[i])),
                radius = topRadii[i],
                rotationDeg = ivyInwardTopRotation(topRotations[i]),
                opacity = 1f,
                twigLength = topTwig,
            )
            topLeaves += leaf
            plan.leaves += leaf
        }

        val leftYs = listOf(leftDrop * 0.46f, leftDrop * 0.82f)
        val leftRadii = listOf(rSmall, rMid)
        val leftRotations = listOf(-60f, -88f)
        val leftLeaves = ArrayList<IvyLeafSpec>()
        for (i in 0 until leftYs.size) {
            val y = leftYs[i]
            val leaf = ivyLeafFromAnchor(
                anchor = Offset(leftX(y), y),
                radius = leftRadii[i],
                rotationDeg = leftRotations[i] + 180f,
                opacity = 1f,
                twigLength = sideTwig,
            )
            leftLeaves += leaf
            plan.leaves += leaf
        }

        val rightYs = listOf(rightDrop * 0.48f, rightDrop * 0.82f)
        val rightRadii = listOf(rSmall, rMid)
        val rightRotations = listOf(64f, 78f)
        val rightLeaves = ArrayList<IvyLeafSpec>()
        for (i in 0 until rightYs.size) {
            val y = rightYs[i]
            val leaf = ivyLeafFromAnchor(
                anchor = Offset(rightX(y), y),
                radius = rightRadii[i],
                rotationDeg = rightRotations[i] + 180f,
                opacity = 1f,
                twigLength = sideTwig,
            )
            rightLeaves += leaf
            plan.leaves += leaf
        }

        val leftTendrilY = leftDrop * 0.64f
        val leftTendril = Offset(leftX(leftTendrilY), leftTendrilY)
        val leftPts = ArrayList<Offset>()
        leftPts += Offset(leftX(leftDrop), leftDrop)
        for (j in 0 until 2) {
            leftPts += ivyLeafStemPoint(leftLeaves[1 - j])
            if (j == 0) leftPts += leftTendril
        }
        leftPts += leftCorner
        for (i in 0 until 8) leftPts += ivyLeafStemPoint(topLeaves[i])
        val leftEnd = Offset(reach, topY(reach))
        leftPts += leftEnd
        plan.stems += leftPts

        val rightPts = ArrayList<Offset>()
        rightPts += Offset(w * 0.70f, topY(w * 0.70f))
        for (i in 8 until 13) rightPts += ivyLeafStemPoint(topLeaves[i])
        rightPts += rightCorner
        val rightTendrilY = rightDrop * 0.62f
        val rightTendril = Offset(rightX(rightTendrilY), rightTendrilY)
        for (j in 0 until 2) {
            rightPts += ivyLeafStemPoint(rightLeaves[j])
            if (j == 0) rightPts += rightTendril
        }
        val rightEnd = Offset(rightX(rightDrop), rightDrop)
        rightPts += rightEnd
        plan.stems += rightPts

        plan.glints += ivyLeafStemPoint(topLeaves[2])
        plan.glints += ivyLeafStemPoint(topLeaves[5])
        plan.glints += ivyLeafStemPoint(topLeaves[10])
        plan.glints += ivyLeafStemPoint(rightLeaves[0])
        plan.tendrils += IvyTendrilSpec(
            start = leftEnd,
            reach = 7.0f * u,
            lift = 4.2f * u,
            dirX = 1f,
            dirY = 1f,
            alpha = 0.58f,
            width = 0.72f,
        )
        plan.tendrils += IvyTendrilSpec(
            start = leftTendril,
            reach = 5.6f * u,
            lift = 3.2f * u,
            dirX = 1f,
            dirY = -1f,
            alpha = 0.50f,
            width = 0.62f,
        )
        plan.tendrils += IvyTendrilSpec(
            start = rightTendril,
            reach = 5.6f * u,
            lift = 3.2f * u,
            dirX = -1f,
            dirY = -1f,
            alpha = 0.50f,
            width = 0.62f,
        )
        return plan
    }

    // level 3：整条顶边 + 左右垂到接近底部的一根连续藤。
    val leftDrop = minOf(h * 0.82f, h - 5f * u)
    val rightDrop = minOf(h * 0.76f, h - 5f * u)

    val topXs = listOf(
        rBig * 0.95f, w * 0.085f, w * 0.145f, w * 0.205f, w * 0.275f,
        w * 0.345f, w * 0.415f, w * 0.49f, w * 0.56f, w * 0.63f,
        w * 0.70f, w * 0.775f, w * 0.84f, w * 0.905f, w - rMid * 0.85f,
    )
    val topRadii = listOf(
        rBig, rTop, rSmall, rMid, rMid, rSmall, rMid, rSmall, rMid, rSmall,
        rMid, rSmall, rTop, rSmall, rMid,
    )
    val topRotations = listOf(
        -32f, 34f, -14f, 42f, 28f, -20f, 38f, -26f, 18f, -34f,
        42f, 10f, -26f, 40f, 46f,
    )
    val topLeaves = ArrayList<IvyLeafSpec>()
    for (i in 0 until topXs.size) {
        val leaf = ivyLeafFromAnchor(
            anchor = Offset(topXs[i], topY(topXs[i])),
            radius = topRadii[i],
            rotationDeg = ivyInwardTopRotation(topRotations[i]),
            opacity = 1f,
            twigLength = topTwig,
        )
        topLeaves += leaf
        plan.leaves += leaf
    }

    val sideFractions = listOf(0.18f, 0.32f, 0.46f, 0.60f, 0.74f, 0.88f)
    val sideRadii = listOf(rSmall, rMid, rSmall, rMid, rSmall, rSmall)
    val leftRotations = listOf(-56f, -82f, -100f, -70f, -88f, -60f)
    val rightRotations = listOf(56f, 80f, 100f, 70f, 88f, 62f)
    val leftLeaves = ArrayList<IvyLeafSpec>()
    for (i in 0 until sideFractions.size) {
        val y = leftDrop * sideFractions[i]
        val leaf = ivyLeafFromAnchor(
            anchor = Offset(leftX(y), y),
            radius = sideRadii[i],
            rotationDeg = leftRotations[i] + 180f,
            opacity = 1f,
            twigLength = sideTwig,
        )
        leftLeaves += leaf
        plan.leaves += leaf
    }
    val rightLeaves = ArrayList<IvyLeafSpec>()
    for (i in 0 until sideFractions.size) {
        val y = rightDrop * sideFractions[i]
        val leaf = ivyLeafFromAnchor(
            anchor = Offset(rightX(y), y),
            radius = sideRadii[i],
            rotationDeg = rightRotations[i] + 180f,
            opacity = 1f,
            twigLength = sideTwig,
        )
        rightLeaves += leaf
        plan.leaves += leaf
    }

    val pts = ArrayList<Offset>()
    pts += Offset(leftX(leftDrop), leftDrop)
    val leftTendrilY = leftDrop * 0.50f
    val leftTendril = Offset(leftX(leftTendrilY), leftTendrilY)
    for (j in 0 until 6) {
        pts += ivyLeafStemPoint(leftLeaves[5 - j])
        if (j == 2) pts += leftTendril
    }
    pts += leftCorner
    val topTendrilX = w * 0.32f
    val topTendril = Offset(topTendrilX, topY(topTendrilX))
    for (i in 0 until topLeaves.size) {
        pts += ivyLeafStemPoint(topLeaves[i])
        if (i == 4) pts += topTendril
    }
    pts += rightCorner
    val rightTendrilY = rightDrop * 0.50f
    val rightTendril = Offset(rightX(rightTendrilY), rightTendrilY)
    for (j in 0 until 6) {
        pts += ivyLeafStemPoint(rightLeaves[j])
        if (j == 2) pts += rightTendril
    }
    val rightEnd = Offset(rightX(rightDrop), rightDrop)
    pts += rightEnd
    plan.stems += pts

    plan.glints += ivyLeafStemPoint(topLeaves[2])
    plan.glints += ivyLeafStemPoint(topLeaves[5])
    plan.glints += ivyLeafStemPoint(topLeaves[8])
    plan.glints += ivyLeafStemPoint(topLeaves[11])
    plan.glints += ivyLeafStemPoint(topLeaves[14])
    plan.glints += ivyLeafStemPoint(leftLeaves[2])
    plan.glints += ivyLeafStemPoint(rightLeaves[3])
    plan.tendrils += IvyTendrilSpec(
        start = topTendril,
        reach = 7.2f * u,
        lift = 4.0f * u,
        dirX = 1f,
        dirY = -1f,
        alpha = 0.58f,
        width = 0.72f,
    )
    plan.tendrils += IvyTendrilSpec(
        start = leftTendril,
        reach = 5.8f * u,
        lift = 3.4f * u,
        dirX = 1f,
        dirY = -1f,
        alpha = 0.52f,
        width = 0.64f,
    )
    plan.tendrils += IvyTendrilSpec(
        start = rightTendril,
        reach = 5.8f * u,
        lift = 3.4f * u,
        dirX = -1f,
        dirY = -1f,
        alpha = 0.52f,
        width = 0.64f,
    )
    return plan
}

/**
 * P15：把一张卡片的「同组藤蔓覆盖 + 上下相邻连接」整层烘成一张 [ImageBitmap] 的 drawWithCache 修饰符。
 *
 * 为什么（1.4.0 之后「仍然卡顿」的根因，代码级估算、无 profiler）：P14 的 graphicsLayer
 * 层隔离只挡「什么时候重录」——它不让 DisplayList 的每帧回放变便宜。`drawGroupIvyCoverage`
 * 档 3 每张卡 27 叶 × 15 次 draw ≈ 431 次 draw、140 个 Path；同屏 7 张 ≈ 3000 draw/帧，
 * 在 16.6ms 的帧预算里占 35%~90%，「同屏关联卡片越多 → 帧率越低」。
 * 这里把整层烘成位图：每帧只剩 1 次 drawImage（431 → 1）。烘焙是纯几何，只在
 * 尺寸 / 档位 / 连接位 / 主题色变化时重烘（由调用方 remember(...) 稳定这个 modifier）。
 *
 * 注意：**不要**在调用方每次重组时新建这个 Modifier（drawWithCache 的 Element 按 lambda
 * 引用比较，lambda 新建会每次重烘——P13 在 PaperGrain 上踩过）。ItemRow 里用
 * `remember(...)` 把 modifier 留住。画面与逐叶现画的版本一致（同一套 draw 函数、同样像素尺寸）。
 */
fun Modifier.ivyCoverageLayer(
    level: Int,
    anchor: Boolean,
    fromPrev: Boolean,
    toNext: Boolean,
    color: Color,
    accent: Color,
    shade: Color,
    highlight: Color,
    berrySeed: Int = 0,
    bottomGutter: Dp = 0.dp,
): Modifier = drawWithCache {
    val widthPx = size.width.roundToInt().coerceAtLeast(1)
    val heightPx = size.height.roundToInt().coerceAtLeast(1)
    val gutterPx = bottomGutter.toPx().coerceAtLeast(0f)
    val cardHeight = (size.height - gutterPx).coerceAtLeast(1f)
    val bitmap = ImageBitmap(widthPx, heightPx)
    CanvasDrawScope().draw(
        density = this,
        layoutDirection = layoutDirection,
        canvas = Canvas(bitmap),
        size = Size(widthPx.toFloat(), heightPx.toFloat()),
    ) {
        val line = 1.4.dp.toPx()
        if (level > 0) {
            drawGroupIvyCoverage(
                level = level,
                color = color,
                strokeWidth = line,
                anchor = anchor,
                accent = accent,
                shade = shade,
                highlight = highlight,
                berrySeed = berrySeed,
                canvasHeight = cardHeight,
            )
        }
        if (fromPrev) {
            drawIvyPeek(
                downward = false,
                color = color,
                strokeWidth = line,
                shade = shade,
                highlight = highlight,
                cardHeight = cardHeight,
            )
        }
        if (toNext) {
            // P17 修复：向下伸的藤带继续画过卡片下方留白，接到下一张卡向上伸的藤尖。
            drawIvyPeek(
                downward = true,
                color = color,
                strokeWidth = line,
                shade = shade,
                highlight = highlight,
                cardHeight = cardHeight,
                bridge = gutterPx,
            )
        }
    }
    onDrawWithContent {
        drawImage(image = bitmap, dstSize = IntSize(widthPx, heightPx))
    }
}
