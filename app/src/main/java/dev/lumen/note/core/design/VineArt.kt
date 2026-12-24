package dev.lumen.note.core.design

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp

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
    val tips = listOf(
        Offset(cx - r * 0.78f, cy + r * 0.16f),
        Offset(cx - r * 0.56f, cy - r * 0.45f),
        Offset(cx, cy - r * 0.76f),
        Offset(cx + r * 0.56f, cy - r * 0.45f),
        Offset(cx + r * 0.78f, cy + r * 0.16f),
    )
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
        tips.forEachIndexed { index, tip ->
            drawLine(
                color = veinColor,
                start = hub,
                end = tip,
                strokeWidth = strokeWidth * if (index == 2) 0.64f else 0.50f,
                cap = StrokeCap.Round,
            )
        }
        // 大叶再加分叉细脉；小叶画了也看不清，干脆不加，避免糊成一团。
        // 只画朝叶外的那一侧（朝叶心的一侧会越过叶缘），保证不依赖 clip 也不会探出叶子。
        if (detail) {
            tips.forEachIndexed { index, tip ->
                if (index != 2) {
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
    drawBostonIvyLeaf(
        center = Offset(center.x - radius * 0.58f, center.y + radius * 0.10f),
        radius = radius * 0.50f,
        rotationDeg = -56f,
        fill = fill.copy(alpha = fill.alpha * 0.72f),
        stroke = stroke.copy(alpha = stroke.alpha * 0.86f),
        strokeWidth = strokeWidth * 0.82f,
        shade = shade,
        highlight = highlight,
    )
    drawBostonIvyLeaf(
        center = Offset(center.x + radius * 0.60f, center.y + radius * 0.08f),
        radius = radius * 0.46f,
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
        start = Offset(center.x + radius * 0.58f, center.y + radius * 0.02f),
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
) {
    if (level <= 0) return
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val safeLevel = level.coerceIn(1, 3)
    val u = 1.dp.toPx()
    val line = strokeWidth
    val rBig = 7.5f * u
    val rMid = 6.6f * u
    val rSmall = 5.6f * u
    val rTop = 6.9f * u
    val fillAlpha = when (safeLevel) {
        1 -> 0.28f
        2 -> 0.30f
        else -> 0.33f
    }
    val leafFill = color.copy(alpha = color.alpha * fillAlpha)
    val leafStroke = color.copy(alpha = color.alpha * 0.84f)
    val topLeafY = { r: Float -> 1.15f * u + r * 0.80f }
    val leaves = mutableListOf<IvyLeafSpec>()
    val glints = mutableListOf<Offset>()

    when (safeLevel) {
        1 -> {
            val reach = w * 0.44f
            val leftDrop = minOf(h * 0.34f, 40f * u)
            val rightDrop = minOf(h * 0.28f, 32f * u)
            val stem = Path().apply {
                moveTo(0f, leftDrop)
                cubicTo(2f * u, leftDrop * 0.55f, 0.4f * u, 9f * u, 2.4f * u, 4.6f * u)
                quadraticTo(3.5f * u, 2.1f * u, 8.5f * u, 2.4f * u)
                cubicTo(reach * 0.28f, 2.8f * u, reach * 0.44f, 6.6f * u, reach * 0.62f, 4.2f * u)
                cubicTo(reach * 0.76f, 2.4f * u, reach * 0.88f, 5.4f * u, reach, 3.4f * u)
            }
            drawIvyStem(stem, color, line)
            drawIvyTendril(
                start = Offset(reach, 3.4f * u),
                reach = 7.2f * u,
                lift = 4.2f * u,
                dirX = 1f,
                dirY = 1f,
                color = color.copy(alpha = color.alpha * 0.58f),
                strokeWidth = line * 0.72f,
            )
            val right = Path().apply {
                moveTo(w, 3.2f * u)
                cubicTo(w - 3.6f * u, 5f * u, w - 0.8f * u, rightDrop * 0.5f, w - 2.2f * u, rightDrop)
            }
            drawIvyStem(right, color, line)
            drawIvyTendril(
                start = Offset(w - 2.2f * u, rightDrop),
                reach = 5.8f * u,
                lift = 3.4f * u,
                dirX = -1f,
                dirY = 1f,
                color = color.copy(alpha = color.alpha * 0.56f),
                strokeWidth = line * 0.66f,
            )

            leaves += IvyLeafSpec(Offset(rBig * 0.95f, topLeafY(rBig)), rBig, -34f)
            leaves += IvyLeafSpec(Offset(w * 0.115f, topLeafY(rTop)), rTop, 38f)
            leaves += IvyLeafSpec(Offset(w * 0.195f, topLeafY(rSmall)), rSmall, -18f, 0.94f)
            leaves += IvyLeafSpec(Offset(w * 0.275f, topLeafY(rMid)), rMid, 42f, 0.96f)
            leaves += IvyLeafSpec(Offset(w * 0.35f, topLeafY(rSmall)), rSmall, -26f, 0.90f)
            leaves += IvyLeafSpec(Offset(rSmall * 0.82f, leftDrop * 0.48f), rSmall, -62f, 0.96f)
            leaves += IvyLeafSpec(Offset(rMid * 0.80f, leftDrop * 0.82f), rMid, -88f, 0.92f)
            leaves += IvyLeafSpec(Offset(w - rTop * 0.85f, topLeafY(rTop) + 1.6f * u), rTop, 34f, 0.96f)
            leaves += IvyLeafSpec(Offset(w - rSmall * 0.85f, rightDrop * 0.78f), rSmall, 72f, 0.92f)

            glints += Offset(w * 0.17f, 8.5f * u)
            glints += Offset(w - 13f * u, 17f * u)
        }

        2 -> {
            val reach = w * 0.62f
            val leftDrop = minOf(h * 0.38f, 44f * u)
            val rightDrop = minOf(h * 0.32f, 38f * u)
            val leftStem = Path().apply {
                moveTo(0f, leftDrop)
                cubicTo(2f * u, leftDrop * 0.55f, 0.4f * u, 9f * u, 2.4f * u, 4.6f * u)
                quadraticTo(3.5f * u, 2.1f * u, 8.5f * u, 2.4f * u)
                cubicTo(reach * 0.28f, 2.8f * u, reach * 0.44f, 6.6f * u, reach * 0.62f, 4.2f * u)
                cubicTo(reach * 0.76f, 2.4f * u, reach * 0.88f, 5.4f * u, reach, 3.4f * u)
            }
            drawIvyStem(leftStem, color, line)
            drawIvyTendril(
                start = Offset(reach, 3.4f * u),
                reach = 7.0f * u,
                lift = 4.2f * u,
                dirX = 1f,
                dirY = 1f,
                color = color.copy(alpha = color.alpha * 0.58f),
                strokeWidth = line * 0.72f,
            )
            drawIvyTendril(
                start = Offset(2.6f * u, leftDrop * 0.64f),
                reach = 5.6f * u,
                lift = 3.2f * u,
                dirX = 1f,
                dirY = -1f,
                color = color.copy(alpha = color.alpha * 0.50f),
                strokeWidth = line * 0.62f,
            )
            val rightStem = Path().apply {
                moveTo(w * 0.72f, 3.5f * u)
                cubicTo(w * 0.82f, 2.2f * u, w * 0.92f, 6.2f * u, w - 8.5f * u, 2.5f * u)
                quadraticTo(w - 3.5f * u, 2f * u, w - 2.6f * u, 5f * u)
                cubicTo(w - 0.6f * u, 9f * u, w - 2f * u, rightDrop * 0.55f, w, rightDrop)
            }
            drawIvyStem(rightStem, color, line)
            drawIvyTendril(
                start = Offset(w - 2.8f * u, rightDrop * 0.62f),
                reach = 5.6f * u,
                lift = 3.2f * u,
                dirX = -1f,
                dirY = -1f,
                color = color.copy(alpha = color.alpha * 0.50f),
                strokeWidth = line * 0.62f,
            )

            leaves += IvyLeafSpec(Offset(rBig * 0.95f, topLeafY(rBig)), rBig, -34f)
            leaves += IvyLeafSpec(Offset(w * 0.10f, topLeafY(rTop)), rTop, 34f)
            leaves += IvyLeafSpec(Offset(w * 0.18f, topLeafY(rSmall)), rSmall, -16f)
            leaves += IvyLeafSpec(Offset(w * 0.26f, topLeafY(rMid)), rMid, 38f)
            leaves += IvyLeafSpec(Offset(w * 0.34f, topLeafY(rSmall)), rSmall, -22f)
            leaves += IvyLeafSpec(Offset(w * 0.42f, topLeafY(rMid)), rMid, 30f)
            leaves += IvyLeafSpec(Offset(w * 0.50f, topLeafY(rSmall)), rSmall, -28f)
            leaves += IvyLeafSpec(Offset(w * 0.57f, topLeafY(rTop)), rTop, 14f)
            leaves += IvyLeafSpec(Offset(w * 0.72f, topLeafY(rTop) + 0.6f * u), rTop, 46f)
            leaves += IvyLeafSpec(Offset(w * 0.80f, topLeafY(rMid)), rMid, -18f)
            leaves += IvyLeafSpec(Offset(w * 0.87f, topLeafY(rSmall)), rSmall, 32f)
            leaves += IvyLeafSpec(Offset(w * 0.93f, topLeafY(rMid)), rMid, -28f)
            leaves += IvyLeafSpec(Offset(w - rTop * 0.85f, topLeafY(rTop)), rTop, 44f)
            leaves += IvyLeafSpec(Offset(rSmall * 0.82f, leftDrop * 0.46f), rSmall, -60f)
            leaves += IvyLeafSpec(Offset(rMid * 0.80f, leftDrop * 0.82f), rMid, -88f)
            leaves += IvyLeafSpec(Offset(w - rSmall * 0.86f, rightDrop * 0.48f), rSmall, 64f)
            leaves += IvyLeafSpec(Offset(w - rMid * 0.82f, rightDrop * 0.82f), rMid, 78f)

            glints += Offset(w * 0.14f, 9f * u)
            glints += Offset(w * 0.36f, 10f * u)
            glints += Offset(w * 0.64f, 7f * u)
            glints += Offset(w - 14f * u, 20f * u)
        }

        else -> {
            val leftDrop = minOf(h * 0.82f, h - 5f * u)
            val rightDrop = minOf(h * 0.76f, h - 5f * u)
            val stem = Path().apply {
                moveTo(0f, leftDrop)
                cubicTo(2f * u, leftDrop * 0.55f, 0.5f * u, 10f * u, 2.6f * u, 5f * u)
                quadraticTo(3.8f * u, 2f * u, 8.5f * u, 2.4f * u)
                cubicTo(w * 0.18f, 6.4f * u, w * 0.27f, 1.7f * u, w * 0.38f, 4f * u)
                cubicTo(w * 0.48f, 6.2f * u, w * 0.56f, 1.8f * u, w * 0.66f, 4.1f * u)
                cubicTo(w * 0.76f, 6.3f * u, w * 0.84f, 1.6f * u, w - 8.5f * u, 2.5f * u)
                quadraticTo(w - 3.6f * u, 2f * u, w - 2.5f * u, 5f * u)
                cubicTo(w - 0.6f * u, 10f * u, w - 2f * u, rightDrop * 0.55f, w, rightDrop)
            }
            drawIvyStem(stem, color, line)
            drawIvyTendril(
                start = Offset(w * 0.32f, topLeafY(rMid) + 2.4f * u),
                reach = 7.2f * u,
                lift = 4f * u,
                dirX = 1f,
                dirY = -1f,
                color = color.copy(alpha = color.alpha * 0.58f),
                strokeWidth = line * 0.72f,
            )
            drawIvyTendril(
                start = Offset(3f * u, leftDrop * 0.50f),
                reach = 5.8f * u,
                lift = 3.4f * u,
                dirX = 1f,
                dirY = -1f,
                color = color.copy(alpha = color.alpha * 0.52f),
                strokeWidth = line * 0.64f,
            )
            drawIvyTendril(
                start = Offset(w - 3f * u, rightDrop * 0.50f),
                reach = 5.8f * u,
                lift = 3.4f * u,
                dirX = -1f,
                dirY = -1f,
                color = color.copy(alpha = color.alpha * 0.52f),
                strokeWidth = line * 0.64f,
            )

            // 顶边：整条藤框（15 片叶）
            leaves += IvyLeafSpec(Offset(rBig * 0.95f, topLeafY(rBig)), rBig, -32f)
            leaves += IvyLeafSpec(Offset(w * 0.085f, topLeafY(rTop)), rTop, 34f)
            leaves += IvyLeafSpec(Offset(w * 0.145f, topLeafY(rSmall)), rSmall, -14f)
            leaves += IvyLeafSpec(Offset(w * 0.205f, topLeafY(rMid)), rMid, 42f)
            leaves += IvyLeafSpec(Offset(w * 0.275f, topLeafY(rMid)), rMid, 28f)
            leaves += IvyLeafSpec(Offset(w * 0.345f, topLeafY(rSmall)), rSmall, -20f)
            leaves += IvyLeafSpec(Offset(w * 0.415f, topLeafY(rMid)), rMid, 38f)
            leaves += IvyLeafSpec(Offset(w * 0.49f, topLeafY(rSmall)), rSmall, -26f)
            leaves += IvyLeafSpec(Offset(w * 0.56f, topLeafY(rMid)), rMid, 18f)
            leaves += IvyLeafSpec(Offset(w * 0.63f, topLeafY(rSmall)), rSmall, -34f)
            leaves += IvyLeafSpec(Offset(w * 0.70f, topLeafY(rMid)), rMid, 42f)
            leaves += IvyLeafSpec(Offset(w * 0.775f, topLeafY(rSmall)), rSmall, 10f)
            leaves += IvyLeafSpec(Offset(w * 0.84f, topLeafY(rTop)), rTop, -26f)
            leaves += IvyLeafSpec(Offset(w * 0.905f, topLeafY(rSmall)), rSmall, 40f)
            leaves += IvyLeafSpec(Offset(w - rMid * 0.85f, topLeafY(rMid)), rMid, 46f)

            // 左边：沿边下垂的 6 片叶（成簇、错落）
            leaves += IvyLeafSpec(Offset(rSmall * 0.82f, leftDrop * 0.18f), rSmall, -56f)
            leaves += IvyLeafSpec(Offset(rMid * 0.80f, leftDrop * 0.32f), rMid, -82f)
            leaves += IvyLeafSpec(Offset(rSmall * 0.90f, leftDrop * 0.46f), rSmall, -100f)
            leaves += IvyLeafSpec(Offset(rMid * 0.78f, leftDrop * 0.60f), rMid, -70f)
            leaves += IvyLeafSpec(Offset(rSmall * 0.84f, leftDrop * 0.74f), rSmall, -88f)
            leaves += IvyLeafSpec(Offset(rSmall * 0.78f, leftDrop * 0.88f), rSmall, -60f)

            // 右边：同样沿边下垂，反向卷回
            leaves += IvyLeafSpec(Offset(w - rSmall * 0.82f, rightDrop * 0.18f), rSmall, 56f)
            leaves += IvyLeafSpec(Offset(w - rMid * 0.80f, rightDrop * 0.32f), rMid, 80f)
            leaves += IvyLeafSpec(Offset(w - rSmall * 0.90f, rightDrop * 0.46f), rSmall, 100f)
            leaves += IvyLeafSpec(Offset(w - rMid * 0.78f, rightDrop * 0.60f), rMid, 70f)
            leaves += IvyLeafSpec(Offset(w - rSmall * 0.84f, rightDrop * 0.74f), rSmall, 88f)
            leaves += IvyLeafSpec(Offset(w - rSmall * 0.78f, rightDrop * 0.88f), rSmall, 62f)

            glints += Offset(w * 0.06f, 4.2f * u)
            glints += Offset(w * 0.24f, 10f * u)
            glints += Offset(w * 0.47f, 4f * u)
            glints += Offset(w * 0.68f, 9f * u)
            glints += Offset(w * 0.86f, 4.2f * u)
            glints += Offset(3.4f * u, leftDrop * 0.44f)
            glints += Offset(w - 3.6f * u, rightDrop * 0.56f)
        }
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
}

/**
 * 相邻同组卡片的「中间露出一点藤蔓」。
 *
 * [downward] 为真 = 从卡片底边向下伸（连向下一张）；为假 = 从卡片顶边向上伸（接上一张）。
 * 1.1.1 起不只是单线 + 一片叶：弯曲的双线藤茎、2~3 片五裂叶和一条卷须全部收在卡片
 * 顶/底边 22dp 的带状区域里，叶柄短梗还能接回茎上。两张卡片的段隔着 8dp 间距相望，
 * 视觉上像同一根藤从卡片背后爬过去。尺寸是整卡，所以这里的 22dp 一定落在 View 内。
 * 3/5 参数版本都以 [color] 为基准；5 参数版本允许调用方另外传暗部色与高光色。
 */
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
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val cx = w * 0.5f
    val u = 1.dp.toPx()
    val depth = 22f * u
    val edgeY = if (downward) h else 0f
    val innerY = if (downward) h - depth else depth
    val dir = if (downward) 1f else -1f
    val leafFill = color.copy(alpha = color.alpha * 0.28f)
    val leafStroke = color.copy(alpha = color.alpha * 0.86f)

    // 主茎：从卡片内部弯向边缘，两端都回到中线，和相邻卡片的段接得上。
    val mainStem = Path().apply {
        moveTo(cx, innerY)
        cubicTo(
            cx + 5f * u, innerY + dir * depth * 0.34f,
            cx - 5f * u, innerY + dir * depth * 0.68f,
            cx, edgeY,
        )
    }
    drawIvyStem(mainStem, color, strokeWidth)

    // 第二股细藤：与主茎在中间交叉，形成缠绕的「双线」而不是永远平行的两根线。
    val twinStem = Path().apply {
        moveTo(cx + 1.4f * u, innerY)
        cubicTo(
            cx + 6.2f * u, innerY + dir * depth * 0.30f,
            cx - 3.6f * u, innerY + dir * depth * 0.70f,
            cx + 1.4f * u, edgeY,
        )
    }
    drawPath(
        path = twinStem,
        color = color.copy(alpha = color.alpha * 0.46f),
        style = Stroke(width = strokeWidth * 0.58f, cap = StrokeCap.Round),
    )

    // 卷须：向上接时往上卷，向下接时往下垂；都在 22dp 带内。
    drawIvyTendril(
        start = Offset(cx + 0.9f * u, edgeY - dir * 16.4f * u),
        reach = 6.4f * u,
        lift = 4f * u,
        dirX = 1f,
        dirY = -dir,
        color = color.copy(alpha = color.alpha * 0.56f),
        strokeWidth = strokeWidth * 0.64f,
    )

    // 三片叶：以边缘为基准横向/纵向排开；向下接时绕水平镜像，方向保持自然。
    val leafA = Offset(cx - 6.2f * u, edgeY - dir * 8.8f * u)
    val leafB = Offset(cx + 5.2f * u, edgeY - dir * 11.8f * u)
    val leafC = Offset(cx + 1.9f * u, edgeY - dir * 5f * u)
    val rotA = if (downward) 244f else -64f
    val rotB = if (downward) 108f else 72f
    val rotC = if (downward) 215f else -35f

    drawBostonIvyLeaf(
        center = leafC,
        radius = 3f * u,
        rotationDeg = rotC,
        fill = leafFill.copy(alpha = leafFill.alpha * 0.92f),
        stroke = leafStroke.copy(alpha = leafStroke.alpha * 0.92f),
        strokeWidth = strokeWidth * 0.62f,
        shade = shade,
        highlight = highlight,
    )
    drawBostonIvyLeaf(
        center = leafA,
        radius = 5f * u,
        rotationDeg = rotA,
        fill = leafFill,
        stroke = leafStroke,
        strokeWidth = strokeWidth * 0.72f,
        shade = shade,
        highlight = highlight,
    )
    drawBostonIvyLeaf(
        center = leafB,
        radius = 4.2f * u,
        rotationDeg = rotB,
        fill = leafFill,
        stroke = leafStroke,
        strokeWidth = strokeWidth * 0.70f,
        shade = shade,
        highlight = highlight,
    )
}

// =====================================================================
// 1.1.1：公共小部件
// =====================================================================

/** 覆盖档里一片叶的规格；只为把「摆叶列表」与「按列表绘制」分开，不对外暴露。 */
private data class IvyLeafSpec(
    val at: Offset,
    val radius: Float,
    val rotation: Float,
    val opacity: Float = 1f,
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
            start = Offset(cx, top.y + usable * t),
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
        // 叶的倾斜角与对应正余弦（手写常量，避免在绘制热路径里做三角函数）。
        val tiltIndex = i % 4
        val tilt = when (tiltIndex) {
            0 -> 30f
            1 -> 44f
            2 -> 24f
            else -> 50f
        }
        val sinTilt = when (tiltIndex) {
            0 -> 0.500f
            1 -> 0.695f
            2 -> 0.407f
            else -> 0.766f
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
        // 让叶柄末端正好落在中轴上（叶心横向偏移 = 叶柄末端旋转后的反推）。
        val leafCenter = Offset(cx + side * radius * 1.04f * sinTilt, leafCenterY)
        val attachY = leafCenterY + radius * 1.04f * cosTilt
        drawCircle(
            color = stemColor.copy(alpha = stemColor.alpha * 0.60f),
            radius = width * 0.58f,
            center = Offset(cx, attachY),
        )
        drawBostonIvyLeaf(
            center = leafCenter,
            radius = radius,
            rotationDeg = side * tilt,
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
            val point = Offset(cx + xOffset, top.y + usable * fraction)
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
