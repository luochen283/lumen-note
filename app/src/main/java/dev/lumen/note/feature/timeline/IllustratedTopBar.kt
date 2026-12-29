package dev.lumen.note.feature.timeline

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.lumen.note.core.design.SPECIMEN_JAR_W_DP
import dev.lumen.note.core.design.SpecimenPalette
import dev.lumen.note.core.design.SpecimenPalettes
import dev.lumen.note.core.design.drawMossBand
import dev.lumen.note.core.design.drawMossDrip
import dev.lumen.note.core.design.drawMossPatch
import dev.lumen.note.core.design.drawSpecimenJar
import dev.lumen.note.core.design.drawStationeryCluster
import dev.lumen.note.core.design.drawVineGinkgo
import dev.lumen.note.core.design.drawVineLeaf

/** 2.0 · F7：顶栏标本罐（缓冲区）热区的 testTag。 */
internal const val TOPBAR_BUFFER_TAG = "topbar-buffer"

/** 2.0 · F7：顶栏文具组（写便签）热区的 testTag。 */
internal const val TOPBAR_NEW_NOTE_TAG = "topbar-new-note"

/** 顶栏插画行高度（dp）：34dp 标本罐连软木塞 50.7dp + 搁板 + 羽毛笔都要放得下。 */
private const val TOPBAR_HEIGHT_DP = 76f

/** 搁板上沿相对顶栏顶部的 y（dp）。 */
private const val SHELF_Y_DP = 64f

/** 搁板厚度（dp）。 */
private const val SHELF_TH_DP = 6f

/** 右侧插画组设计宽度（dp）：与 jar.html 的 196–396 一致。 */
private const val GROUP_W_DP = 200f

/** 搜索框在顶栏下方：顶栏 76 + SearchBarRow 顶部 8dp。 */
private const val SEARCH_TOP_DP = TOPBAR_HEIGHT_DP + 8f

/** jar.html 里顶栏/搜索框的设计宽度与搜索框上沿、右沿。 */
private const val DESIGN_W = 420f
private const val SEARCH_BOX_TOP_DESIGN = 100f
private const val SEARCH_BOX_RIGHT_DESIGN = 408f

/**
 * 2.0 · F7：插画化顶栏 + 通栏搜索框。
 *
 * 三段（规格见 `P17-plan/jar.html` 的 `topbar()`）：
 * - 左：直接复用现有 [DoorbellBell]（64×52dp，不重画），标题「拾光」仍是多选入口；
 * - 右：短搁板（200dp）+ 标本罐（缓冲区，四态填充）+ 文具组（写便签）；
 * - 下：搜索框（由调用方传入），右上角叠一层纯绘制薄苔 + 缠藤，把搁板与搜索框视觉打通。
 *
 * 原来的「缓冲区 / 写便签」两个文字按钮已移除，只留两个不重叠的插画热区，
 * 语义描述分别是「打开缓冲区（n 条）」与「写便签」。
 *
 * 高度选 76dp（不是把罐子缩到 30dp）：34dp 罐连塞子 50.7dp，搁板 6dp + 托架 7dp，
 * 再加羽毛笔顶端 63dp，64dp 会顶出屏幕；76dp 下罐顶距顶栏 13dp、笔尖距顶 1dp，
 * 与 jar.html 的 SHELF=78 基本一致（搜索框独立成行，故搁板压到 64）。
 *
 * 无设备：只能证明节点、热区与语义正确；观感需真机再看。
 */
@Composable
internal fun IllustratedTopBar(
    selecting: Boolean,
    selectedCount: Int,
    bufferCount: Int,
    onEnterSelection: () -> Unit,
    onOpenBuffer: () -> Unit,
    onNewNote: () -> Unit,
    doorbell: @Composable () -> Unit,
    search: @Composable () -> Unit,
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val palette = remember(dark) { SpecimenPalettes.of(dark) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding(),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(TOPBAR_HEIGHT_DP.dp),
        ) {
            val wDp = maxWidth.value
            // 窄屏（< 332dp）时整组等比缩小并贴右；常规 360dp 以上保持 1:1。
            val groupScale = minOf(1f, ((wDp - 132f) / GROUP_W_DP).coerceAtLeast(0.72f))
            val sx1 = wDp - 12f
            val sx0 = sx1 - GROUP_W_DP * groupScale

            Canvas(modifier = Modifier.matchParentSize()) {
                val u = density
                withTransform({ scale(u, u, pivot = Offset.Zero) }) {
                    drawTopBarArt(
                        sx0 = sx0,
                        groupScale = groupScale,
                        count = bufferCount,
                        p = palette,
                    )
                }
            }

            // 左：门铃 / 壁灯（直接复用现有 DoorbellBell，不重画）。
            Box(modifier = Modifier.offset(x = 4.dp, y = 20.dp)) { doorbell() }

            // 标题「拾光」：2.0 · F3 的多选入口（热区只覆盖文字本身，不覆盖整个顶栏）。
            if (selecting) {
                Text(
                    text = "已选 $selectedCount",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    modifier = Modifier.offset(x = 74.dp, y = 42.dp),
                )
            } else {
                Text(
                    text = "拾光",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    modifier = Modifier
                        .offset(x = 74.dp, y = 42.dp)
                        .testTag(TITLE_SELECT_TAG)
                        .clickable(onClickLabel = "多选") { onEnterSelection() },
                )
            }

            // 右热区一：标本罐（缓冲区）。计数只进语义，不再有文字按钮。
            val jarTop = (SHELF_Y_DP - 58f * groupScale).coerceAtLeast(0f)
            Box(
                modifier = Modifier
                    .offset(x = (sx0 + 4f * groupScale).dp, y = jarTop.dp)
                    .size(width = (62f * groupScale).dp, height = (TOPBAR_HEIGHT_DP - jarTop).dp)
                    .testTag(TOPBAR_BUFFER_TAG)
                    .semantics {
                        contentDescription = if (bufferCount > 0) {
                            "打开缓冲区（$bufferCount 条）"
                        } else {
                            "打开缓冲区"
                        }
                        role = Role.Button
                    }
                    .clickable { onOpenBuffer() },
            )

            // 右热区二：文具组（写便签）。与罐子热区不重叠（中间靠一条薄青苔衔接）。
            Box(
                modifier = Modifier
                    .offset(x = (sx0 + 70f * groupScale).dp, y = 0.dp)
                    .size(width = (120f * groupScale).dp, height = TOPBAR_HEIGHT_DP.dp)
                    .testTag(TOPBAR_NEW_NOTE_TAG)
                    .semantics {
                        contentDescription = "写便签"
                        role = Role.Button
                    }
                    .clickable { onNewNote() },
            )
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            Spacer(modifier = Modifier.height(TOPBAR_HEIGHT_DP.dp))
            search()
        }

        // 搜索框右上角：薄苔沿上沿铺过去、绕过圆角垂到右缘，缠藤从搁板垂下搭到搜索框上沿。
        // 纯绘制，不挂 pointerInput / clickable：不挡输入框点击与输入。
        Canvas(modifier = Modifier.matchParentSize()) {
            val u = density
            val wDp = size.width / u
            val groupScale = minOf(1f, ((wDp - 132f) / GROUP_W_DP).coerceAtLeast(0.72f))
            val sx0 = wDp - 12f - GROUP_W_DP * groupScale
            val s = wDp / DESIGN_W
            val tx = (wDp - 16f) - SEARCH_BOX_RIGHT_DESIGN * s
            val ty = SEARCH_TOP_DP - SEARCH_BOX_TOP_DESIGN * s
            withTransform({ scale(u, u, pivot = Offset.Zero) }) {
                // 苔：锚定搜索框（设计稿 408 = 搜索框右沿、100 = 上沿）
                withTransform({
                    translate(tx, ty)
                    scale(s, s, pivot = Offset.Zero)
                }) {
                    drawSearchMoss(palette)
                }
                // 缠藤 + 叶 + 银杏：锚定搁板那组文具（设计稿 196/78 = 搁板左沿/上沿）
                withTransform({
                    translate(sx0 - 196f * groupScale, SHELF_Y_DP - 78f * groupScale)
                    scale(groupScale, groupScale, pivot = Offset.Zero)
                }) {
                    drawShelfVine(palette)
                }
            }
        }
    }
}

/** 以搁板左沿为原点、搁板上沿为 y=0 画右侧整组插画（坐标 1:1 对照 jar.html）。 */
private fun DrawScope.drawTopBarArt(
    sx0: Float,
    groupScale: Float,
    count: Int,
    p: SpecimenPalette,
) {
    withTransform({
        translate(sx0, SHELF_Y_DP)
        scale(groupScale, groupScale, pivot = Offset.Zero)
    }) {
        // 短搁板 + 上高光 + 下暗边
        drawRoundRect(
            color = p.plank,
            topLeft = Offset(0f, 0f),
            size = Size(GROUP_W_DP, SHELF_TH_DP),
            cornerRadius = CornerRadius(1.4f),
        )
        drawRoundRect(
            color = p.plankD,
            topLeft = Offset(0f, 0f),
            size = Size(GROUP_W_DP, SHELF_TH_DP),
            cornerRadius = CornerRadius(1.4f),
            style = Stroke(width = 0.8f),
        )
        drawRect(p.plankL.copy(alpha = 0.5f), Offset(1f, 0.9f), Size(GROUP_W_DP - 2f, 1.1f))
        drawRect(p.plankD.copy(alpha = 0.30f), Offset(0f, SHELF_TH_DP - 1.3f), Size(GROUP_W_DP, 1.3f))

        // 两个托架（jar.html: 214 / 380，相对 196 = 18 / 184）
        for (bx in floatArrayOf(18f, 184f)) {
            val bracket = Path().apply {
                moveTo(bx - 4.6f, SHELF_TH_DP - 0.3f)
                lineTo(bx + 4.6f, SHELF_TH_DP - 0.3f)
                lineTo(bx, SHELF_TH_DP + 7f)
                close()
            }
            drawPath(bracket, p.plankD.copy(alpha = 0.8f))
        }

        // 接触阴影（#1E1A12）
        drawOval(Color(0xFF1E1A12).copy(alpha = 0.13f), Offset(10f, -0.6f), Size(38f, 4.0f))
        drawOval(Color(0xFF1E1A12).copy(alpha = 0.12f), Offset(48f, -0.6f), Size(24f, 3.6f))
        drawOval(Color(0xFF1E1A12).copy(alpha = 0.12f), Offset(80f, -0.8f), Size(96f, 4.4f))

        // 右热区一：玻璃标本罐（缓冲区）。jar.html: x=208 → 相对 12。
        drawSpecimenJar(
            x = 12f,
            yBot = 0f,
            w = SPECIMEN_JAR_W_DP,
            count = count,
            p = p,
            fire = p.dark,
        )

        // 中间填一条薄青苔，把两个热区连起来（覆盖广度，不是一坨）
        drawMossBand(40f, 104f, 0.6f, p, seed = 5, hMax = 6.0f)
        drawMossDrip(57f, 1f, 9f, p, sway = -1f)
        drawMossDrip(87f, 1f, 7f, p, sway = 1f)

        // 右热区二：信 + 火漆 + 印章 + 墨水瓶 + 羽毛笔。jar.html: x0=272 → 相对 76。
        drawStationeryCluster(x0 = 76f, base = 0f, p = p)
    }
}

/** 搜索框右上角的薄苔（坐标取 jar.html 的 420dp 设计稿，锚在搜索框右沿/上沿）。 */
private fun DrawScope.drawSearchMoss(p: SpecimenPalette) {
    drawMossBand(330f, 408f, 101.6f, p, seed = 9, hMax = 4.8f)
    drawMossBand(100f, 154f, 406.5f, p, seed = 23, hMax = 6.5f, vert = true)
    drawMossPatch(401f, 104f, 12f, p, seed = 4)
}

/** 缠藤 + 沿茎的叶 + 末端银杏（坐标取 jar.html 的 420dp 设计稿，锚在搁板左沿/上沿）。 */
private fun DrawScope.drawShelfVine(p: SpecimenPalette) {
    // 缠藤：从信纸底下垂下来，懒趴趴搭在搜索框上沿、爬到右上角苔里
    val vine = Path().apply {
        moveTo(300f, 78f)
        cubicTo(297f, 81f, 291f, 82f, 291f, 86f)
        cubicTo(291f, 90f, 299f, 89f, 298f, 93f)
        cubicTo(297f, 97f, 289f, 96f, 291f, 100f)
        cubicTo(293f, 104f, 306f, 100f, 314f, 101f)
        cubicTo(322f, 102f, 331f, 102f, 340f, 104f)
    }
    drawPath(
        vine,
        p.mossD,
        style = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    drawPath(
        vine,
        p.mossL.copy(alpha = 0.60f),
        style = Stroke(width = 0.6f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )

    val curl1 = Path().apply {
        moveTo(296f, 90f)
        cubicTo(302f, 86f, 310f, 88f, 308f, 93f)
        cubicTo(306f, 96f, 300f, 95f, 301f, 92f)
    }
    drawPath(curl1, p.mossD, style = Stroke(width = 1.2f, cap = StrokeCap.Round))
    val curl2 = Path().apply {
        moveTo(314f, 101f)
        cubicTo(317f, 107f, 311f, 111f, 307f, 108f)
        cubicTo(304f, 106f, 307f, 103f, 310f, 104f)
    }
    drawPath(curl2, p.mossD, style = Stroke(width = 1.1f, cap = StrokeCap.Round))

    // 沿茎的叶 + 末端一片银杏
    drawVineLeaf(288f, 86f, 8f, 3.6f, -40f, p.moss, p)
    drawVineLeaf(301f, 90f, 10f, 4.2f, 20f, p.mossL, p)
    drawVineLeaf(295f, 99f, 9f, 3.8f, -30f, p.moss, p)
    drawVineLeaf(312f, 101f, 11f, 4.6f, 30f, p.mossL, p)
    drawVineLeaf(326f, 101f, 10f, 4.2f, -20f, p.moss, p)
    drawVineLeaf(337f, 103f, 8f, 3.4f, 20f, p.mossL, p)
    drawVineLeaf(346f, 96f, 16f, 6.4f, -18f, p.moss, p)
    drawVineLeaf(368f, 95f, 13f, 5.4f, 12f, p.mossL, p)
    drawVineGinkgo(389f, 95f, 6.8f, 24f, p)
}