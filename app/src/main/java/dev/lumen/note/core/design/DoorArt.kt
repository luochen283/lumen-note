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
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.lumen.note.ui.theme.ShiguangColors
import kotlin.math.roundToInt

/**
 * 门 / 门铃 / 西式壁灯的绘制（按参考元素表做的视觉还原）。
 *
 * 用户真机反馈：*「接下来这个就是设计问题。你按照示意图建模吧，也别考虑简化不简化了，
 * 按照你最大的努力去还原一下。」*  所以这里不省路径：旧式木框 + 3×4 玻璃格门（下木裙板、
 * 左侧黄铜把手、右侧合页）、右上的爬山虎藤蔓（顶藤 + 沿右边爬下 + 卷须 + 五裂叶簇 + 叶柄）、
 * 直接贴在门上的小黑板门牌；顶栏则按参考图拆成浅色「老式门铃」与深色「西式壁灯」。
 *
 * P13（用户 1.3.0 真机反馈）视觉修正：
 * - 门牌改小、去吊绳挂钉、直接贴门（[drawHangingPlaque] 仍是门牌底板入口，签名保留）；
 * - 左门梃的把手重画成盾形背板 + 圆轴座 + 水平黄铜杠杆（[drawDoorHandle]）；
 * - 深色玻璃去掉每格一个圆光斑，改成整块玻璃的连续暖光渐变（[drawConservatoryDoor]）；
 * - 门铃的 S 撑缩回墙板侧、不再穿铃身；钟舌上端藏进铃口、坠球退到唇沿下方（[drawHangingBell]）；
 * - 壁灯加圆座衔接墙板与鹅颈、光晕收进画布内（[drawWallLantern]）。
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

/**
 * P14：下裙板内凹板的阴影 alpha（旧版是 `ink.shad` 原样 0.42 的实心深块 → 像大黑板）。
 * 降到 0.16 后是「比门木色略深一点的凹板」，不再是一块黑板。`P14LayerTest` 守住这条。
 *
 * P17 · F1（12-28）起这块「整块凹板填色」不再使用（改成一圈 AO 渐变带）；常量保留，
 * 以免 P14LayerTest 的回归口径消失。
 */
internal const val DOOR_LOWER_PANEL_SHADE_ALPHA: Float = 0.16f

/** P17 · F1：门板底部台阶级数（验收判据：深浅两套主题下都能数出 6 级，且没有贯通竖线）。 */
const val DOOR_BOTTOM_STEP_COUNT: Int = 6

/**
 * P17 · F1：6 级台阶之间 5 个间距的递减权重（1.0 / 0.9 / 0.8 / 0.7 / 0.6）。
 * 越靠下越密，读成「一层层压下去的板」，而不是四条等距横线。
 */
val DOOR_BOTTOM_STEP_WEIGHTS: List<Float> = listOf(1.0f, 0.9f, 0.8f, 0.7f, 0.6f)

/**
 * P14：浅色门铃左右镜像后，小鸟在横臂上的停点（w 的比例，鸟贴图左缘的锚）。
 *
 * 镜像前是 0.660（横臂水平段靠墙一端外侧）；`drawHangingBell` 整段 `scale(-1,1)` 后
 * 原点对到 `w - 0.660w = 0.340w`。停点公式仍是 `w * 该值 - dstW / 2`，与旧版同形。
 */
const val DAY_BELL_PERCH_X: Float = 0.34f

/** 深色壁灯的灯顶高度（h 的比例），乌鸦停点也跟着它算。 */
val NIGHT_LANTERN_ROOF_Y: Float = 0.30f

/** 深色壁灯的灯罩中心（w 的比例）。 */
val NIGHT_LANTERN_CX: Float = 0.545f

/**
 * 门的调色板。全部字段都是可以直接 draw 的 Color（需要透明度已经乘好）。
 *
 * P13 起是 `data class`：`GlassDoorMenu` 用 `remember(ink)` 把同色的门背景 modifier 留住，
 * 这样重组（抽屉动画、滚动）不会反复重烘位图；深/浅主题的色板按值不同，切主题时才会重烘。
 */
data class DoorInk(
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
 * 用 `drawWithCache`（P13 起 PaperGrain 已改 Modifier.Node，不再是同一套写法）；
 * [ink] 由调用方在可组合上下文里算好，调用方用 `remember(ink)` 稳定这个 modifier，
 * 避免每次重组都新建 lambda 从而重烘缓存。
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

    // ---- 木框线脚 ----
    // P17 · F1（12-28 用户反馈「竖线需要去掉」）：门梃上的贯通竖线（左门梃内缘一直
    // 划到 panelB、右门梃的 1.1u 竖线、左右四条贯通木纹）全部撤掉——它们把门竖着切成几条。
    // 只留玻璃内缘两条短竖线（上端不在木框上，只在玻璃边上）：
    drawLine(ink.shad, Offset(stileL - u * 0.8f, glassT - h * 0.015f), Offset(stileL - u * 0.8f, glassB + u * 1.2f), strokeWidth = u * 1.1f)
    drawLine(ink.hl.copy(alpha = 0.55f), Offset(stileR + u * 1.4f, glassT + h * 0.010f), Offset(stileR + u * 1.4f, glassB - h * 0.010f), strokeWidth = u * 1.1f, cap = StrokeCap.Round)
    // 下横档上下的收口线；底部 4 条等距横线已由 P17 · F1 的 6 级台阶取代（在裙板填充之后画，避免被木色盖掉）。
    drawLine(ink.shad, Offset(stileL - u, panelT - u * 0.6f), Offset(stileR + u, panelT - u * 0.6f), strokeWidth = u * 1.2f)

    // ---- 木纹：门头两条横纹（门梃竖纹随贯通竖线一起撤掉）----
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

    if (ink.dark) {
        // P13：夜间玻璃不再是「每格一个圆光斑」（真机反馈：三个圆不真实），改成一整片连续暖光：
        // 1) 纵向上淡—中暖—下收的整块渐变；2) 横向中段一条很宽的柔光带。都在窗棂下面铺，
        // 光不会在每格里被切成独立的圆。
        drawRoundRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    ink.paneGlow.copy(alpha = 0f),
                    ink.paneGlow.copy(alpha = 0.12f),
                    ink.paneGlowCore.copy(alpha = 0.18f),
                    ink.paneGlow.copy(alpha = 0.12f),
                    ink.paneGlow.copy(alpha = 0f),
                ),
                startY = glassT,
                endY = glassB,
            ),
            topLeft = Offset(stileL, glassT),
            size = Size(glassW, glassH),
            cornerRadius = CornerRadius(2f * u),
        )
        drawRoundRect(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    ink.paneGlow.copy(alpha = 0f),
                    ink.paneGlow.copy(alpha = 0.04f),
                    ink.paneGlowCore.copy(alpha = 0.12f),
                    ink.paneGlow.copy(alpha = 0.04f),
                    ink.paneGlow.copy(alpha = 0f),
                ),
                startX = stileL,
                endX = stileR,
            ),
            topLeft = Offset(stileL, glassT),
            size = Size(glassW, glassH),
            cornerRadius = CornerRadius(2f * u),
        )
    }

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
        for (r in 0 until 4) {
            val py0 = rowBounds[r]
            val py1 = rowBounds[r + 1]
            if (!ink.dark) {
                // 浅色玻璃的斜向薄高光（在窗格内，不越界）；P13 收一点，别像贴上去的亮条。
                drawLine(
                    color = ink.shine.copy(alpha = 0.22f),
                    start = Offset(px0 + colW * 0.20f, py1 - (py1 - py0) * 0.24f),
                    end = Offset(px0 + colW * 0.70f, py0 + (py1 - py0) * 0.24f),
                    strokeWidth = 1.7f * u,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = ink.shine.copy(alpha = 0.08f),
                    start = Offset(px0 + colW * 0.46f, py1 - (py1 - py0) * 0.30f),
                    end = Offset(px0 + colW * 0.82f, py0 + (py1 - py0) * 0.30f),
                    strokeWidth = u * 0.9f,
                    cap = StrokeCap.Round,
                )
            } else {
                // P13：每格改为铺满整格的竖向渐变（上淡、中暖、下收），不再从圆心向外亮成光斑。
                val rowTone = when (r) {
                    0 -> 0.62f
                    1 -> 1f
                    2 -> 1f
                    else -> 0.82f
                }
                val colTone = if (c == 1) 1f else 0.82f
                val tone = rowTone * colTone
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            ink.paneGlowCore.copy(alpha = 0.02f * tone),
                            ink.paneGlowCore.copy(alpha = 0.12f * tone),
                            ink.paneGlow.copy(alpha = 0.08f * tone),
                            ink.paneGlow.copy(alpha = 0.02f * tone),
                        ),
                        startY = py0,
                        endY = py1,
                    ),
                    topLeft = Offset(px0, py0),
                    size = Size(colW, py1 - py0),
                    cornerRadius = CornerRadius(1f * u),
                )
            }
            // 窗棂周边压暗：让每格玻璃像嵌在木棂里，而不是悬空的色块。
            val inset = u * 0.7f
            drawRoundRect(
                color = ink.seam.copy(alpha = if (ink.dark) 0.30f else 0.16f),
                topLeft = Offset(px0 + inset, py0 + inset),
                size = Size(
                    (colW - inset * 2f).coerceAtLeast(0.5f),
                    (py1 - py0 - inset * 2f).coerceAtLeast(0.5f),
                ),
                cornerRadius = CornerRadius(1.2f * u),
                style = Stroke(width = u * 1.6f),
            )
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
    // P14（1.3.0 真机反馈「未完全去除下方小黑板」）：内凹板原来是 ink.shad 的深色实心块，
    // 在深色主题下读起来就是一块大黑板。这里改成与门同木色、只压 16% 的阴影，并压淡
    // 横木纹——它就是普通的下裙板，不是黑板。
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

    // P17 · F1（12-28 用户反馈「门板底部纵深要用更精细的方式」）：
    // 记分板式的大凹板 + 描边 + 四条斜角线脚全部撤掉（它们把面板切成一圈生硬的方框），
    // 改成「整块木面上用柔和的 AO 渐变压出一块凹进去的窗」，再做 6 级台阶。
    // 所有明暗都是**渐变带**，不再有框线 / 贯通竖线。
    val aoTop = (6.0f * u).coerceAtMost((pB - pT) * 0.25f)
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(ink.shad.copy(alpha = 0.12f), ink.shad.copy(alpha = 0f)),
            startY = pT,
            endY = pT + aoTop,
        ),
        topLeft = Offset(pL, pT),
        size = Size(pR - pL, aoTop),
    )
    val aoSide = 6.0f * u
    drawRect(
        brush = Brush.horizontalGradient(
            colors = listOf(ink.shad.copy(alpha = 0.09f), ink.shad.copy(alpha = 0f)),
            startX = pL,
            endX = pL + aoSide,
        ),
        topLeft = Offset(pL, pT),
        size = Size(aoSide, pB - pT),
    )
    drawRect(
        brush = Brush.horizontalGradient(
            colors = listOf(ink.hl.copy(alpha = 0f), ink.hl.copy(alpha = 0.06f)),
            startX = pR - aoSide,
            endX = pR,
        ),
        topLeft = Offset(pR - aoSide, pT),
        size = Size(aoSide, pB - pT),
    )
    // 木纹只在台阶上方那块平场里（v18 原型：0.30 / 0.62 是相对「台阶顶以上」那段，不是整块面板）——
    // 之前按整块面板算，两条木纹会横着穿过台阶，被台阶的亮鼻线切成几截怪弧线。
    val stepField = (pB - pT) * (1f - 0.58f)
    drawGrainLine(ink.grain, u * 0.85f, pL + u * 6f, pT + stepField * 0.30f, pR - u * 6f, pT + stepField * 0.32f, u * 1.0f, 4)
    drawGrainLine(ink.grain, u * 0.85f, pL + u * 8f, pT + stepField * 0.62f, pR - u * 8f, pT + stepField * 0.64f, u * 1.0f, 4)

    // P17 · F1：门板底部纵深——6 级台阶（间距按 1.0 / 0.9 / 0.8 / 0.7 / 0.6 递减）。
    // 台阶只占面板下面 58%（v18 原型 step_fill=0.58；上面 42% 是平场 + AO）。
    drawDoorBottomSteps(ink, pL, pR, pB - (pB - pT) * 0.58f, pB, u)

    // ---- 左侧黄铜把手（参考图：把手在左、合页在右）：底板 + 锁孔 + 弯柄 ----
    drawDoorHandle(ink, w, h, u)

    // ---- 右侧合页（上下两枚，黄铜）----
    drawDoorHinge(ink, (stileR + outerR) / 2f, h * 0.21f, h * 0.038f, u)
    drawDoorHinge(ink, (stileR + outerR) / 2f, h * 0.845f, h * 0.038f, u)

    // ---- 右上的爬山虎藤蔓（顶藤 + 沿右门梃爬下 + 卷须 + 五裂叶簇）----
    drawDoorIvy(ink)
}

/**
 * P17 · F1：把门板底部 [top]..[bottom] 划成 6 级台阶的 (起点, 高度)。
 *
 * 前 5 级的高度按 [DOOR_BOTTOM_STEP_WEIGHTS]（1.0 → 0.6）递减；第 6 级取与最下一级
 * 相同的 0.6，作为底缘收口。提成纯函数是为了让 `P17LayerTest` 能直接验证「6 级且越往下越密」。
 */
internal fun doorBottomStepBands(top: Float, bottom: Float): List<Pair<Float, Float>> {
    if (bottom <= top) return emptyList()
    val gaps = DOOR_BOTTOM_STEP_WEIGHTS
    val bandWeights = gaps + gaps.last()
    val unit = (bottom - top) / bandWeights.sum()
    var y = top
    return bandWeights.map { weight ->
        val h = unit * weight
        val band = y to h
        y += h
        band
    }
}

/**
 * P17 · F1：门板底部的 6 级台阶（12-28 用户反馈后的 v18 定稿，见 `P17-plan/door-bottom.html`）。
 *
 * 每级的结构（自上而下）：
 * 1. 一条亮「鼻线」（台阶前缘，1.2u 的亮线）；
 * 2. 鼻线下面 3dp 的**紧贴阴影**（从重到无的竖向渐变）；
 * 3. 剩下的立面用很轻的竖向渐变（越往下越深）。
 * 全部是填充/渐变，没有硬边隔线；明暗随主题取（深色下亮暗都收）。
 */
private fun DrawScope.drawDoorBottomSteps(
    ink: DoorInk,
    left: Float,
    right: Float,
    top: Float,
    bottom: Float,
    u: Float,
) {
    val bands = doorBottomStepBands(top, bottom)
    if (bands.isEmpty() || right <= left) return
    val width = right - left
    val lipAlpha = if (ink.dark) 0.20f else 0.36f
    val underLipAlpha = if (ink.dark) 0.30f else 0.22f
    val riserAlpha = if (ink.dark) 0.20f else 0.11f
    val underLip = 3.0f * u
    bands.forEach { (bandTop, bandH) ->
        val treadH = bandH * 0.30f
        val riserH = bandH - treadH
        // 1) 台阶前缘的亮鼻线
        drawLine(
            color = ink.hl.copy(alpha = lipAlpha),
            start = Offset(left, bandTop),
            end = Offset(right, bandTop),
            strokeWidth = u * 1.2f,
        )
        // 2) 鼻线正下方的紧贴阴影
        val shadowH = underLip.coerceAtMost(riserH)
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(ink.shad.copy(alpha = underLipAlpha), ink.shad.copy(alpha = 0f)),
                startY = bandTop + treadH,
                endY = bandTop + treadH + shadowH,
            ),
            topLeft = Offset(left, bandTop + treadH),
            size = Size(width, shadowH),
        )
        // 3) 立面渐渐压暗到最后
        val rest = riserH - shadowH
        if (rest > 0.5f) {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(ink.shad.copy(alpha = 0f), ink.shad.copy(alpha = riserAlpha)),
                    startY = bandTop + treadH + shadowH,
                    endY = bandTop + bandH,
                ),
                topLeft = Offset(left, bandTop + treadH + shadowH),
                size = Size(width, rest),
            )
        }
    }
    // 台阶块的下沿再压一小条落影
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(ink.shad.copy(alpha = 0.16f), ink.shad.copy(alpha = 0f)),
            startY = bottom,
            endY = bottom + 4f * u,
        ),
        topLeft = Offset(left, bottom),
        size = Size(width, 4f * u),
    )
}

private fun DrawScope.drawDoorHandle(ink: DoorInk, w: Float, h: Float, u: Float) {
    // P13（参考 1d/e7）：左门梃中段的老式黄铜杠杆把手。
    // 半屏抽屉是「窄而高」的（h 远大于 w），旧版按 h 取板高，背板被拉成一根长黄条；
    // 现在板宽/板高/杠杆都以 dp 为主、随门宽小幅缩放，并限制在门梃和入口黑板之间。
    val cy = h * 0.505f
    val cx = w * 0.080f
    val stileL = w * 0.125f
    val plateW = (w * 0.072f).coerceIn(14.dp.toPx(), 20.dp.toPx())
    val plateH = (plateW * 3.4f).coerceAtMost(58.dp.toPx())
    val halfW = plateW / 2f
    val top = cy - plateH * 0.52f
    val bottom = top + plateH
    val pivot = Offset(cx, top + plateH * 0.38f)
    // 杠杆伸到门梃与玻璃交界外一点点（约 12dp）就停：入口黑板左缘恒在
    // 0.14 倍内容宽 + 18dp（≈ 0.14W + 13dp），这里 tip = stileL + 12dp 始终留在它左侧。
    val tipX = maxOf(stileL + 12.dp.toPx(), cx + plateW * 1.2f)
    val reach = tipX - cx

    // 背板落影（贴在门上的厚黄铜片）
    drawPath(
        doorHandlePlatePath(cx + u * 1.2f, top + u * 2.0f, bottom + u * 2.0f, halfW),
        ink.shad,
    )
    // 外沿暗边 + 内面竖向黄铜渐变（盾形背板，不是竖条）
    drawPath(doorHandlePlatePath(cx, top, bottom, halfW), ink.brassDark)
    drawPath(
        path = doorHandlePlatePath(cx, top + u * 1.5f, bottom - u * 1.7f, halfW - u * 1.25f),
        brush = Brush.verticalGradient(
            colors = listOf(
                ink.brassLight.copy(alpha = 0.95f),
                ink.brass,
                ink.brass.copy(alpha = 0.90f),
                ink.brassDark.copy(alpha = 0.92f),
            ),
            startY = top,
            endY = bottom,
        ),
    )
    // 左缘高光 / 右缘压暗：薄薄勾出背板的圆角
    drawLine(
        color = ink.brassLight.copy(alpha = 0.60f),
        start = Offset(cx - halfW * 0.62f, top + plateH * 0.24f),
        end = Offset(cx - halfW * 0.62f, bottom - plateH * 0.26f),
        strokeWidth = u * 0.9f,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = ink.brassDark.copy(alpha = 0.55f),
        start = Offset(cx + halfW * 0.66f, top + plateH * 0.24f),
        end = Offset(cx + halfW * 0.66f, bottom - plateH * 0.26f),
        strokeWidth = u * 0.8f,
        cap = StrokeCap.Round,
    )

    // 锁孔：圆孔 + 向下的小槽（在轴座下方，不在背板正中）
    val keyY = top + plateH * 0.72f
    drawCircle(ink.brassDark.copy(alpha = 0.92f), radius = u * 1.7f, center = Offset(cx, keyY))
    val keySlot = Path().apply {
        moveTo(cx - u * 0.72f, keyY + u * 0.4f)
        lineTo(cx - u * 0.92f, keyY + u * 4.4f)
        quadraticTo(cx, keyY + u * 5.2f, cx + u * 0.92f, keyY + u * 4.4f)
        lineTo(cx + u * 0.72f, keyY + u * 0.4f)
        close()
    }
    drawPath(keySlot, ink.brassDark.copy(alpha = 0.92f))
    drawCircle(
        ink.brassLight.copy(alpha = 0.30f),
        radius = u * 0.45f,
        center = Offset(cx - u * 0.5f, keyY - u * 0.5f),
    )

    // 水平杠杆：从轴座向右、微微上挑再落下，圆头收尾（旧版是个向上弯的钩子）。
    val leverW = plateW * 0.36f
    val lever = Path().apply {
        moveTo(cx, pivot.y)
        cubicTo(
            cx + reach * 0.36f, pivot.y - plateH * 0.070f,
            cx + reach * 0.72f, pivot.y - plateH * 0.040f,
            tipX, pivot.y + plateH * 0.040f,
        )
    }
    // 杠杆在背板/门上的落影
    val leverShadow = Path().apply {
        moveTo(cx + u * 1.2f, pivot.y + u * 2.2f)
        cubicTo(
            cx + reach * 0.36f + u * 1.2f, pivot.y - plateH * 0.070f + u * 2.2f,
            cx + reach * 0.72f + u * 1.2f, pivot.y - plateH * 0.040f + u * 2.2f,
            tipX + u * 1.2f, pivot.y + plateH * 0.040f + u * 2.2f,
        )
    }
    drawPath(
        leverShadow,
        ink.shad,
        style = Stroke(width = leverW + u * 2.2f, cap = StrokeCap.Round),
    )
    drawPath(
        lever,
        ink.brassDark,
        style = Stroke(width = leverW + u * 1.8f, cap = StrokeCap.Round),
    )
    drawPath(
        path = lever,
        brush = Brush.verticalGradient(
            colors = listOf(ink.brassLight, ink.brass, ink.brassDark.copy(alpha = 0.92f)),
            startY = pivot.y - plateH * 0.12f,
            endY = pivot.y + plateH * 0.12f,
        ),
        style = Stroke(width = leverW, cap = StrokeCap.Round),
    )
    // 杠杆上缘高光 + 圆头的小亮点
    drawLine(
        color = ink.brassLight.copy(alpha = 0.55f),
        start = Offset(cx + reach * 0.24f, pivot.y - leverW * 0.28f),
        end = Offset(cx + reach * 0.78f, pivot.y - plateH * 0.005f - leverW * 0.28f),
        strokeWidth = u * 0.75f,
        cap = StrokeCap.Round,
    )
    val tip = Offset(tipX, pivot.y + plateH * 0.040f)
    drawCircle(
        ink.brassLight.copy(alpha = 0.55f),
        radius = leverW * 0.20f,
        center = Offset(tip.x - leverW * 0.18f, tip.y - leverW * 0.18f),
    )

    // 圆轴座（压住杠杆根部，黄铜圆盘 + 中心螺丝帽）
    val roseR = plateW * 0.30f
    drawCircle(ink.brassDark, radius = roseR + u * 1.1f, center = pivot)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(ink.brassLight, ink.brass, ink.brassDark.copy(alpha = 0.95f)),
            center = Offset(pivot.x - roseR * 0.35f, pivot.y - roseR * 0.35f),
            radius = roseR * 1.8f,
        ),
        radius = roseR,
        center = pivot,
    )
    drawCircle(
        ink.brassLight.copy(alpha = 0.65f),
        radius = roseR * 0.28f,
        center = Offset(pivot.x - roseR * 0.36f, pivot.y - roseR * 0.36f),
    )
    drawCircle(ink.brassDark.copy(alpha = 0.80f), radius = u * 0.75f, center = pivot)
    drawCircle(
        ink.brassLight.copy(alpha = 0.55f),
        radius = u * 0.30f,
        center = Offset(pivot.x - u * 0.25f, pivot.y - u * 0.25f),
    )
}

/**
 * 门把手背板：竖向盾形（上圆肩、下收圆、腰略收），不是圆角长条。
 * 参数是外接框的 top/bottom 与半宽；[top]/[bottom] 是形状的最高/最低点。
 */
private fun doorHandlePlatePath(cx: Float, top: Float, bottom: Float, halfW: Float): Path {
    val hgt = bottom - top
    return Path().apply {
        moveTo(cx, top)
        cubicTo(cx + halfW * 0.42f, top, cx + halfW * 0.80f, top + hgt * 0.04f, cx + halfW * 0.90f, top + hgt * 0.13f)
        quadraticTo(cx + halfW, top + hgt * 0.18f, cx + halfW, top + hgt * 0.27f)
        lineTo(cx + halfW, bottom - hgt * 0.30f)
        cubicTo(cx + halfW, bottom - hgt * 0.13f, cx + halfW * 0.78f, bottom - hgt * 0.025f, cx + halfW * 0.42f, bottom - hgt * 0.005f)
        quadraticTo(cx + halfW * 0.16f, bottom, cx, bottom)
        quadraticTo(cx - halfW * 0.16f, bottom, cx - halfW * 0.42f, bottom - hgt * 0.005f)
        cubicTo(cx - halfW * 0.78f, bottom - hgt * 0.025f, cx - halfW, bottom - hgt * 0.13f, cx - halfW, bottom - hgt * 0.30f)
        lineTo(cx - halfW, top + hgt * 0.27f)
        quadraticTo(cx - halfW, top + hgt * 0.18f, cx - halfW * 0.90f, top + hgt * 0.13f)
        cubicTo(cx - halfW * 0.80f, top + hgt * 0.04f, cx - halfW * 0.42f, top, cx, top)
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
    /** P13：叶柄接在主藤上的点（画布宽/高的比例）——叶子不再悬空散落。 */
    val ax: Float = fx,
    val ay: Float = fy,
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

    // 五裂叶簇：上沿一簇 + 右门梃一路爬下（ax/ay = 这根叶子的叶柄接在主藤上的点）
    val spots = listOf(
        LeafSpot(0.445f, 0.042f, 0.032f, -20f, 0.445f, 0.031f),
        LeafSpot(0.500f, 0.050f, 0.036f, -28f, 0.500f, 0.026f),
        LeafSpot(0.555f, 0.036f, 0.040f, 18f, 0.555f, 0.024f),
        LeafSpot(0.605f, 0.066f, 0.038f, 46f, 0.605f, 0.030f),
        LeafSpot(0.665f, 0.036f, 0.042f, 22f, 0.659f, 0.033f),
        LeafSpot(0.705f, 0.070f, 0.040f, 62f, 0.703f, 0.031f),
        LeafSpot(0.765f, 0.040f, 0.043f, 30f, 0.760f, 0.025f),
        LeafSpot(0.815f, 0.072f, 0.042f, 88f, 0.810f, 0.026f),
        LeafSpot(0.855f, 0.045f, 0.044f, 56f, 0.848f, 0.031f),
        LeafSpot(0.895f, 0.085f, 0.040f, 100f, 0.889f, 0.041f),
        LeafSpot(0.930f, 0.120f, 0.040f, 122f, 0.941f, 0.113f),
        LeafSpot(0.935f, 0.170f, 0.040f, 150f, 0.930f, 0.164f),
        LeafSpot(0.905f, 0.215f, 0.040f, 200f, 0.932f, 0.212f),
        LeafSpot(0.940f, 0.265f, 0.039f, 165f, 0.937f, 0.263f),
        LeafSpot(0.915f, 0.310f, 0.040f, 205f, 0.928f, 0.309f),
        LeafSpot(0.938f, 0.360f, 0.038f, 170f, 0.931f, 0.356f),
        LeafSpot(0.915f, 0.405f, 0.036f, 210f, 0.936f, 0.400f),
        LeafSpot(0.932f, 0.450f, 0.034f, 178f, 0.938f, 0.446f),
        LeafSpot(0.805f, 0.110f, 0.032f, 140f, 0.801f, 0.088f),
        LeafSpot(0.788f, 0.158f, 0.028f, 110f, 0.792f, 0.136f),
    )
    // P13：先给每片叶画一根从主藤牵来的叶柄（叶柄尖与叶片里的柄是同一点），
    // 再盖叶片——叶子不再像凭空飘在门板上。
    spots.forEach { spot ->
        drawIvyPetiole(
            from = Offset(w * spot.ax, h * spot.ay),
            to = ivyLeafStemEnd(
                center = Offset(w * spot.fx, h * spot.fy),
                radius = w * spot.fr,
                rotationDeg = spot.deg,
            ),
            ink = ink,
        )
    }
    spots.forEach { spot ->
        drawDoorIvyLeaf(
            center = Offset(w * spot.fx, h * spot.fy),
            radius = w * spot.fr,
            rotationDeg = spot.deg,
            ink = ink,
        )
    }
}

/** 五裂叶旋转 [rotationDeg] 后，叶柄尖（叶片自带的小柄末端）在画布上的位置。 */
private fun ivyLeafStemEnd(center: Offset, radius: Float, rotationDeg: Float): Offset {
    // 与 [drawDoorIvyLeaf] 旋转块里的茎线一致：(-0.08r, 1.02r)，正角度顺时针。
    val turns = rotationDeg / 360f
    val c = cosTurns(turns)
    val s = sinTurns(turns)
    val lx = -radius * 0.08f
    val ly = radius * 1.02f
    return Offset(
        center.x + lx * c - ly * s,
        center.y + lx * s + ly * c,
    )
}

/** 叶柄：从主藤上的 [from] 弯到叶柄尖 [to]，画在叶片下面（不盖叶面）。 */
private fun DrawScope.drawIvyPetiole(from: Offset, to: Offset, ink: DoorInk) {
    val u = 1.dp.toPx()
    val dx = to.x - from.x
    val dy = to.y - from.y
    val mid = Offset((from.x + to.x) / 2f, (from.y + to.y) / 2f)
    // 稍微弯一点，像藤须/叶柄而不是直尺线
    val ctrl = Offset(mid.x - dy * 0.14f, mid.y + dx * 0.14f)
    val path = Path().apply {
        moveTo(from.x, from.y)
        quadraticTo(ctrl.x, ctrl.y, to.x, to.y)
    }
    drawPath(path, ink.ivyStroke.copy(alpha = 0.20f), style = Stroke(width = u * 2.4f))
    drawPath(path, ink.ivyStroke, style = Stroke(width = u * 1.0f))
    drawPath(path, ink.ivyVein, style = Stroke(width = u * 0.45f))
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
// 门牌（直接贴在门上的小黑板；P13 起不再吊挂）
// =========================================================================

/**
 * 门中央的小黑板门牌底板（P13：无吊绳、无圆钉、无铜环，直接贴在门上）。
 *
 * 函数名/签名保留（`GlassDoorMenu.DoorPlaque` 仍调用它），但画法从「圆钉 + 双绳 + 大板」
 * 改成一块横向略宽、竖向收窄的小黑板：木框 + 黑板面 + 低对比粉笔擦痕。
 * 「拾光 / Menu」的字与语义在 `GlassDoorMenu.DoorPlaque`（contentDescription "门牌 拾光"、
 * 语义树里的 Text("拾光")），这里只画底板。
 */
fun DrawScope.drawHangingPlaque(ink: DoorInk) {
    val w = size.width
    val h = size.height
    if (w <= 1f || h <= 1f) return
    val u = 1.dp.toPx()

    // 居中、横向略宽、纵向收窄的小黑板；画布本身由 GlassDoorMenu 的 56dp 高 Box 给出。
    val boardL = w * 0.22f
    val boardR = w * 0.78f
    val boardT = h * 0.08f
    val boardB = h * 0.92f
    val boardW = boardR - boardL
    val boardH = boardB - boardT
    val frameT = 2.8f * u

    // 贴着门的落影（比之前更贴近，不营造悬吊感）
    drawRoundRect(
        color = ink.shad,
        topLeft = Offset(boardL + u * 1.2f, boardT + u * 1.8f),
        size = Size(boardW, boardH),
        cornerRadius = CornerRadius(4f * u),
    )
    // 木框
    drawRoundRect(
        color = ink.plackFrame,
        topLeft = Offset(boardL, boardT),
        size = Size(boardW, boardH),
        cornerRadius = CornerRadius(4f * u),
    )
    // 框的上沿亮、下沿暗（薄薄一层斜面）
    drawLine(
        color = ink.plackLight.copy(alpha = 0.55f),
        start = Offset(boardL + u * 4f, boardT + u * 1.5f),
        end = Offset(boardR - u * 4f, boardT + u * 1.5f),
        strokeWidth = u * 0.85f,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = ink.shad,
        start = Offset(boardL + u * 4f, boardB - u * 1.5f),
        end = Offset(boardR - u * 4f, boardB - u * 1.5f),
        strokeWidth = u * 0.85f,
        cap = StrokeCap.Round,
    )

    // 黑板板面
    drawRoundRect(
        color = ink.board,
        topLeft = Offset(boardL + frameT, boardT + frameT),
        size = Size(boardW - frameT * 2f, boardH - frameT * 2f),
        cornerRadius = CornerRadius(2.4f * u),
    )
    drawRoundRect(
        color = ink.plackLight.copy(alpha = 0.30f),
        topLeft = Offset(boardL + frameT + u * 1.1f, boardT + frameT + u * 1.1f),
        size = Size(boardW - frameT * 2f - u * 2.2f, boardH - frameT * 2f - u * 2.2f),
        cornerRadius = CornerRadius(2.0f * u),
        style = Stroke(width = u * 0.7f),
    )

    // 粉笔擦痕（低对比的横向粉灰；随板面缩小）
    drawLine(
        color = ink.chalk.copy(alpha = 0.055f),
        start = Offset(boardL + boardW * 0.18f, boardT + boardH * 0.32f),
        end = Offset(boardR - boardW * 0.18f, boardT + boardH * 0.35f),
        strokeWidth = u * 2.4f,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = ink.chalk.copy(alpha = 0.045f),
        start = Offset(boardL + boardW * 0.22f, boardT + boardH * 0.74f),
        end = Offset(boardR - boardW * 0.20f, boardT + boardH * 0.76f),
        strokeWidth = u * 2.1f,
        cap = StrokeCap.Round,
    )
}

// =========================================================================
// 顶栏浅色：老式门铃（Hanging Bell）
// =========================================================================

/**
 * 浅色顶栏的门铃：墙座 + 卷曲托架（上臂 + 下 S 撑）+ 吊环 + 钟形铃（带唇沿、装饰环、
 * 钟舌）+ 串珠拉绳 + 流苏。托架不动，[shakeDeg] 只转吊环以下（绕悬点，像真门铃）。
 *
 * P13（参考 3e）：下 S 撑缩回墙板侧（不再伸到铃身）；钟舌上端藏在铃口内，坠球退到
 * 金属唇沿下方，串珠绳再接在球下。
 *
 * P14：整只左右镜像（`scale(-1,1)`，墙座改在左、托架朝右、铃在右）。下面所有坐标
 * 仍是镜像前的（原右墙座）写法；镜像后鸟的停点换成 [DAY_BELL_PERCH_X]。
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

    // P14：整只门铃左右镜像（用户：「铃铛还是没反过来，朝左啊」）。
    // 下面所有几何仍按镜像前坐标写；scale(-1,1) 绕画布中线翻过来后：
    // 墙座在左（原右）、托架朝右伸（原左）、铃在墙座右边。
    scale(scaleX = -1f, scaleY = 1f, pivot = Offset(w / 2f, h / 2f)) {
        // ---- 墙上的老铁座（镜像前坐标：右墙；镜像后落在左墙）----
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

        // ---- 上臂：从墙座弯出，末端卷成小钩；0.66w 起保持水平（鸟停点按 armY 算）----
        val hangX = w * 0.430f
        val arm = Path().apply {
            moveTo(plateL + u * 0.2f, h * 0.34f)
            cubicTo(w * 0.790f, h * 0.190f, w * 0.735f, armY, w * 0.660f, armY)
            // P13：水平臂一直伸到吊环上方（hangX），吊环从臂下挂出来；末端卷一个小卷须
            lineTo(hangX - u * 1.0f, armY)
            cubicTo(hangX - u * 2.4f, armY, hangX - u * 3.4f, armY - h * 0.030f, hangX - u * 2.6f, armY - h * 0.065f)
            cubicTo(hangX - u * 1.4f, armY - h * 0.100f, hangX + u * 1.2f, armY - h * 0.075f, hangX + u * 1.8f, armY - h * 0.040f)
        }
        drawPath(arm, ironDark, style = Stroke(width = u * 3.4f))
        drawPath(arm, iron, style = Stroke(width = u * 2.4f))
        drawPath(arm, ironLight.copy(alpha = 0.65f), style = Stroke(width = u * 0.8f))
        // 上臂在墙座上的铆接圆座（让托架明确从铁座里伸出来）
        val armRoot = Offset(plateL + u * 0.4f, h * 0.34f)
        drawCircle(ironDark, radius = u * 3.0f, center = armRoot)
        drawCircle(iron, radius = u * 2.2f, center = armRoot)
        drawCircle(
            ironLight.copy(alpha = 0.60f),
            radius = u * 0.6f,
            center = Offset(armRoot.x - u * 0.7f, armRoot.y - u * 0.7f),
        )

        // ---- 下撑：P13 缩回墙板附近的 S 卷，整条都留在铃身右侧，不穿过铃体 ----
        val brace = Path().apply {
            moveTo(plateL + u * 0.4f, h * 0.600f)
            cubicTo(w * 0.790f, h * 0.580f, w * 0.740f, h * 0.500f, w * 0.700f, h * 0.445f)
            cubicTo(w * 0.678f, h * 0.415f, w * 0.660f, h * 0.395f, w * 0.646f, h * 0.370f)
            cubicTo(w * 0.634f, h * 0.348f, w * 0.644f, h * 0.330f, w * 0.662f, h * 0.332f)
            cubicTo(w * 0.677f, h * 0.334f, w * 0.681f, h * 0.353f, w * 0.667f, h * 0.362f)
        }
        drawPath(brace, ironDark, style = Stroke(width = u * 2.8f))
        drawPath(brace, iron, style = Stroke(width = u * 1.9f))
        drawPath(brace, ironLight.copy(alpha = 0.55f), style = Stroke(width = u * 0.65f))
        // 下撑在墙座上的小铆钉
        drawCircle(ironDark, radius = u * 1.8f, center = Offset(plateL + u * 0.4f, h * 0.600f))
        drawCircle(iron, radius = u * 1.2f, center = Offset(plateL + u * 0.4f, h * 0.600f))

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

            // 下摆沿：外翻的唇 + 底口暗影；P13 先画暗腔、再画钟舌，最后把金属唇沿压上来
            drawOval(bellDark, topLeft = Offset(cx - half * 1.12f, lipY - h * 0.020f), size = Size(half * 2.24f, h * 0.055f))
            drawOval(Color(0xFF2A2116).copy(alpha = 0.62f), topLeft = Offset(cx - half * 0.86f, lipY - h * 0.004f), size = Size(half * 1.72f, h * 0.032f))
            // 钟舌上端藏进铃口（唇沿会盖住它）；坠球退到唇沿下方，球顶不碰金属唇沿
            val claperY = lipY + h * 0.081f
            drawLine(bellDark, Offset(cx, lipY - h * 0.012f), Offset(cx, claperY), strokeWidth = u * 1.25f, cap = StrokeCap.Round)
            drawCircle(bellDark, radius = u * 2.6f, center = Offset(cx, claperY))
            drawCircle(bell, radius = u * 2.15f, center = Offset(cx, claperY))
            drawCircle(bellLight.copy(alpha = 0.65f), radius = u * 0.8f, center = Offset(cx - u * 0.55f, claperY - u * 0.55f))
            // 金属唇沿压在钟舌上端之前
            val lip = Path().apply {
                moveTo(cx - half * 1.18f, lipY)
                quadraticTo(cx, lipY + h * 0.030f, cx + half * 1.18f, lipY)
            }
            drawPath(lip, bellLight, style = Stroke(width = u * 1.15f))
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

            // 拉绳：坠球下的一小串铜珠，接到流苏（球已退到唇沿下方，见上）
            val ropeTop = claperY + u * 2.9f
            val ropeBottom = h * 0.885f
            drawLine(bellDark, Offset(cx, ropeTop - u * 0.4f), Offset(cx, ropeBottom), strokeWidth = u * 1.0f, cap = StrokeCap.Round)
            for (i in 0 until 4) {
                val t = i.toFloat() / 3f
                val by = ropeTop + (ropeBottom - ropeTop) * t
                drawCircle(bellDark, radius = u * 1.15f, center = Offset(cx, by))
                drawCircle(bell, radius = u * 0.9f, center = Offset(cx, by))
                drawCircle(bellLight.copy(alpha = 0.5f), radius = u * 0.35f, center = Offset(cx - u * 0.25f, by - u * 0.25f))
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

}

// =========================================================================
// 顶栏深色：西式壁灯（Door Lantern）——只呼吸，不摇晃
// =========================================================================

/**
 * 深色顶栏的西式壁灯：左墙托板 + 鹅颈卷臂 + 吊链/吊环 + 灯顶盖（西式灯帽）+ 上宽下窄的
 * 三格玻璃灯罩 + 底座弧托 + 尖坠。背后与罩内各一团暖黄径向光，[glaw] 只乘在暖光 alpha
 * 与半径上做呼吸（位置不动，所以没有 rotate / sway）。
 *
 * P13：光晕半径压到「在画布内收尽」（不再被 64×52dp 的 Canvas 裁成方块）；墙板换成带
 * 圆座的盾形托板，鹅颈从圆座里伸出，与墙板有明确衔接。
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
    val glowCenter = Offset(cx, glowCy)

    // ---- 背后的暖光晕（呼吸只改 alpha/半径，不挪位置）----
    // P13：半径取「中心到最近画布边」再留 1.5dp 余量，并在画布内渐隐到全透明。
    // 旧版 haloR = w * 0.82 超出 64×52dp 的 Canvas，光被四边裁成方块（用户真机反馈）。
    val haloLimit = minOf(cx, w - cx, glowCy, h - glowCy) - u * 1.5f
    if (haloLimit > u) {
        val outerR = haloLimit * (0.92f + 0.06f * strength)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    glow.copy(alpha = 0.30f * bloom),
                    glow.copy(alpha = 0.16f * bloom),
                    glow.copy(alpha = 0.06f * bloom),
                    glow.copy(alpha = 0f),
                ),
                center = glowCenter,
                radius = outerR,
            ),
            radius = outerR,
            center = glowCenter,
        )
        val innerR = outerR * 0.56f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    glowCore.copy(alpha = 0.30f * bloom),
                    glow.copy(alpha = 0.14f * bloom),
                    glow.copy(alpha = 0f),
                ),
                center = glowCenter,
                radius = innerR,
            ),
            radius = innerR,
            center = glowCenter,
        )
    }

    // ---- 左墙托板（盾形竖牌 + 内面渐变 + 下螺丝）----
    val plateL = w * 0.072f
    val plateR = w * 0.196f
    val plateCx = (plateL + plateR) / 2f
    val plateT = h * 0.165f
    val plateB = h * 0.705f
    val plateHalfW = (plateR - plateL) / 2f
    drawPath(lanternPlatePath(plateCx, plateT, plateB, plateHalfW), metalDark)
    drawPath(
        path = lanternPlatePath(plateCx, plateT + u * 1.7f, plateB - u * 1.9f, plateHalfW - u * 1.5f),
        brush = Brush.verticalGradient(
            colors = listOf(
                metalLight.copy(alpha = 0.90f),
                metal,
                metal.copy(alpha = 0.94f),
                metalDark.copy(alpha = 0.88f),
            ),
            startY = plateT,
            endY = plateB,
        ),
    )
    drawLine(
        color = metalLight.copy(alpha = 0.60f),
        start = Offset(plateL + u * 2.4f, plateT + h * 0.085f),
        end = Offset(plateL + u * 2.4f, plateB - h * 0.095f),
        strokeWidth = u * 0.85f,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = metalDark.copy(alpha = 0.60f),
        start = Offset(plateR - u * 2.4f, plateT + h * 0.085f),
        end = Offset(plateR - u * 2.4f, plateB - h * 0.095f),
        strokeWidth = u * 0.8f,
        cap = StrokeCap.Round,
    )
    val plateScrew = Offset(plateCx, plateT + (plateB - plateT) * 0.80f)
    drawCircle(metalDark, radius = u * 1.5f, center = plateScrew)
    drawCircle(metal, radius = u * 1.0f, center = plateScrew)
    drawLine(
        metalLight.copy(alpha = 0.55f),
        Offset(plateScrew.x - u * 0.65f, plateScrew.y - u * 0.1f),
        Offset(plateScrew.x + u * 0.65f, plateScrew.y - u * 0.1f),
        strokeWidth = u * 0.5f,
        cap = StrokeCap.Round,
    )

    // ---- 鹅颈卷臂：从墙板上部的圆座里伸出（先画臂、再压圆座，笔画根不露平头）----
    val armRoot = Offset(plateCx + w * 0.012f, h * 0.300f)
    val arm = Path().apply {
        moveTo(armRoot.x, armRoot.y)
        cubicTo(w * 0.122f, h * 0.160f, w * 0.228f, h * 0.048f, w * 0.370f, h * 0.060f)
        cubicTo(w * 0.470f, h * 0.068f, w * 0.560f, h * 0.105f, w * 0.572f, h * 0.195f)
        cubicTo(w * 0.580f, h * 0.250f, w * 0.538f, h * 0.274f, w * 0.512f, h * 0.246f)
        cubicTo(w * 0.496f, h * 0.226f, w * 0.520f, h * 0.198f, w * 0.542f, h * 0.222f)
    }
    drawPath(arm, metalDark, style = Stroke(width = u * 3.6f))
    drawPath(arm, metal, style = Stroke(width = u * 2.5f))
    drawPath(arm, metalLight.copy(alpha = 0.65f), style = Stroke(width = u * 0.8f))
    // 鹅颈根部圆座（盖住鹅颈起笔，墙板不再像被切掉/悬空）
    val bossR = minOf(w * 0.060f, h * 0.072f)
    drawCircle(metalDark, radius = bossR, center = armRoot)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(metalLight, metal, metalDark.copy(alpha = 0.9f)),
            center = Offset(armRoot.x - bossR * 0.35f, armRoot.y - bossR * 0.35f),
            radius = bossR * 1.8f,
        ),
        radius = bossR * 0.76f,
        center = armRoot,
    )
    drawLine(
        color = metalLight.copy(alpha = 0.55f),
        start = Offset(armRoot.x - bossR * 0.50f, armRoot.y - bossR * 0.42f),
        end = Offset(armRoot.x + bossR * 0.20f, armRoot.y - bossR * 0.62f),
        strokeWidth = u * 0.65f,
        cap = StrokeCap.Round,
    )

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
                glow.copy(alpha = 0f),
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

/** 壁灯墙板轮廓：竖向盾形，顶/底圆肩、腰略收（P13 取代原先带凸角的竖牌）。 */
private fun lanternPlatePath(cx: Float, top: Float, bottom: Float, halfW: Float): Path {
    val hgt = bottom - top
    val shoulder = halfW * 0.66f
    val crown = hgt * 0.055f
    return Path().apply {
        moveTo(cx, top)
        quadraticTo(cx + shoulder * 0.45f, top + crown * 0.15f, cx + shoulder, top + crown)
        quadraticTo(cx + halfW, top + crown * 1.25f, cx + halfW, top + crown * 2.5f)
        lineTo(cx + halfW, bottom - hgt * 0.18f)
        cubicTo(cx + halfW, bottom - hgt * 0.08f, cx + halfW * 0.72f, bottom - hgt * 0.02f, cx + halfW * 0.42f, bottom - hgt * 0.005f)
        quadraticTo(cx + halfW * 0.18f, bottom, cx, bottom)
        quadraticTo(cx - halfW * 0.18f, bottom, cx - halfW * 0.42f, bottom - hgt * 0.005f)
        cubicTo(cx - halfW * 0.72f, bottom - hgt * 0.02f, cx - halfW, bottom - hgt * 0.08f, cx - halfW, bottom - hgt * 0.18f)
        lineTo(cx - halfW, top + crown * 2.5f)
        quadraticTo(cx - halfW, top + crown * 1.25f, cx - shoulder, top + crown)
        quadraticTo(cx - shoulder * 0.45f, top + crown * 0.15f, cx, top)
        close()
    }
}
