package dev.lumen.note.core.design

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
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
 * [radius] 是名义半径：叶宽约 1.8r、高约 1.45r；轮廓顺时针从叶柄基画回叶柄基。
 * 不用圆/椭圆近似——爬山虎的辨识度就在「五裂 + 裂间凹口」。
 */
fun bostonIvyLeafPath(center: Offset, radius: Float): Path {
    val r = radius
    val cx = center.x
    val baseY = center.y + r * 0.55f
    return Path().apply {
        moveTo(cx, baseY)
        // 左下裂片
        cubicTo(cx - r * 0.30f, baseY - r * 0.15f, cx - r * 0.92f, baseY - r * 0.20f, cx - r * 0.86f, baseY - r * 0.55f)
        // 左下 ↔ 左上之间的凹口
        quadraticTo(cx - r * 0.58f, baseY - r * 0.62f, cx - r * 0.48f, baseY - r * 0.68f)
        // 左上裂片
        cubicTo(cx - r * 0.82f, baseY - r * 0.88f, cx - r * 0.72f, baseY - r * 1.22f, cx - r * 0.48f, baseY - r * 1.18f)
        quadraticTo(cx - r * 0.28f, baseY - r * 1.02f, cx - r * 0.16f, baseY - r * 0.98f)
        // 顶裂片
        quadraticTo(cx - r * 0.22f, baseY - r * 1.36f, cx, baseY - r * 1.30f)
        quadraticTo(cx + r * 0.22f, baseY - r * 1.36f, cx + r * 0.16f, baseY - r * 0.98f)
        // 右上裂片
        quadraticTo(cx + r * 0.28f, baseY - r * 1.02f, cx + r * 0.48f, baseY - r * 1.18f)
        cubicTo(cx + r * 0.72f, baseY - r * 1.22f, cx + r * 0.82f, baseY - r * 0.88f, cx + r * 0.48f, baseY - r * 0.68f)
        // 右下凹口与右下裂片
        quadraticTo(cx + r * 0.58f, baseY - r * 0.62f, cx + r * 0.86f, baseY - r * 0.55f)
        cubicTo(cx + r * 0.92f, baseY - r * 0.20f, cx + r * 0.30f, baseY - r * 0.15f, cx, baseY)
        close()
    }
}

/**
 * 画一片爬山虎叶：[rotationDeg] 绕 [center] 旋转。
 *
 * 叶脉 5 条从叶柄向五个裂片尖射；叶柄是一小段往下伸的线（重叠在藤干上）。
 * 先铺一层错位淡影、再正色、再描边——与 P9 银杏叶同样的三层画法，保证在莫兰迪底上有纸压感。
 */
fun DrawScope.drawBostonIvyLeaf(
    center: Offset,
    radius: Float,
    rotationDeg: Float,
    fill: Color,
    stroke: Color,
    strokeWidth: Float,
) {
    val path = bostonIvyLeafPath(center, radius)
    val r = radius
    val hub = Offset(center.x, center.y + r * 0.12f)
    val base = Offset(center.x, center.y + r * 0.55f)
    val stemEnd = Offset(center.x, center.y + r * 1.0f)
    val tips = listOf(
        Offset(center.x - r * 0.80f, center.y - r * 0.02f),
        Offset(center.x - r * 0.42f, center.y - r * 0.66f),
        Offset(center.x, center.y - r * 0.78f),
        Offset(center.x + r * 0.42f, center.y - r * 0.66f),
        Offset(center.x + r * 0.80f, center.y - r * 0.02f),
    )
    rotate(rotationDeg, pivot = center) {
        drawPath(path, fill.copy(alpha = 0.45f), style = Stroke(width = strokeWidth * 1.8f))
        drawPath(path, fill)
        tips.forEach { tip ->
            drawLine(
                color = stroke,
                start = hub,
                end = tip,
                strokeWidth = strokeWidth * 0.55f,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
            )
        }
        drawLine(stroke, base, stemEnd, strokeWidth = strokeWidth * 0.9f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawPath(path, stroke, style = Stroke(width = strokeWidth))
    }
}

/** 爬山虎的「节」：一片正立的叶（时间轴节点用）。 */
fun DrawScope.drawIvyNode(
    center: Offset,
    radius: Float,
    fill: Color,
    stroke: Color,
    strokeWidth: Float,
) = drawBostonIvyLeaf(
    center = center,
    radius = radius,
    rotationDeg = 0f,
    fill = fill,
    stroke = stroke,
    strokeWidth = strokeWidth,
)

/**
 * 组内藤蔓的「覆盖档」画法（图 4）：档位由 `GroupVineInfo.vineLevel` 给，1 轻 / 2 中 / 3 重。
 *
 * - 1（Subtle Corner Border）：左上角一段弯藤 + 两片小叶；
 * - 2：左上 + 右上两角，沿左边再垂一小段（四片叶）；
 * - 3（Heavy Wrapping Border / Header Frame）：顶边一整条藤 + 左右两边各垂到一半，
 *   叶沿顶边与两侧分布（叶子覆盖在卡片边沿，像爬山虎爬满画框）。
 *
 * 画在卡片上层但透明底、不接收指针；颜色由调用方给主题色，不写死。
 * [anchor] 为真（组锚点）时在右上角加一枚金色小果点，作为「这一篇先被选定」的安静提示。
 */
fun DrawScope.drawGroupIvyCoverage(
    level: Int,
    color: Color,
    strokeWidth: Float,
    anchor: Boolean = false,
) {
    if (level <= 0) return
    val w = size.width
    val h = size.height
    val leafR = 7.5.dp.toPx()
    val fillAlpha = if (level >= 3) 0.30f else 0.22f
    val fill = color.copy(alpha = fillAlpha)
    val stroke = color.copy(alpha = 0.85f)

    // 顶边藤（档 1 只有左上角一小段）
    val reach = when (level) {
        1 -> w * 0.32f
        2 -> w * 0.48f
        else -> w
    }
    val topVine = Path().apply {
        moveTo(0f, h * 0.16f)
        cubicTo(0f, h * 0.04f, reach * 0.32f, 0f, reach, h * 0.02f)
    }
    drawPath(topVine, color.copy(alpha = 0.55f), style = Stroke(width = strokeWidth * 1.5f))
    drawPath(topVine, stroke, style = Stroke(width = strokeWidth))

    // 左侧垂藤（档 2 短、档 3 到半高）
    if (level >= 2) {
        val len = if (level == 2) h * 0.34f else h * 0.62f
        val sideVine = Path().apply {
            moveTo(0f, h * 0.14f)
            cubicTo(strokeWidth * 3f, len * 0.35f, strokeWidth * 1.2f, len * 0.72f, strokeWidth * 2.6f, len)
        }
        drawPath(sideVine, color.copy(alpha = 0.55f), style = Stroke(width = strokeWidth * 1.5f))
        drawPath(sideVine, stroke, style = Stroke(width = strokeWidth))
    }

    // 档 3：右侧也垂一半 + 整个顶边成框
    if (level >= 3) {
        val rightVine = Path().apply {
            moveTo(w, h * 0.10f)
            cubicTo(w - strokeWidth * 3f, h * 0.28f, w - strokeWidth * 1.4f, h * 0.46f, w - strokeWidth * 2.8f, h * 0.62f)
        }
        drawPath(rightVine, color.copy(alpha = 0.55f), style = Stroke(width = strokeWidth * 1.5f))
        drawPath(rightVine, stroke, style = Stroke(width = strokeWidth))
    }

    // 叶子：按档位沿边摆放，每片朝向不同角度
    val leaves = mutableListOf<Pair<Offset, Float>>()
    leaves.add(Offset(w * 0.13f, h * 0.11f) to 28f)
    if (level == 1) {
        leaves.add(Offset(w * 0.27f, h * 0.035f) to 62f)
    } else {
        leaves.add(Offset(w * 0.05f, h * 0.32f) to -30f)
        leaves.add(Offset(w * 0.26f, h * 0.04f) to 58f)
        leaves.add(Offset(w * 0.40f, h * 0.05f) to 96f)
    }
    if (level >= 3) {
        leaves.add(Offset(w * 0.58f, h * 0.04f) to 82f)
        leaves.add(Offset(w * 0.76f, h * 0.035f) to 108f)
        leaves.add(Offset(w * 0.92f, h * 0.10f) to 136f)
        leaves.add(Offset(w * 0.95f, h * 0.36f) to 168f)
        leaves.add(Offset(w * 0.04f, h * 0.52f) to -52f)
    }
    leaves.forEach { (at, deg) ->
        drawBostonIvyLeaf(
            center = at,
            radius = leafR,
            rotationDeg = deg,
            fill = fill,
            stroke = stroke,
            strokeWidth = strokeWidth * 0.8f,
        )
    }

    if (anchor) {
        drawCircle(
            color = Color(0xFFC9A86A).copy(alpha = 0.9f),
            radius = 2.2.dp.toPx(),
            center = Offset(w - 12.dp.toPx(), 12.dp.toPx()),
        )
    }
}

/**
 * 相邻同组卡片的「中间露出一点藤蔓」。
 *
 * [downward] 为真 = 从卡片底边向下伸（连向下一张）；为假 = 从卡片顶边向上伸（接上一张）。
 * 每段是一小截弯茎 + 一片小叶，画在卡片上/下边沿；两张卡片的段隔着 8dp 间距相望，
 * 视觉上像同一根藤从卡片背后爬过去（图 5）。
 */
fun DrawScope.drawIvyPeek(downward: Boolean, color: Color, strokeWidth: Float) {
    val cx = size.width * 0.5f
    val h = size.height
    val edgeY = if (downward) h else 0f
    val innerY = if (downward) h - 16.dp.toPx() else 16.dp.toPx()
    val stem = Path().apply {
        moveTo(cx, innerY)
        cubicTo(cx + strokeWidth * 4f, (innerY + edgeY) / 2f, cx - strokeWidth * 3f, (innerY + edgeY) / 2f, cx, edgeY)
    }
    drawPath(stem, color.copy(alpha = 0.55f), style = Stroke(width = strokeWidth * 1.5f))
    drawPath(stem, color.copy(alpha = 0.85f), style = Stroke(width = strokeWidth))
    val leafY = if (downward) h - 7.dp.toPx() else 7.dp.toPx()
    drawBostonIvyLeaf(
        center = Offset(cx + 4.dp.toPx(), leafY),
        radius = 4.5.dp.toPx(),
        rotationDeg = if (downward) 152f else -28f,
        fill = color.copy(alpha = 0.24f),
        stroke = color.copy(alpha = 0.8f),
        strokeWidth = strokeWidth * 0.8f,
    )
}
