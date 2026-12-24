package dev.lumen.note.core.design

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.lumen.note.ui.theme.ShiguangColors
import kotlin.math.roundToInt

/**
 * 门 / 门铃 / 西式壁灯的绘制（按参考元素表做的视觉还原）。
 *
 * 用户真机反馈：*「接下来这个就是设计问题。你按照示意图建模吧，也别考虑简化不简化了，
 * 按照你最大的努力去还原一下。」*  所以这里不省路径：旧式木框 + 3×4 玻璃格门（下木裙板、
 * 左侧黄铜把手、右侧合页）、右上的爬山虎藤蔓（顶藤 + 沿右边爬下 + 卷须 + 五裂叶簇）、
 * 悬吊的黑板门牌；顶栏则按参考图拆成浅色「老式门铃」与深色「西式壁灯」。
 *
 * 颜色全部从 [MaterialTheme.colorScheme] 按背景明度现算（[doorInk]），再掺少量固定的
 * 黄铜 / 暖黄灯光色；不在本文件里写死一套只适合浅色或只适合深色的木色。
 *
 * 门是静态层（鸟/灯在别的节点上动），所以用 `drawWithCache` + `ImageBitmap` 把整扇门
 * 烘成一张与画布同尺寸的位图（与 PaperGrain.kt 的烘法一致）：每帧只贴图，不重算路径。
 * 画布尺寸变化（转屏/分屏）时 `drawWithCache` 会按新尺寸重烘。
 */

/** 浅色门铃的横臂高度（h 的比例），鸟的停点也跟着它算。 */
val DAY_BELL_ARM_Y: Float = 0.27f

/** 深色壁灯的灯顶高度（h 的比例），乌鸦停点也跟着它算。 */
val NIGHT_LANTERN_ROOF_Y: Float = 0.30f

/** 深色壁灯的灯罩中心（w 的比例）。 */
val NIGHT_LANTERN_CX: Float = 0.545f

/**
 * 门的调色板。全部字段都是可以直接 draw 的 Color（需要透明度已经乘好）。
 */
class DoorInk(
    val dark: Boolean,
    val wood: Color,
    val hl: Color,
    val shad: Color,
    val seam: Color,
    val grain: Color,
    val glassTop: Color,
    val glassMid: Color,
    val glassBottom: Color,
    val paneGlow: Color,
    val paneGlowCore: Color,
    val shine: Color,
    val brass: Color,
    val brassLight: Color,
    val brassDark: Color,
    val ivyFill: Color,
    val ivyFillLight: Color,
    val ivyStroke: Color,
    val ivyVein: Color,
    val plackFrame: Color,
    val plackLight: Color,
    val board: Color,
    val chalk: Color,
)

/** 按主题色与背景明度算门色板（浅色奶油/灰木，深色深木 + 暖黄玻璃）。 */
@Composable
fun doorInk(dark: Boolean): DoorInk {
    val sc = MaterialTheme.colorScheme
    return if (!dark) {
        DoorInk(
            dark = false,
            wood = sc.secondaryContainer,
            hl = sc.surface,
            shad = sc.onSurfaceVariant.copy(alpha = 0.42f),
            seam = sc.onSurface.copy(alpha = 0.42f),
            grain = sc.onSurfaceVariant.copy(alpha = 0.18f),
            glassTop = sc.surface.copy(alpha = 0.96f),
            glassMid = sc.surfaceVariant.copy(alpha = 0.96f),
            glassBottom = sc.secondaryContainer.copy(alpha = 0.92f),
            paneGlow = sc.surface,
            paneGlowCore = sc.surface,
            shine = Color(0xFFFFFFFF).copy(alpha = 0.30f),
            brass = Color(0xFFB39A64),
            brassLight = Color(0xFFE4D0A0),
            brassDark = Color(0xFF7A643C),
            ivyFill = sc.primary.copy(alpha = 0.38f),
            ivyFillLight = sc.surface.copy(alpha = 0.22f),
            ivyStroke = sc.primary.copy(alpha = 0.92f),
            ivyVein = sc.surface.copy(alpha = 0.55f),
            plackFrame = sc.secondary,
            plackLight = sc.surface,
            board = ShiguangColors.Blackbord,
            chalk = ShiguangColors.Chalk,
        )
    } else {
        DoorInk(
            dark = true,
            wood = sc.secondaryContainer,
            hl = sc.secondary.copy(alpha = 0.55f),
            shad = Color(0xFF0F0E0C).copy(alpha = 0.42f),
            seam = Color(0xFF0B0A09).copy(alpha = 0.55f),
            grain = Color(0xFF0B0A09).copy(alpha = 0.28f),
            glassTop = Color(0xFFE8C98C).copy(alpha = 0.28f),
            glassMid = Color(0xFFE8C98C).copy(alpha = 0.44f),
            glassBottom = Color(0xFFD7B577).copy(alpha = 0.26f),
            paneGlow = Color(0xFFF0D08C),
            paneGlowCore = Color(0xFFFFE7B0),
            shine = Color(0xFFFFE9BA).copy(alpha = 0.16f),
            brass = Color(0xFFC7A96C),
            brassLight = Color(0xFFF0DCAA),
            brassDark = Color(0xFF6E5A38),
            ivyFill = sc.primary.copy(alpha = 0.32f),
            ivyFillLight = sc.secondary.copy(alpha = 0.18f),
            ivyStroke = sc.primary.copy(alpha = 0.80f),
            ivyVein = Color(0xFFF0D08C).copy(alpha = 0.34f),
            plackFrame = sc.secondary.copy(alpha = 0.72f),
            plackLight = sc.secondary.copy(alpha = 0.55f),
            board = ShiguangColors.Blackbord,
            chalk = ShiguangColors.Chalk,
        )
    }
}

/**
 * 门背景：把整扇门（木框 / 玻璃 / 爬山虎）烘成一张画布大小的 [ImageBitmap] 再贴上去。
 * 与 PaperGrain.kt 的 `drawWithCache` 写法一致；[ink] 由调用方在可组合上下文里算好，
 * 避免在绘制 lambda 里读主题。
 */
fun Modifier.doorBackdrop(ink: DoorInk): Modifier = drawWithCache {
    val widthPx = size.width.roundToInt().coerceAtLeast(1)
    val heightPx = size.height.roundToInt().coerceAtLeast(1)
    val layer = ImageBitmap(widthPx, heightPx)
    CanvasDrawScope().draw(
        density = this,
        layoutDirection = layoutDirection,
        canvas = Canvas(layer),
        size = Size(widthPx.toFloat(), heightPx.toFloat()),
    ) {
        drawConservatoryDoor(ink)
    }
    onDrawWithContent {
        drawContent()
        drawImage(image = layer, dstSize = IntSize(widthPx, heightPx))
    }
}

// =========================================================================
// 玻璃门（Conservatory Door）
// =========================================================================

/** 画整扇旧式木框玻璃门与右上爬山虎。坐标全按画布 w/h 的比例，任何尺寸比例都成立。 */
fun DrawScope.drawConservatoryDoor(ink: DoorInk) {
    val w = size.width
    val h = size.height
    if (w <= 1f || h <= 1f) return
    val u = 1.dp.toPx()

    // 门的几何：外框 / 左右门梃 / 玻璃区 / 下部木裙板
    val outerL = w * 0.035f
    val outerR = w * 0.965f
    val outerT = h * 0.010f
    val outerB = h * 0.988f
    val stileL = w * 0.125f
    val stileR = w * 0.875f
    val glassT = h * 0.072f
    val glassB = h * 0.775f
    val glassW = stileR - stileL
    val glassH = glassB - glassT
    val panelT = h * 0.800f
    val panelB = h * 0.958f
    val doorW = outerR - outerL
    val doorH = outerB - outerT

    // 门后的落影
    drawRoundRect(
        color = ink.shad,
        topLeft = Offset(outerL - u * 1.4f, outerT + u * 2.0f),
        size = Size(doorW + u * 2.8f, doorH + u * 1.4f),
        cornerRadius = CornerRadius(3f * u),
    )
    // 门体
    drawRoundRect(
        color = ink.wood,
        topLeft = Offset(outerL, outerT),
        size = Size(doorW, doorH),
        cornerRadius = CornerRadius(2.5f * u),
    )
    // 顶帽（略宽出一点，像参考图的门头线脚）
    drawRoundRect(
        color = ink.wood,
        topLeft = Offset(outerL - u * 0.9f, outerT),
        size = Size(doorW + u * 1.8f, h * 0.030f),
        cornerRadius = CornerRadius(2.2f * u),
    )
    drawLine(ink.hl, Offset(outerL, outerT + u * 1.2f), Offset(outerR, outerT + u * 1.2f), strokeWidth = u * 0.9f, cap = StrokeCap.Round)
    drawLine(ink.shad, Offset(outerL + u, outerT + h * 0.030f), Offset(outerR - u, outerT + h * 0.030f), strokeWidth = u * 1.1f)
    drawLine(ink.hl.copy(alpha = 0.45f), Offset(outerL + u * 2f, outerT + h * 0.033f), Offset(outerR - u * 2f, outerT + h * 0.033f), strokeWidth = u * 0.7f)

    // ---- 木框线脚：左门梃 / 右门梃 / 上横档 / 下横档 ----
    drawLine(ink.hl, Offset(outerL + u * 2.0f, outerT + h * 0.045f), Offset(outerL + u * 2.0f, outerB - h * 0.025f), strokeWidth = u * 1.3f, cap = StrokeCap.Round)
    drawLine(ink.shad, Offset(stileL - u * 0.8f, glassT - h * 0.015f), Offset(stileL - u * 0.8f, panelB + h * 0.010f), strokeWidth = u * 1.1f)
    drawLine(ink.shad, Offset(outerR - u * 1.8f, outerT + h * 0.045f), Offset(outerR - u * 1.8f, outerB - h * 0.025f), strokeWidth = u * 1.1f)
    drawLine(ink.hl.copy(alpha = 0.55f), Offset(stileR + u * 1.4f, glassT + h * 0.010f), Offset(stileR + u * 1.4f, glassB - h * 0.010f), strokeWidth = u * 1.1f, cap = StrokeCap.Round)
    drawLine(ink.hl, Offset(stileL, glassB + u * 1.5f), Offset(stileR, glassB + u * 1.5f), strokeWidth = u * 1.2f, cap = StrokeCap.Round)
    drawLine(ink.shad, Offset(stileL, panelB + u * 2.0f), Offset(stileR, panelB + u * 2.0f), strokeWidth = u * 1.0f)
    drawLine(ink.shad, Offset(stileL - u, panelT - u * 0.6f), Offset(stileR + u, panelT - u * 0.6f), strokeWidth = u * 1.2f)
    drawLine(ink.hl, Offset(stileL + u * 2f, panelT + u * 1.2f), Offset(stileR - u * 2f, panelT + u * 1.2f), strokeWidth = u * 1.0f, cap = StrokeCap.Round)

    // ---- 木纹：门梃竖纹、门头/裙板横纹 ----
    drawGrainLine(ink.grain, u * 0.9f, outerL + doorW * 0.026f, outerT + h * 0.06f, outerL + doorW * 0.026f, outerB - h * 0.035f, u * 1.1f, 5)
    drawGrainLine(ink.grain, u * 0.8f, outerL + doorW * 0.048f, outerT + h * 0.13f, outerL + doorW * 0.048f, outerB - h * 0.10f, u * 0.9f, 4)
    drawGrainLine(ink.grain, u * 0.9f, outerR - doorW * 0.026f, outerT + h * 0.07f, outerR - doorW * 0.026f, outerB - h * 0.04f, u * 1.1f, 5)
    drawGrainLine(ink.grain, u * 0.8f, outerR - doorW * 0.050f, outerT + h * 0.14f, outerR - doorW * 0.050f, outerB - h * 0.12f, u * 0.9f, 4)
    drawGrainLine(ink.grain, u * 0.8f, outerL + doorW * 0.12f, outerT + h * 0.014f, outerR - doorW * 0.12f, outerT + h * 0.014f, u * 0.9f, 4)
    drawGrainLine(ink.grain, u * 0.8f, outerL + doorW * 0.15f, outerT + h * 0.024f, outerR - doorW * 0.15f, outerT + h * 0.024f, u * 0.9f, 4)

    // ---- 玻璃芯：竖向渐变；浅色近奶油白，深色透暖光 ----
    drawRoundRect(
        brush = Brush.verticalGradient(
            colors = listOf(ink.glassTop, ink.glassMid, ink.glassBottom),
            startY = glassT,
            endY = glassB,
        ),
        topLeft = Offset(stileL, glassT),
        size = Size(glassW, glassH),
        cornerRadius = CornerRadius(2f * u),
    )

    // 3 列 × 4 行窗格（最上格小、下三格长）
    val colW = glassW / 3f
    val rowBounds = listOf(
        glassT,
        glassT + glassH * 0.20f,
        glassT + glassH * 0.46f,
        glassT + glassH * 0.73f,
        glassB,
    )
    val bar = 3.1f * u
    for (c in 0 until 3) {
        val px0 = stileL + colW * c
        val px1 = px0 + colW
        for (r in 0 until 4) {
            val py0 = rowBounds[r]
            val py1 = rowBounds[r + 1]
            if (!ink.dark) {
                // 浅色玻璃的斜向薄高光（在窗格内，不越界）
                drawLine(
                    color = ink.shine,
                    start = Offset(px0 + colW * 0.20f, py1 - (py1 - py0) * 0.24f),
                    end = Offset(px0 + colW * 0.70f, py0 + (py1 - py0) * 0.24f),
                    strokeWidth = 1.7f * u,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = ink.shine.copy(alpha = 0.12f),
                    start = Offset(px0 + colW * 0.46f, py1 - (py1 - py0) * 0.30f),
                    end = Offset(px0 + colW * 0.82f, py0 + (py1 - py0) * 0.30f),
                    strokeWidth = u * 0.9f,
                    cap = StrokeCap.Round,
                )
            } else {
                // 深色：每格中心一团暖光（半径压在格宽内，四周留暗角，像参考图的夜灯透玻璃）
                val paneCx = (px0 + px1) / 2f
                val paneCy = (py0 + py1) / 2f
                val rowTone = when (r) {
                    0 -> 0.84f
                    1 -> 1f
                    2 -> 1f
                    else -> 0.88f
                }
                val colTone = if (c == 1) 1f else 0.84f
                val tone = rowTone * colTone
                val paneH = py1 - py0
                val shortSide = if (colW < paneH) colW else paneH
                // 0.50 倍格宽：暖光刚好在格内收尽，不越到门梃上（四周暗角与参考图一致）。
                val rad = shortSide * 0.50f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            ink.paneGlowCore.copy(alpha = 0.58f * tone),
                            ink.paneGlow.copy(alpha = 0.36f * tone),
                            Color.Transparent,
                        ),
                        center = Offset(paneCx, paneCy),
                        radius = rad,
                    ),
                    radius = rad,
                    center = Offset(paneCx, paneCy),
                )
            }
        }
    }

    // ---- 窗棂：竖二横三的木条，两侧分别压暗线/亮线 ----
    for (c in 1..2) {
        val x = stileL + colW * c
        drawRoundRect(
            color = ink.wood,
            topLeft = Offset(x - bar / 2f, glassT),
            size = Size(bar, glassH),
            cornerRadius = CornerRadius(0.8f * u),
        )
        drawLine(ink.shad, Offset(x - bar / 2f + u * 0.5f, glassT + u), Offset(x - bar / 2f + u * 0.5f, glassB - u), strokeWidth = u * 0.7f)
        drawLine(ink.hl, Offset(x + bar / 2f - u * 0.5f, glassT + u), Offset(x + bar / 2f - u * 0.5f, glassB - u), strokeWidth = u * 0.7f)
        if (ink.dark) {
            drawLine(ink.paneGlow.copy(alpha = 0.22f), Offset(x - bar / 2f - u * 0.4f, glassT + u * 2f), Offset(x - bar / 2f - u * 0.4f, glassB - u * 2f), strokeWidth = u * 0.55f)
            drawLine(ink.paneGlow.copy(alpha = 0.22f), Offset(x + bar / 2f + u * 0.4f, glassT + u * 2f), Offset(x + bar / 2f + u * 0.4f, glassB - u * 2f), strokeWidth = u * 0.55f)
        }
    }
    for (r in 1 until 4) {
        val y = rowBounds[r]
        drawRoundRect(
            color = ink.wood,
            topLeft = Offset(stileL, y - bar / 2f),
            size = Size(glassW, bar),
            cornerRadius = CornerRadius(0.8f * u),
        )
        drawLine(ink.shad, Offset(stileL + u, y - bar / 2f + u * 0.5f), Offset(stileR - u, y - bar / 2f + u * 0.5f), strokeWidth = u * 0.7f)
        drawLine(ink.hl, Offset(stileL + u, y + bar / 2f - u * 0.5f), Offset(stileR - u, y + bar / 2f - u * 0.5f), strokeWidth = u * 0.7f)
        if (ink.dark) {
            drawLine(ink.paneGlow.copy(alpha = 0.20f), Offset(stileL + u * 2f, y - bar / 2f - u * 0.4f), Offset(stileR - u * 2f, y - bar / 2f - u * 0.4f), strokeWidth = u * 0.55f)
            drawLine(ink.paneGlow.copy(alpha = 0.20f), Offset(stileL + u * 2f, y + bar / 2f + u * 0.4f), Offset(stileR - u * 2f, y + bar / 2f + u * 0.4f), strokeWidth = u * 0.55f)
        }
    }
    // 玻璃内框收边
    drawRoundRect(
        color = ink.seam,
        topLeft = Offset(stileL - u * 0.6f, glassT - u * 0.6f),
        size = Size(glassW + u * 1.2f, glassH + u * 1.2f),
        cornerRadius = CornerRadius(2.2f * u),
        style = Stroke(width = u * 1.3f),
    )

    // ---- 下木裙板：外压线 + 内凹板 + 斜角线脚 + 横木纹 ----
    drawRoundRect(
        color = ink.wood,
        topLeft = Offset(stileL, panelT),
        size = Size(glassW, panelB - panelT),
        cornerRadius = CornerRadius(2f * u),
    )
    val pL = stileL + glassW * 0.07f
    val pR = stileR - glassW * 0.07f
    val pT = panelT + (panelB - panelT) * 0.12f
    val pB = panelB - (panelB - panelT) * 0.12f
    drawRoundRect(
        color = ink.shad,
        topLeft = Offset(pL, pT),
        size = Size(pR - pL, pB - pT),
        cornerRadius = CornerRadius(2f * u),
    )
    drawRoundRect(
        color = ink.hl.copy(alpha = 0.34f),
        topLeft = Offset(pL + u * 2.2f, pT + u * 2.2f),
        size = Size(pR - pL - u * 4.4f, pB - pT - u * 4.4f),
        cornerRadius = CornerRadius(1.6f * u),
        style = Stroke(width = u * 0.8f),
    )
    // 凹板的斜角线脚（上/左压暗，下/右提亮）
    val mit = glassW * 0.10f
    drawLine(ink.shad, Offset(pL, pT), Offset(pL + mit, pT + mit * 0.7f), strokeWidth = u * 1.0f)
    drawLine(ink.shad, Offset(pR, pT), Offset(pR - mit, pT + mit * 0.7f), strokeWidth = u * 1.0f)
    drawLine(ink.hl, Offset(pL, pB), Offset(pL + mit, pB - mit * 0.7f), strokeWidth = u * 0.9f)
    drawLine(ink.hl, Offset(pR, pB), Offset(pR - mit, pB - mit * 0.7f), strokeWidth = u * 0.9f)
    drawGrainLine(ink.grain, u * 0.85f, pL + u * 6f, pT + (pB - pT) * 0.34f, pR - u * 6f, pT + (pB - pT) * 0.36f, u * 1.0f, 4)
    drawGrainLine(ink.grain, u * 0.85f, pL + u * 8f, pT + (pB - pT) * 0.66f, pR - u * 8f, pT + (pB - pT) * 0.68f, u * 1.0f, 4)

    // ---- 左侧黄铜把手（参考图：把手在左、合页在右）：底板 + 锁孔 + 弯柄 ----
    drawDoorHandle(ink, w, h, u)

    // ---- 右侧合页（上下两枚，黄铜）----
    drawDoorHinge(ink, (stileR + outerR) / 2f, h * 0.21f, h * 0.038f, u)
    drawDoorHinge(ink, (stileR + outerR) / 2f, h * 0.845f, h * 0.038f, u)

    // ---- 右上的爬山虎藤蔓（顶藤 + 沿右门梃爬下 + 卷须 + 五裂叶簇）----
    drawDoorIvy(ink)
}

private fun DrawScope.drawDoorHandle(ink: DoorInk, w: Float, h: Float, u: Float) {
    val cy = h * 0.505f
    val cx = w * 0.078f
    val halfW = w * 0.027f
    val halfH = h * 0.052f

    // 底板后的落影
    val plateShadow = doorHandlePlatePath(cx + u * 1.2f, cy + u * 1.6f, halfW, halfH)
    drawPath(plateShadow, ink.shad)
    // 底板（上下带卷角的竖牌）
    drawPath(doorHandlePlatePath(cx, cy, halfW, halfH), ink.brassDark)
    drawPath(doorHandlePlatePath(cx, cy, halfW * 0.90f, halfH * 0.95f), ink.brass)
    drawLine(ink.brassLight.copy(alpha = 0.65f), Offset(cx - halfW * 0.55f, cy - halfH * 0.65f), Offset(cx - halfW * 0.55f, cy + halfH * 0.60f), strokeWidth = u * 0.8f, cap = StrokeCap.Round)

    // 锁孔
    val keyY = cy + halfH * 0.38f
    drawCircle(ink.brassDark, radius = u * 1.4f, center = Offset(cx, keyY))
    drawLine(ink.brassDark, Offset(cx, keyY), Offset(cx, keyY + u * 2.0f), strokeWidth = u * 1.3f, cap = StrokeCap.Round)

    // 弯柄：从底板向右、略向上挑，伸到玻璃格前
    val lever = Path().apply {
        moveTo(cx + halfW * 0.30f, cy - halfH * 0.08f)
        cubicTo(
            w * 0.090f, cy - h * 0.028f,
            w * 0.140f, cy - h * 0.026f,
            w * 0.168f, cy - h * 0.004f,
        )
    }
    drawPath(lever, ink.brassDark, style = Stroke(width = u * 3.6f))
    drawPath(lever, ink.brass, style = Stroke(width = u * 2.8f))
    drawPath(lever, ink.brassLight.copy(alpha = 0.65f), style = Stroke(width = u * 0.8f))
    drawCircle(ink.brassDark, radius = u * 2.6f, center = Offset(w * 0.168f, cy - h * 0.004f))
    drawCircle(ink.brass, radius = u * 2.1f, center = Offset(w * 0.168f, cy - h * 0.004f))
    drawCircle(ink.brassLight, radius = u * 0.8f, center = Offset(w * 0.163f, cy - h * 0.008f))
}

private fun doorHandlePlatePath(cx: Float, cy: Float, halfW: Float, halfH: Float): Path {
    val shoulder = halfW * 0.62f
    return Path().apply {
        moveTo(cx, cy - halfH - halfW * 0.18f)
        quadraticTo(cx + halfW * 0.75f, cy - halfH - halfW * 0.10f, cx + halfW, cy - halfH + halfW * 0.55f)
        lineTo(cx + halfW, cy + halfH - halfW * 0.55f)
        quadraticTo(cx + halfW * 0.70f, cy + halfH + halfW * 0.10f, cx, cy + halfH + halfW * 0.16f)
        quadraticTo(cx - halfW * 0.70f, cy + halfH + halfW * 0.10f, cx - halfW, cy + halfH - halfW * 0.55f)
        lineTo(cx - halfW, cy - halfH + halfW * 0.55f)
        quadraticTo(cx - halfW * 0.75f, cy - halfH - halfW * 0.10f, cx, cy - halfH - halfW * 0.18f)
        close()
    }
}

private fun DrawScope.drawDoorHinge(ink: DoorInk, hx: Float, hy: Float, height: Float, u: Float) {
    drawRoundRect(
        color = ink.brassDark,
        topLeft = Offset(hx - u * 2.0f, hy - height / 2f),
        size = Size(u * 4.0f, height),
        cornerRadius = CornerRadius(u * 1.8f),
    )
    drawRoundRect(
        color = ink.brass,
        topLeft = Offset(hx - u * 1.5f, hy - height / 2f + u * 0.4f),
        size = Size(u * 2.4f, height - u * 0.8f),
        cornerRadius = CornerRadius(u * 1.2f),
    )
    drawCircle(ink.brassLight.copy(alpha = 0.75f), radius = u * 0.7f, center = Offset(hx - u * 0.3f, hy - height * 0.28f))
    drawCircle(ink.brassLight.copy(alpha = 0.75f), radius = u * 0.7f, center = Offset(hx - u * 0.3f, hy + height * 0.20f))
}

// =========================================================================
// 爬山虎藤蔓（参考图：Climbing Edge Vine / Dense Wrapping Cluster）
// =========================================================================

private class LeafSpot(
    val fx: Float,
    val fy: Float,
    /** 叶半径，按画布宽度的比例（不同分屏宽度下保持比例）。 */
    val fr: Float,
    val deg: Float,
)

private fun DrawScope.drawDoorIvy(ink: DoorInk) {
    val w = size.width
    val h = size.height
    val u = 1.dp.toPx()

    // 顶藤：从门头左中起、沿上沿绕到右角、再沿右门梃爬下
    val stem = Path().apply {
        moveTo(w * 0.365f, h * 0.052f)
        cubicTo(w * 0.440f, h * 0.028f, w * 0.520f, h * 0.020f, w * 0.600f, h * 0.030f)
        cubicTo(w * 0.680f, h * 0.042f, w * 0.750f, h * 0.020f, w * 0.820f, h * 0.026f)
        cubicTo(w * 0.885f, h * 0.032f, w * 0.935f, h * 0.052f, w * 0.940f, h * 0.088f)
        cubicTo(w * 0.950f, h * 0.130f, w * 0.915f, h * 0.170f, w * 0.932f, h * 0.220f)
        cubicTo(w * 0.952f, h * 0.270f, w * 0.912f, h * 0.310f, w * 0.932f, h * 0.360f)
        cubicTo(w * 0.950f, h * 0.400f, w * 0.925f, h * 0.440f, w * 0.940f, h * 0.475f)
    }
    drawPath(stem, ink.ivyStroke.copy(alpha = 0.22f), style = Stroke(width = u * 3.6f))
    drawPath(stem, ink.ivyStroke, style = Stroke(width = u * 1.5f))
    drawPath(stem, ink.ivyVein, style = Stroke(width = u * 0.6f))

    // 右上垂进玻璃的那根细藤（参考图右上垂下的卷须）
    val hang = Path().apply {
        moveTo(w * 0.795f, h * 0.032f)
        cubicTo(w * 0.835f, h * 0.065f, w * 0.775f, h * 0.092f, w * 0.805f, h * 0.125f)
        cubicTo(w * 0.822f, h * 0.142f, w * 0.800f, h * 0.160f, w * 0.786f, h * 0.150f)
        cubicTo(w * 0.775f, h * 0.140f, w * 0.790f, h * 0.128f, w * 0.800f, h * 0.136f)
    }
    drawPath(hang, ink.ivyStroke.copy(alpha = 0.20f), style = Stroke(width = u * 2.8f))
    drawPath(hang, ink.ivyStroke, style = Stroke(width = u * 1.2f))
    drawPath(hang, ink.ivyVein, style = Stroke(width = u * 0.5f))

    // 卷须
    drawCurl(Offset(w * 0.405f, h * 0.040f), w * 0.032f, 1.25f, true, ink)
    drawCurl(Offset(w * 0.632f, h * 0.020f), w * 0.025f, 1.15f, false, ink)
    drawCurl(Offset(w * 0.892f, h * 0.098f), w * 0.028f, 1.20f, true, ink)
    drawCurl(Offset(w * 0.938f, h * 0.485f), w * 0.028f, 1.30f, false, ink)
    drawCurl(Offset(w * 0.520f, h * 0.036f), w * 0.022f, 1.10f, true, ink)

    // 五裂叶簇：上沿一簇 + 右门梃一路爬下
    val spots = listOf(
        LeafSpot(0.445f, 0.042f, 0.032f, -20f),
        LeafSpot(0.500f, 0.050f, 0.036f, -28f),
        LeafSpot(0.555f, 0.036f, 0.040f, 18f),
        LeafSpot(0.605f, 0.066f, 0.038f, 46f),
        LeafSpot(0.665f, 0.036f, 0.042f, 22f),
        LeafSpot(0.705f, 0.070f, 0.040f, 62f),
        LeafSpot(0.765f, 0.040f, 0.043f, 30f),
        LeafSpot(0.815f, 0.072f, 0.042f, 88f),
        LeafSpot(0.855f, 0.045f, 0.044f, 56f),
        LeafSpot(0.895f, 0.085f, 0.040f, 100f),
        LeafSpot(0.930f, 0.120f, 0.040f, 122f),
        LeafSpot(0.935f, 0.170f, 0.040f, 150f),
        LeafSpot(0.905f, 0.215f, 0.040f, 200f),
        LeafSpot(0.940f, 0.265f, 0.039f, 165f),
        LeafSpot(0.915f, 0.310f, 0.040f, 205f),
        LeafSpot(0.938f, 0.360f, 0.038f, 170f),
        LeafSpot(0.915f, 0.405f, 0.036f, 210f),
        LeafSpot(0.932f, 0.450f, 0.034f, 178f),
        LeafSpot(0.805f, 0.110f, 0.032f, 140f),
        LeafSpot(0.788f, 0.158f, 0.028f, 110f),
    )
    spots.forEach { spot ->
        drawDoorIvyLeaf(
            center = Offset(w * spot.fx, h * spot.fy),
            radius = w * spot.fr,
            rotationDeg = spot.deg,
            ink = ink,
        )
    }
}

private fun DrawScope.drawCurl(at: Offset, radius: Float, turns: Float, clockwise: Boolean, ink: DoorInk) {
    val curl = spiralPath(at, radius, turns, clockwise)
    drawPath(curl, ink.ivyStroke.copy(alpha = 0.22f), style = Stroke(width = 1.dp.toPx() * 2.2f))
    drawPath(curl, ink.ivyStroke, style = Stroke(width = 1.dp.toPx() * 1.0f))
}

private fun DrawScope.drawDoorIvyLeaf(
    center: Offset,
    radius: Float,
    rotationDeg: Float,
    ink: DoorInk,
) {
    val u = 1.dp.toPx()
    val r = radius
    val leaf = doorIvyLeafPath(center, r)
    val hub = Offset(center.x, center.y + r * 0.14f)
    val base = Offset(center.x, center.y + r * 0.56f)
    val stemEnd = Offset(center.x - r * 0.08f, center.y + r * 1.02f)
    val tips = listOf(
        Offset(center.x - r * 0.78f, center.y - r * 0.05f),
        Offset(center.x - r * 0.52f, center.y - r * 0.62f),
        Offset(center.x, center.y - r * 0.80f),
        Offset(center.x + r * 0.52f, center.y - r * 0.62f),
        Offset(center.x + r * 0.78f, center.y - r * 0.05f),
    )
    rotate(rotationDeg, pivot = center) {
        // 叶后淡影
        drawPath(leaf, ink.ivyStroke.copy(alpha = 0.16f), style = Stroke(width = u * 2.2f))
        // 叶面：主色 + 中心浅洗（叶脉周围亮一档）
        drawPath(leaf, ink.ivyFill)
        drawPath(doorIvyLeafPath(Offset(center.x - r * 0.05f, center.y - r * 0.06f), r * 0.64f), ink.ivyFillLight)
        // 五条叶脉从叶柄射向五个裂尖
        tips.forEach { tip ->
            drawLine(
                color = ink.ivyVein,
                start = hub,
                end = tip,
                strokeWidth = u * 0.55f,
                cap = StrokeCap.Round,
            )
        }
        drawLine(ink.ivyStroke, base, stemEnd, strokeWidth = u * 0.95f, cap = StrokeCap.Round)
        drawPath(leaf, ink.ivyStroke, style = Stroke(width = u * 0.9f))
    }
}

/** 五裂爬山虎叶的轮廓：尖裂片 + 裂间凹口，叶柄基在正下方。 */
private fun doorIvyLeafPath(center: Offset, radius: Float): Path {
    val r = radius
    val cx = center.x
    val cy = center.y
    val baseY = cy + r * 0.56f
    return Path().apply {
        moveTo(cx, baseY)
        // 左下裂片（尖）
        cubicTo(cx - r * 0.22f, baseY - r * 0.14f, cx - r * 0.86f, baseY - r * 0.22f, cx - r * 0.94f, baseY - r * 0.60f)
        // 下↔上裂片之间的凹口
        quadraticTo(cx - r * 0.62f, baseY - r * 0.66f, cx - r * 0.46f, baseY - r * 0.70f)
        // 左上裂片（尖）
        cubicTo(cx - r * 0.86f, baseY - r * 0.88f, cx - r * 0.80f, baseY - r * 1.30f, cx - r * 0.42f, baseY - r * 1.22f)
        quadraticTo(cx - r * 0.24f, baseY - r * 1.10f, cx - r * 0.16f, baseY - r * 1.02f)
        // 顶裂片
        quadraticTo(cx - r * 0.16f, baseY - r * 1.40f, cx, baseY - r * 1.34f)
        quadraticTo(cx + r * 0.16f, baseY - r * 1.40f, cx + r * 0.16f, baseY - r * 1.02f)
        // 右上裂片
        quadraticTo(cx + r * 0.24f, baseY - r * 1.10f, cx + r * 0.42f, baseY - r * 1.22f)
        cubicTo(cx + r * 0.80f, baseY - r * 1.30f, cx + r * 0.86f, baseY - r * 0.88f, cx + r * 0.46f, baseY - r * 0.70f)
        // 右下凹口与右下裂片
        quadraticTo(cx + r * 0.62f, baseY - r * 0.66f, cx + r * 0.94f, baseY - r * 0.60f)
        cubicTo(cx + r * 0.86f, baseY - r * 0.22f, cx + r * 0.22f, baseY - r * 0.14f, cx, baseY)
        close()
    }
}

private fun sinTurns(turns: Float): Float = Ease.shin(turns)

private fun cosTurns(turns: Float): Float = Ease.shin(turns + 0.25f)

/** 一根小卷须：从 [at] 起绕 [turns] 圈、半径逐渐收到 22%。 */
private fun spiralPath(at: Offset, radius: Float, turns: Float, clockwise: Boolean): Path {
    val steps = 20
    val sign = if (clockwise) 1f else -1f
    return Path().apply {
        for (i in 0..steps) {
            val p = i.toFloat() / steps.toFloat()
            val ang = sign * turns * p
            val rr = radius * (1f - 0.78f * p)
            val x = at.x + cosTurns(ang) * rr
            val y = at.y + sinTurns(ang) * rr
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
    }
}

private fun mixC(a: Float, b: Float, t: Float): Float = a + (b - a) * t

private fun grainPath(
    x0: Float,
    y0: Float,
    x1: Float,
    y1: Float,
    amp: Float,
    waves: Int,
): Path {
    val safe = if (waves < 1) 1 else waves
    return Path().apply {
        moveTo(x0, y0)
        for (i in 0 until safe) {
            val t1 = (i + 0.33f) / safe
            val t2 = (i + 0.67f) / safe
            val t3 = (i + 1f) / safe
            val dir = if (i % 2 == 0) 1f else -1f
            cubicTo(
                mixC(x0, x1, t1) + amp * dir,
                mixC(y0, y1, t1),
                mixC(x0, x1, t2) - amp * dir * 0.8f,
                mixC(y0, y1, t2),
                mixC(x0, x1, t3),
                mixC(y0, y1, t3),
            )
        }
    }
}

private fun DrawScope.drawGrainLine(
    color: Color,
    width: Float,
    x0: Float,
    y0: Float,
    x1: Float,
    y1: Float,
    amp: Float,
    waves: Int,
) {
    drawPath(grainPath(x0, y0, x1, y1, amp, waves), color, style = Stroke(width = width))
}

// =========================================================================
// 门牌（悬吊的深色黑板 + 木框）
// =========================================================================

/** 门中央吊挂的「拾光 / Menu」门牌背板：钉 + 双绳 + 木框 + 黑板 + 粉笔擦痕。 */
fun DrawScope.drawHangingPlaque(ink: DoorInk) {
    val w = size.width
    val h = size.height
    if (w <= 1f || h <= 1f) return
    val u = 1.dp.toPx()

    val boardL = w * 0.18f
    val boardR = w * 0.82f
    val boardT = h * 0.18f
    val boardB = h * 0.97f
    val nail = Offset(w * 0.50f, 4f * u)
    val eyeL = Offset(boardL + (boardR - boardL) * 0.14f, boardT + 5f * u)
    val eyeR = Offset(boardR - (boardR - boardL) * 0.14f, boardT + 5f * u)

    // 双绳（略像参考图那样从一枚圆钉向两角张开）
    drawLine(ink.shad, Offset(nail.x + u, nail.y + u), Offset(eyeL.x + u, eyeL.y + u), strokeWidth = u * 1.3f)
    drawLine(ink.shad, Offset(nail.x + u, nail.y + u), Offset(eyeR.x + u, eyeR.y + u), strokeWidth = u * 1.3f)
    drawLine(ink.chalk.copy(alpha = 0.70f), nail, eyeL, strokeWidth = u * 1.2f, cap = StrokeCap.Round)
    drawLine(ink.chalk.copy(alpha = 0.70f), nail, eyeR, strokeWidth = u * 1.2f, cap = StrokeCap.Round)
    // 圆钉
    drawCircle(ink.brassDark, radius = u * 2.4f, center = nail)
    drawCircle(ink.brass, radius = u * 1.9f, center = nail)
    drawCircle(ink.brassLight.copy(alpha = 0.8f), radius = u * 0.7f, center = Offset(nail.x - u * 0.5f, nail.y - u * 0.5f))

    // 木框落影
    drawRoundRect(
        color = ink.shad,
        topLeft = Offset(boardL + u * 1.5f, boardT + u * 2.2f),
        size = Size(boardR - boardL, boardB - boardT),
        cornerRadius = CornerRadius(4f * u),
    )
    // 木框
    drawRoundRect(
        color = ink.plackFrame,
        topLeft = Offset(boardL, boardT),
        size = Size(boardR - boardL, boardB - boardT),
        cornerRadius = CornerRadius(4f * u),
    )
    drawLine(ink.plackLight.copy(alpha = 0.55f), Offset(boardL + u * 4f, boardT + u * 1.6f), Offset(boardR - u * 4f, boardT + u * 1.6f), strokeWidth = u * 0.9f, cap = StrokeCap.Round)
    drawLine(ink.shad, Offset(boardL + u * 4f, boardB - u * 1.6f), Offset(boardR - u * 4f, boardB - u * 1.6f), strokeWidth = u * 0.9f, cap = StrokeCap.Round)

    // 黑板板面
    val frameT = 3.6f * u
    drawRoundRect(
        color = ink.board,
        topLeft = Offset(boardL + frameT, boardT + frameT),
        size = Size(boardR - boardL - frameT * 2f, boardB - boardT - frameT * 2f),
        cornerRadius = CornerRadius(2.6f * u),
    )
    drawRoundRect(
        color = ink.plackLight.copy(alpha = 0.32f),
        topLeft = Offset(boardL + frameT + u * 1.2f, boardT + frameT + u * 1.2f),
        size = Size(boardR - boardL - frameT * 2f - u * 2.4f, boardB - boardT - frameT * 2f - u * 2.4f),
        cornerRadius = CornerRadius(2.2f * u),
        style = Stroke(width = u * 0.7f),
    )

    // 粉笔擦痕（低对比的横向粉灰）
    val bw = boardR - boardL
    val bh = boardB - boardT
    drawLine(ink.chalk.copy(alpha = 0.06f), Offset(boardL + bw * 0.18f, boardT + bh * 0.26f), Offset(boardR - bw * 0.18f, boardT + bh * 0.28f), strokeWidth = u * 3.0f, cap = StrokeCap.Round)
    drawLine(ink.chalk.copy(alpha = 0.05f), Offset(boardL + bw * 0.22f, boardT + bh * 0.70f), Offset(boardR - bw * 0.20f, boardT + bh * 0.72f), strokeWidth = u * 2.6f, cap = StrokeCap.Round)
    drawLine(ink.chalk.copy(alpha = 0.04f), Offset(boardL + bw * 0.30f, boardT + bh * 0.86f), Offset(boardR - bw * 0.26f, boardT + bh * 0.87f), strokeWidth = u * 2.0f, cap = StrokeCap.Round)

    // 两角穿绳的小铜环
    drawCircle(ink.brass, radius = u * 1.3f, center = eyeL, style = Stroke(width = u * 0.8f))
    drawCircle(ink.brass, radius = u * 1.3f, center = eyeR, style = Stroke(width = u * 0.8f))
}

// =========================================================================
// 顶栏浅色：老式门铃（Hanging Bell）
// =========================================================================

/**
 * 浅色顶栏的门铃：右墙竖座 + 卷曲托架（上臂 + 下 S 撑）+ 吊环 + 钟形铃（带唇沿、装饰环、
 * 钟舌）+ 串珠拉绳 + 流苏。托架不动，[shakeDeg] 只转吊环以下（绕悬点，像真门铃）。
 */
fun DrawScope.drawHangingBell(
    bell: Color,
    bellLight: Color,
    bellDark: Color,
    iron: Color,
    ironLight: Color,
    ironDark: Color,
    shakeDeg: Float,
) {
    val w = size.width
    val h = size.height
    if (w <= 1f || h <= 1f) return
    val u = 1.dp.toPx()
    val armY = h * DAY_BELL_ARM_Y

    // ---- 右墙上的老铁座（竖牌，右侧带卷边）----
    val plateL = w * 0.820f
    val plateR = w * 0.935f
    val plateT = h * 0.160f
    val plateB = h * 0.720f
    val plate = Path().apply {
        moveTo(plateL + u * 0.9f, plateT)
        lineTo(plateR - u * 0.9f, plateT)
        quadraticTo(plateR, plateT, plateR, plateT + u * 0.9f)
        lineTo(plateR, plateT + (plateB - plateT) * 0.28f)
        quadraticTo(plateR + u * 1.6f, plateT + (plateB - plateT) * 0.38f, plateR, plateT + (plateB - plateT) * 0.50f)
        lineTo(plateR, plateB - u * 0.9f)
        quadraticTo(plateR, plateB, plateR - u * 0.9f, plateB)
        quadraticTo((plateL + plateR) / 2f, plateB - h * 0.035f, plateL + u * 0.9f, plateB)
        quadraticTo(plateL, plateB, plateL, plateB - u * 0.9f)
        lineTo(plateL, plateT + (plateB - plateT) * 0.50f)
        quadraticTo(plateL - u * 1.6f, plateT + (plateB - plateT) * 0.38f, plateL, plateT + (plateB - plateT) * 0.28f)
        lineTo(plateL, plateT + u * 0.9f)
        quadraticTo(plateL, plateT, plateL + u * 0.9f, plateT)
        close()
    }
    drawPath(plate, ironDark)
    drawPath(plate, iron)
    drawLine(ironLight.copy(alpha = 0.65f), Offset(plateL + u * 1.7f, plateT + h * 0.03f), Offset(plateL + u * 1.7f, plateB - h * 0.04f), strokeWidth = u * 0.8f, cap = StrokeCap.Round)
    val screwX = (plateL + plateR) / 2f
    drawCircle(ironDark, radius = u * 1.2f, center = Offset(screwX, plateT + (plateB - plateT) * 0.22f))
    drawCircle(ironLight.copy(alpha = 0.7f), radius = u * 0.5f, center = Offset(screwX - u * 0.3f, plateT + (plateB - plateT) * 0.22f - u * 0.3f))
    drawCircle(ironDark, radius = u * 1.2f, center = Offset(screwX, plateT + (plateB - plateT) * 0.78f))
    drawCircle(ironLight.copy(alpha = 0.7f), radius = u * 0.5f, center = Offset(screwX - u * 0.3f, plateT + (plateB - plateT) * 0.78f - u * 0.3f))

    // ---- 上臂：从墙座弯出，末端卷成小钩 ----
    val hangX = w * 0.430f
    val arm = Path().apply {
        moveTo(plateL + u * 0.2f, h * 0.34f)
        cubicTo(w * 0.77f, h * 0.17f, w * 0.66f, armY, w * 0.56f, armY)
        lineTo(hangX + u * 4.0f, armY)
        cubicTo(hangX + u * 1.5f, armY, hangX - u, armY - h * 0.03f, hangX + u * 0.4f, armY - h * 0.075f)
        cubicTo(hangX + u * 1.6f, armY - h * 0.11f, hangX + u * 3.6f, armY - h * 0.07f, hangX + u * 2.8f, armY - h * 0.035f)
    }
    drawPath(arm, ironDark, style = Stroke(width = u * 3.4f))
    drawPath(arm, iron, style = Stroke(width = u * 2.4f))
    drawPath(arm, ironLight.copy(alpha = 0.65f), style = Stroke(width = u * 0.8f))

    // ---- 下撑：一条 S 卷 ----
    val brace = Path().apply {
        moveTo(plateL + u * 0.4f, h * 0.56f)
        cubicTo(w * 0.740f, h * 0.54f, w * 0.600f, h * 0.42f, w * 0.530f, h * 0.34f)
        cubicTo(w * 0.500f, h * 0.31f, w * 0.480f, h * 0.33f, w * 0.510f, h * 0.35f)
        cubicTo(w * 0.530f, h * 0.365f, w * 0.550f, h * 0.35f, w * 0.545f, h * 0.335f)
    }
    drawPath(brace, ironDark, style = Stroke(width = u * 2.8f))
    drawPath(brace, iron, style = Stroke(width = u * 1.9f))
    drawPath(brace, ironLight.copy(alpha = 0.55f), style = Stroke(width = u * 0.65f))

    // 吊钩环
    val pivotY = armY + u * 0.8f
    drawCircle(iron, radius = u * 2.2f, center = Offset(hangX, armY + u * 0.6f), style = Stroke(width = u * 1.3f))
    drawCircle(ironLight.copy(alpha = 0.6f), radius = u * 2.2f, center = Offset(hangX - u * 0.2f, armY + u * 0.4f), style = Stroke(width = u * 0.55f))

    // ---- 吊环以下：绕悬点摇晃 ----
    rotate(shakeDeg, pivot = Offset(hangX, pivotY)) {
        val cx = hangX
        val crownY = h * 0.355f
        val skirtY = h * 0.635f
        val lipY = h * 0.672f
        val half = w * 0.155f
        val shoulder = w * 0.052f

        // 吊耳与钟顶钮
        drawLine(iron, Offset(cx, armY + u * 2.4f), Offset(cx, crownY - u * 1.2f), strokeWidth = u * 1.6f, cap = StrokeCap.Round)
        drawCircle(iron, radius = u * 1.5f, center = Offset(cx, crownY - u * 2.4f), style = Stroke(width = u * 1.0f))

        // 钟身
        val body = Path().apply {
            moveTo(cx - half, skirtY)
            cubicTo(cx - half * 0.82f, skirtY - h * 0.10f, cx - half * 0.64f, crownY + h * 0.035f, cx - shoulder, crownY)
            quadraticTo(cx, crownY - h * 0.022f, cx + shoulder, crownY)
            cubicTo(cx + half * 0.64f, crownY + h * 0.035f, cx + half * 0.82f, skirtY - h * 0.10f, cx + half, skirtY)
            lineTo(cx + half * 1.18f, lipY)
            quadraticTo(cx, lipY + h * 0.028f, cx - half * 1.18f, lipY)
            close()
        }
        drawPath(body, bellDark)
        drawPath(body, bell)

        // 左侧亮带 / 右侧暗带（不靠渐变也能看出黄铜的圆柱感）
        val glaze = Path().apply {
            moveTo(cx - half * 0.40f, crownY + h * 0.025f)
            cubicTo(cx - half * 0.58f, crownY + h * 0.100f, cx - half * 0.72f, skirtY - h * 0.080f, cx - half * 0.80f, skirtY - h * 0.015f)
            cubicTo(cx - half * 0.68f, skirtY - h * 0.045f, cx - half * 0.44f, crownY + h * 0.110f, cx - half * 0.24f, crownY + h * 0.040f)
            close()
        }
        drawPath(glaze, bellLight.copy(alpha = 0.52f))
        val shade = Path().apply {
            moveTo(cx + half * 0.42f, crownY + h * 0.040f)
            cubicTo(cx + half * 0.66f, crownY + h * 0.120f, cx + half * 0.82f, skirtY - h * 0.100f, cx + half * 0.90f, skirtY - h * 0.010f)
            cubicTo(cx + half * 0.72f, skirtY - h * 0.060f, cx + half * 0.52f, crownY + h * 0.130f, cx + half * 0.30f, crownY + h * 0.055f)
            close()
        }
        drawPath(shade, bellDark.copy(alpha = 0.42f))

        // 下摆沿：外翻的唇 + 底口暗影
        drawOval(bellDark, topLeft = Offset(cx - half * 1.12f, lipY - h * 0.020f), size = Size(half * 2.24f, h * 0.055f))
        drawOval(Color(0xFF2A2116).copy(alpha = 0.62f), topLeft = Offset(cx - half * 0.86f, lipY - h * 0.004f), size = Size(half * 1.72f, h * 0.032f))
        val lip = Path().apply {
            moveTo(cx - half * 1.18f, lipY)
            quadraticTo(cx, lipY + h * 0.032f, cx + half * 1.18f, lipY)
        }
        drawPath(lip, bellLight, style = Stroke(width = u * 1.1f))
        drawPath(lip, bellDark.copy(alpha = 0.65f), style = Stroke(width = u * 0.45f))

        // 钟身装饰环
        drawPath(
            Path().apply {
                moveTo(cx - shoulder * 0.95f, crownY + h * 0.028f)
                quadraticTo(cx, crownY + h * 0.052f, cx + shoulder * 0.95f, crownY + h * 0.028f)
            },
            bellDark.copy(alpha = 0.55f),
            style = Stroke(width = u * 0.75f),
        )
        drawPath(
            Path().apply {
                moveTo(cx - half * 0.62f, skirtY - h * 0.035f)
                quadraticTo(cx, skirtY - h * 0.015f, cx + half * 0.62f, skirtY - h * 0.035f)
            },
            bellDark.copy(alpha = 0.45f),
            style = Stroke(width = u * 0.7f),
        )

        // 钟顶小钮
        drawCircle(bellLight, radius = u * 1.5f, center = Offset(cx, crownY - u * 0.6f))

        // 钟舌 / 下坠球
        val claperY = lipY + h * 0.045f
        drawLine(bellDark, Offset(cx, lipY + h * 0.012f), Offset(cx, claperY), strokeWidth = u * 1.3f)
        drawCircle(bellDark, radius = u * 2.7f, center = Offset(cx, claperY))
        drawCircle(bell, radius = u * 2.2f, center = Offset(cx, claperY))
        drawCircle(bellLight.copy(alpha = 0.65f), radius = u * 0.8f, center = Offset(cx - u * 0.6f, claperY - u * 0.6f))

        // 拉绳：一串小铜珠
        val ropeTop = claperY + u * 2.6f
        val ropeBottom = h * 0.885f
        drawLine(bellDark, Offset(cx, ropeTop), Offset(cx, ropeBottom), strokeWidth = u * 1.0f, cap = StrokeCap.Round)
        for (i in 0 until 5) {
            val t = i.toFloat() / 4f
            val by = ropeTop + (ropeBottom - ropeTop) * t
            drawCircle(bellDark, radius = u * 1.25f, center = Offset(cx, by))
            drawCircle(bellLight, radius = u * 0.95f, center = Offset(cx, by))
            drawCircle(bellLight.copy(alpha = 0.5f), radius = u * 0.38f, center = Offset(cx - u * 0.28f, by - u * 0.28f))
        }

        // 流苏
        val tasselTop = h * 0.895f
        val tasselBott = h * 0.985f
        drawCircle(bellDark, radius = u * 1.9f, center = Offset(cx, tasselTop))
        drawCircle(bell, radius = u * 1.5f, center = Offset(cx, tasselTop))
        val tassel = Path().apply {
            moveTo(cx - u * 1.3f, tasselTop + u * 1.2f)
            cubicTo(cx - u * 2.6f, tasselTop + h * 0.040f, cx - u * 2.2f, tasselBott - h * 0.010f, cx, tasselBott)
            cubicTo(cx + u * 2.2f, tasselBott - h * 0.010f, cx + u * 2.6f, tasselTop + h * 0.040f, cx + u * 1.3f, tasselTop + u * 1.2f)
            close()
        }
        drawPath(tassel, bell)
        for (i in -1..1) {
            val dx = i * u * 1.1f
            drawLine(
                color = bellDark.copy(alpha = 0.55f),
                start = Offset(cx + dx * 0.5f, tasselTop + h * 0.025f),
                end = Offset(cx + dx * 1.5f, tasselBott - u * 0.4f),
                strokeWidth = u * 0.55f,
                cap = StrokeCap.Round,
            )
        }
    }
}

// =========================================================================
// 顶栏深色：西式壁灯（Door Lantern）——只呼吸，不摇晃
// =========================================================================

/**
 * 深色顶栏的西式壁灯：左墙托板 + 鹅颈卷臂 + 吊链/吊环 + 灯顶盖（西式灯帽）+ 上宽下窄的
 * 三格玻璃灯罩 + 底座弧托 + 尖坠。背后与罩内各一团暖黄径向光，[glaw] 只乘在暖光 alpha
 * 与半径上做呼吸（位置不动，所以没有 rotate / sway）。
 */
fun DrawScope.drawWallLantern(
    metal: Color,
    metalLight: Color,
    metalDark: Color,
    glow: Color,
    glowCore: Color,
    glaw: Float,
) {
    val w = size.width
    val h = size.height
    if (w <= 1f || h <= 1f) return
    val u = 1.dp.toPx()
    val strength = Ease.clamp01((glaw - 0.84f) / 0.28f)
    val bloom = 0.62f + 0.38f * strength
    val cx = w * NIGHT_LANTERN_CX
    val glassTop = h * 0.405f
    val glassBottom = h * 0.800f
    val glowCy = (glassTop + glassBottom) / 2f

    // ---- 背后的大暖光晕（呼吸只改 alpha/半径，不挪位置）----
    val haloR = w * 0.82f * (0.96f + 0.04f * strength)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                glow.copy(alpha = 0.42f * bloom),
                glow.copy(alpha = 0.15f * bloom),
                Color.Transparent,
            ),
            center = Offset(cx, glowCy),
            radius = haloR,
        ),
        radius = haloR,
        center = Offset(cx, glowCy),
    )

    // ---- 左墙托板（上下卷边的竖牌）----
    val plateL = w * 0.070f
    val plateR = w * 0.195f
    val plateT = h * 0.150f
    val plateB = h * 0.720f
    val plate = Path().apply {
        moveTo(plateL + u * 1.0f, plateT + h * 0.035f)
        quadraticTo((plateL + plateR) / 2f, plateT - h * 0.010f, plateR - u * 1.0f, plateT + h * 0.035f)
        lineTo(plateR - u * 0.5f, plateT + h * 0.130f)
        quadraticTo(plateR + u * 1.7f, plateT + h * 0.190f, plateR - u * 0.5f, plateT + h * 0.250f)
        lineTo(plateR - u * 0.8f, plateB - h * 0.080f)
        quadraticTo((plateL + plateR) / 2f, plateB - h * 0.030f, plateL + u * 1.0f, plateB - h * 0.080f)
        lineTo(plateL + u * 0.4f, plateT + h * 0.250f)
        quadraticTo(plateL - u * 1.4f, plateT + h * 0.190f, plateL + u * 0.4f, plateT + h * 0.130f)
        close()
    }
    drawPath(plate, metalDark)
    drawPath(plate, metal)
    drawLine(metalLight.copy(alpha = 0.60f), Offset(plateL + u * 2.0f, plateT + h * 0.055f), Offset(plateL + u * 2.0f, plateB - h * 0.11f), strokeWidth = u * 0.8f, cap = StrokeCap.Round)
    drawCircle(metalDark, radius = u * 1.2f, center = Offset((plateL + plateR) / 2f, plateT + h * 0.20f))
    drawCircle(metalDark, radius = u * 1.2f, center = Offset((plateL + plateR) / 2f, plateB - h * 0.17f))

    // ---- 鹅颈卷臂 ----
    val arm = Path().apply {
        moveTo(w * 0.145f, h * 0.330f)
        cubicTo(w * 0.120f, h * 0.160f, w * 0.235f, h * 0.045f, w * 0.380f, h * 0.070f)
        cubicTo(w * 0.475f, h * 0.086f, w * 0.565f, h * 0.105f, w * 0.575f, h * 0.200f)
        cubicTo(w * 0.580f, h * 0.255f, w * 0.535f, h * 0.275f, w * 0.510f, h * 0.245f)
        cubicTo(w * 0.495f, h * 0.225f, w * 0.520f, h * 0.195f, w * 0.542f, h * 0.220f)
    }
    drawPath(arm, metalDark, style = Stroke(width = u * 3.6f))
    drawPath(arm, metal, style = Stroke(width = u * 2.5f))
    drawPath(arm, metalLight.copy(alpha = 0.65f), style = Stroke(width = u * 0.8f))

    // 吊环与短链
    drawCircle(metal, radius = u * 2.0f, center = Offset(cx, h * 0.262f), style = Stroke(width = u * 1.2f))
    drawCircle(metalLight.copy(alpha = 0.55f), radius = u * 2.0f, center = Offset(cx - u * 0.2f, h * 0.262f - u * 0.2f), style = Stroke(width = u * 0.5f))
    drawLine(metal, Offset(cx, h * 0.245f), Offset(cx, h * 0.292f), strokeWidth = u * 1.5f, cap = StrokeCap.Round)

    // ---- 灯顶盖（西式灯帽）----
    val roafY = h * NIGHT_LANTERN_ROOF_Y
    val eaveY = h * 0.390f
    val eaveHalf = w * 0.170f
    drawCircle(metal, radius = u * 1.7f, center = Offset(cx, roafY - u * 1.6f))
    drawCircle(metalLight.copy(alpha = 0.5f), radius = u * 0.6f, center = Offset(cx - u * 0.5f, roafY - u * 2.1f))
    val capPath = Path().apply {
        moveTo(cx, roafY - u * 0.6f)
        cubicTo(cx + w * 0.045f, roafY + u * 1.5f, cx + w * 0.075f, roafY + (eaveY - roafY) * 0.55f, cx + w * 0.085f, eaveY - u * 2.2f)
        quadraticTo(cx + w * 0.145f, eaveY - u * 1.2f, cx + eaveHalf, eaveY)
        lineTo(cx + eaveHalf - u * 1.0f, eaveY + u * 1.8f)
        quadraticTo(cx, eaveY + u * 2.8f, cx - eaveHalf + u * 1.0f, eaveY + u * 1.8f)
        lineTo(cx - eaveHalf, eaveY)
        quadraticTo(cx - w * 0.145f, eaveY - u * 1.2f, cx - w * 0.085f, eaveY - u * 2.2f)
        cubicTo(cx - w * 0.075f, roafY + (eaveY - roafY) * 0.55f, cx - w * 0.045f, roafY + u * 1.5f, cx, roafY - u * 0.6f)
        close()
    }
    drawPath(capPath, metalDark)
    drawPath(capPath, metal)
    drawLine(metalLight.copy(alpha = 0.55f), Offset(cx - w * 0.035f, roafY + u * 2.4f), Offset(cx - w * 0.085f, eaveY - u * 2.6f), strokeWidth = u * 0.8f, cap = StrokeCap.Round)
    drawLine(metalLight.copy(alpha = 0.40f), Offset(cx + w * 0.035f, roafY + u * 2.4f), Offset(cx + w * 0.085f, eaveY - u * 2.6f), strokeWidth = u * 0.7f, cap = StrokeCap.Round)
    drawPath(
        Path().apply {
            moveTo(cx - eaveHalf + u * 1.4f, eaveY + u * 0.9f)
            quadraticTo(cx, eaveY + u * 2.2f, cx + eaveHalf - u * 1.4f, eaveY + u * 0.9f)
        },
        metalLight.copy(alpha = 0.65f),
        style = Stroke(width = u * 0.9f),
    )

    // ---- 玻璃灯罩：上宽下窄的三格（中格最亮）----
    val gTop = eaveY + u * 2.4f
    val gBot = glassBottom
    val gTopHalf = eaveHalf * 0.74f
    val gBotHalf = eaveHalf * 0.54f
    val glass = Path().apply {
        moveTo(cx - gTopHalf, gTop)
        lineTo(cx + gTopHalf, gTop)
        lineTo(cx + gBotHalf, gBot)
        lineTo(cx - gBotHalf, gBot)
        close()
    }
    drawPath(glass, glow.copy(alpha = 0.20f * bloom))
    val midTopHalf = gTopHalf * 0.36f
    val midBotHalf = gBotHalf * 0.36f
    val leftPane = Path().apply {
        moveTo(cx - gTopHalf + u * 0.8f, gTop + u * 0.9f)
        lineTo(cx - midTopHalf - u * 0.4f, gTop + u * 0.9f)
        lineTo(cx - midBotHalf - u * 0.4f, gBot - u * 0.9f)
        lineTo(cx - gBotHalf + u * 0.8f, gBot - u * 0.9f)
        close()
    }
    val rightPane = Path().apply {
        moveTo(cx + midTopHalf + u * 0.4f, gTop + u * 0.9f)
        lineTo(cx + gTopHalf - u * 0.8f, gTop + u * 0.9f)
        lineTo(cx + gBotHalf - u * 0.8f, gBot - u * 0.9f)
        lineTo(cx + midBotHalf + u * 0.4f, gBot - u * 0.9f)
        close()
    }
    val midPane = Path().apply {
        moveTo(cx - midTopHalf, gTop + u * 0.9f)
        lineTo(cx + midTopHalf, gTop + u * 0.9f)
        lineTo(cx + midBotHalf, gBot - u * 0.9f)
        lineTo(cx - midBotHalf, gBot - u * 0.9f)
        close()
    }
    drawPath(leftPane, glow.copy(alpha = 0.40f * bloom))
    drawPath(rightPane, glow.copy(alpha = 0.40f * bloom))
    drawPath(midPane, glow.copy(alpha = 0.56f * bloom))
    // 罩内暖光核 + 一小条灯芯亮线
    val paneRad = gBotHalf * 1.04f
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                glowCore.copy(alpha = 0.78f * bloom),
                glow.copy(alpha = 0.40f * bloom),
                Color.Transparent,
            ),
            center = Offset(cx, gTop + (gBot - gTop) * 0.50f),
            radius = paneRad,
        ),
        radius = paneRad,
        center = Offset(cx, gTop + (gBot - gTop) * 0.50f),
    )
    drawLine(
        color = glowCore.copy(alpha = 0.55f * bloom),
        start = Offset(cx, gTop + (gBot - gTop) * 0.30f),
        end = Offset(cx + u * 0.6f, gTop + (gBot - gTop) * 0.62f),
        strokeWidth = u * 1.1f,
        cap = StrokeCap.Round,
    )

    // 灯罩框与竖棂（画在暖光之上）
    drawPath(glass, metalDark, style = Stroke(width = u * 1.7f))
    drawPath(glass, metalLight.copy(alpha = 0.45f), style = Stroke(width = u * 0.8f))
    val barL = Path().apply {
        moveTo(cx - midTopHalf, gTop)
        lineTo(cx - midBotHalf, gBot)
    }
    val barR = Path().apply {
        moveTo(cx + midTopHalf, gTop)
        lineTo(cx + midBotHalf, gBot)
    }
    listOf(barL, barR).forEach { bar ->
        drawPath(bar, metalDark, style = Stroke(width = u * 1.5f))
        drawPath(bar, metal, style = Stroke(width = u * 0.9f))
    }
    drawLine(metalDark, Offset(cx - gTopHalf, gTop), Offset(cx + gTopHalf, gTop), strokeWidth = u * 1.8f, cap = StrokeCap.Round)
    drawLine(metal, Offset(cx - gTopHalf + u, gTop), Offset(cx + gTopHalf - u, gTop), strokeWidth = u * 1.0f, cap = StrokeCap.Round)

    // ---- 下座：横档 + 弧形底座 + 尖坠 ----
    drawLine(metalDark, Offset(cx - gBotHalf - u * 1.4f, gBot), Offset(cx + gBotHalf + u * 1.4f, gBot), strokeWidth = u * 2.0f, cap = StrokeCap.Round)
    drawLine(metal, Offset(cx - gBotHalf - u * 1.0f, gBot - u * 0.3f), Offset(cx + gBotHalf + u * 1.0f, gBot - u * 0.3f), strokeWidth = u * 1.0f, cap = StrokeCap.Round)
    val base = Path().apply {
        moveTo(cx - gBotHalf * 0.95f, gBot + u * 1.0f)
        quadraticTo(cx - gBotHalf * 0.55f, gBot + h * 0.055f, cx, gBot + h * 0.060f)
        quadraticTo(cx + gBotHalf * 0.55f, gBot + h * 0.055f, cx + gBotHalf * 0.95f, gBot + u * 1.0f)
        close()
    }
    drawPath(base, metalDark)
    drawPath(
        Path().apply {
            moveTo(cx - gBotHalf * 0.7f, gBot + u * 2.2f)
            quadraticTo(cx, gBot + h * 0.050f, cx + gBotHalf * 0.7f, gBot + u * 2.2f)
        },
        metal,
        style = Stroke(width = u * 1.6f),
    )
    val finY = gBot + h * 0.060f
    drawLine(metalDark, Offset(cx, finY), Offset(cx, h * 0.955f), strokeWidth = u * 1.2f)
    drawCircle(metal, radius = u * 2.0f, center = Offset(cx, finY + u * 1.4f))
    drawCircle(metalLight.copy(alpha = 0.55f), radius = u * 0.7f, center = Offset(cx - u * 0.6f, finY + u * 0.8f))
    val drop = Path().apply {
        moveTo(cx, finY + h * 0.028f)
        quadraticTo(cx + u * 2.4f, finY + h * 0.035f, cx, h * 0.985f)
        quadraticTo(cx - u * 2.4f, finY + h * 0.035f, cx, finY + h * 0.028f)
        close()
    }
    drawPath(drop, metal)
    drawPath(drop, metalLight.copy(alpha = 0.5f), style = Stroke(width = u * 0.6f))
}
