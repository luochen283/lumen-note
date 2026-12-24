package dev.lumen.note.feature.menu

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lumen.note.core.design.drawBostonIvyLeaf
import dev.lumen.note.ui.theme.ShiguangColors

/** 左侧玻璃门菜单的 testTag。 */
const val GLASS_DOOR_MENU_TAG = "glass-door-menu"

/** 每个门牌入口各自的 testTag：`door-entry-时光轴` 等。 */
fun doorEntryTag(label: String): String = "door-entry-$label"

/**
 * 左侧半屏「玻璃门」二级菜单（P7，1.1.0 改版）。
 *
 * 1.1.0 按用户第七轮要求（图 3）：门换成带门框 / 多格玻璃 / 横档 / 黄铜把手 / 右上爬山虎的
 * 咖啡厅门；每个入口是一块**向下悬挂的小黑板**（两根细绳吊在钉上，板色用墨板、字用粉笔色，
 * 字体走主题的衬线体）。以后加新入口 = 加一块黑板（改 `Column` 里多一行 `DoorEntry`），
 * 不是改一套布局数据。
 *
 * 黑板高度不再写死：用 `heightIn(min = ...)` + 文本内边距撑开，系统字号放大时板跟着长，
 * 不会被 64dp 的硬容器裁字（用户第七轮「更大号字体没适配」的同类问题，1.1.0 一并审掉）。
 */
@Composable
fun GlassDoorMenu(
    onOpenTimeline: () -> Unit,
    onOpenBoxes: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    /** P9：订阅页（二级菜单里单独列出的一位）。 */
    onOpenSubscriptions: () -> Unit = {},
) {
    val edge = MaterialTheme.colorScheme.outline
    val glassFill = MaterialTheme.colorScheme.primary.copy(alpha = 0.05f)
    val shine = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    val grain = edge.copy(alpha = 0.16f)
    val brass = MaterialTheme.colorScheme.secondary
    val ivy = MaterialTheme.colorScheme.primary

    Box(modifier = modifier.fillMaxSize().testTag(GLASS_DOOR_MENU_TAG)) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height

            // ---- 门框：外框 + 内框 + 木纹 ----
            drawRoundRect(
                color = brass.copy(alpha = 0.16f),
                topLeft = Offset(w * 0.06f, h * 0.02f),
                size = Size(w * 0.88f, h * 0.96f),
                cornerRadius = CornerRadius(12.dp.toPx()),
            )
            drawRoundRect(
                color = edge.copy(alpha = 0.55f),
                topLeft = Offset(w * 0.06f, h * 0.02f),
                size = Size(w * 0.88f, h * 0.96f),
                cornerRadius = CornerRadius(12.dp.toPx()),
                style = Stroke(width = 2.dp.toPx()),
            )
            drawRoundRect(
                color = edge.copy(alpha = 0.30f),
                topLeft = Offset(w * 0.105f, h * 0.055f),
                size = Size(w * 0.79f, h * 0.89f),
                cornerRadius = CornerRadius(8.dp.toPx()),
                style = Stroke(width = 1.dp.toPx()),
            )
            for (i in 0 until 4) {
                val y = h * (0.16f + i * 0.19f)
                val wave = Path().apply {
                    moveTo(w * 0.072f, y)
                    quadraticTo(w * 0.083f, y - h * 0.025f, w * 0.076f, y + h * 0.04f)
                }
                drawPath(wave, grain, style = Stroke(width = 1.dp.toPx()))
                drawPath(
                    Path().apply {
                        moveTo(w * 0.918f, y)
                        quadraticTo(w * 0.929f, y - h * 0.025f, w * 0.922f, y + h * 0.04f)
                    },
                    grain,
                    style = Stroke(width = 1.dp.toPx()),
                )
            }

            // ---- 玻璃芯（竖向渐变）与窗格：多格窗更像咖啡厅的门（图 3）----
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(glassFill.copy(alpha = 0.035f), glassFill.copy(alpha = 0.11f), glassFill.copy(alpha = 0.04f)),
                    startY = h * 0.06f,
                    endY = h * 0.94f,
                ),
                topLeft = Offset(w * 0.125f, h * 0.07f),
                size = Size(w * 0.75f, h * 0.86f),
                cornerRadius = CornerRadius(8.dp.toPx()),
            )
            // 竖横档（窗格）：两横一竖，细线低对比，不抢黑板字
            val muntin = edge.copy(alpha = 0.20f)
            drawLine(muntin, Offset(w * 0.50f, h * 0.07f), Offset(w * 0.50f, h * 0.93f), strokeWidth = 1.dp.toPx())
            drawLine(muntin, Offset(w * 0.125f, h * 0.34f), Offset(w * 0.875f, h * 0.34f), strokeWidth = 1.dp.toPx())
            drawLine(muntin, Offset(w * 0.125f, h * 0.68f), Offset(w * 0.875f, h * 0.68f), strokeWidth = 1.dp.toPx())
            // 下踢脚板
            drawRoundRect(
                color = edge.copy(alpha = 0.14f),
                topLeft = Offset(w * 0.16f, h * 0.915f),
                size = Size(w * 0.68f, h * 0.032f),
                cornerRadius = CornerRadius(4.dp.toPx()),
            )

            // 斜向高光（玻璃的薄涂感）
            drawLine(
                color = shine,
                start = Offset(w * 0.20f, h * 0.80f),
                end = Offset(w * 0.44f, h * 0.10f),
                strokeWidth = 5.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawLine(
                color = shine.copy(alpha = 0.4f),
                start = Offset(w * 0.31f, h * 0.82f),
                end = Offset(w * 0.52f, h * 0.16f),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )

            // ---- 右侧黄铜把手：底板 + 竖条 + 圆钮 + 高光 ----
            drawRoundRect(
                color = brass.copy(alpha = 0.32f),
                topLeft = Offset(w * 0.852f, h * 0.42f),
                size = Size(w * 0.056f, h * 0.20f),
                cornerRadius = CornerRadius(4.dp.toPx()),
            )
            drawLine(
                color = brass,
                start = Offset(w * 0.88f, h * 0.46f),
                end = Offset(w * 0.88f, h * 0.62f),
                strokeWidth = 2.5.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawCircle(color = brass, radius = 4.dp.toPx(), center = Offset(w * 0.88f, h * 0.54f))
            drawCircle(color = shine.copy(alpha = 0.5f), radius = 1.2.dp.toPx(), center = Offset(w * 0.874f, h * 0.528f))

            // 左侧合页螺钉
            repeat(2) { i ->
                val cy = if (i == 0) h * 0.22f else h * 0.78f
                drawCircle(color = edge.copy(alpha = 0.45f), radius = 3.2.dp.toPx(), center = Offset(w * 0.08f, cy), style = Stroke(width = 1.dp.toPx()))
                drawCircle(color = edge.copy(alpha = 0.5f), radius = 1.6.dp.toPx(), center = Offset(w * 0.08f, cy))
            }

            // ---- 右上角的爬山虎：一条短藤 + 四片叶（图 3 的元素）----
            val ivyPath = Path().apply {
                moveTo(w * 0.70f, h * 0.01f)
                cubicTo(w * 0.76f, h * 0.05f, w * 0.84f, h * 0.06f, w * 0.93f, h * 0.12f)
            }
            drawPath(ivyPath, ivy.copy(alpha = 0.5f), style = Stroke(width = 2.dp.toPx()))
            drawPath(ivyPath, ivy.copy(alpha = 0.85f), style = Stroke(width = 1.dp.toPx()))
            drawBostonIvyLeaf(
                center = Offset(w * 0.78f, h * 0.065f),
                radius = 12.dp.toPx(),
                rotationDeg = 38f,
                fill = ivy.copy(alpha = 0.24f),
                stroke = ivy.copy(alpha = 0.85f),
                strokeWidth = 1.dp.toPx(),
            )
            drawBostonIvyLeaf(
                center = Offset(w * 0.88f, h * 0.11f),
                radius = 10.5.dp.toPx(),
                rotationDeg = 68f,
                fill = ivy.copy(alpha = 0.22f),
                stroke = ivy.copy(alpha = 0.80f),
                strokeWidth = 1.dp.toPx(),
            )
            drawBostonIvyLeaf(
                center = Offset(w * 0.72f, h * 0.035f),
                radius = 9.dp.toPx(),
                rotationDeg = 22f,
                fill = ivy.copy(alpha = 0.20f),
                stroke = ivy.copy(alpha = 0.75f),
                strokeWidth = 0.9.dp.toPx(),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Top,
        ) {
            Spacer(Modifier.heightIn(min = 20.dp))
            DoorPlaque()
            Spacer(Modifier.heightIn(min = 14.dp))

            // 从上到下：时光轴 → 订阅 → 盒子 → 设置；每块是一块吊着的小黑板。
            DoorEntry(label = "时光轴", onClick = onOpenTimeline)
            Spacer(Modifier.heightIn(min = 8.dp))
            DoorEntry(label = "订阅", onClick = onOpenSubscriptions)
            Spacer(Modifier.heightIn(min = 8.dp))
            DoorEntry(label = "盒子", onClick = onOpenBoxes)
            Spacer(Modifier.heightIn(min = 8.dp))
            DoorEntry(label = "设置", onClick = onOpenSettings)
        }
    }
}

/** 门楣上挂着的木牌：「拾光」+ 小字 Menu（图 3 的门牌）。 */
@Composable
private fun DoorPlaque() {
    val wood = MaterialTheme.colorScheme.secondary
    val line = MaterialTheme.colorScheme.outline
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .padding(horizontal = 20.dp)
            .semantics { contentDescription = "门牌 拾光" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            // 两根吊绳 + 两颗钉
            drawLine(line.copy(alpha = 0.55f), Offset(w * 0.30f, 0f), Offset(w * 0.35f, h * 0.20f), strokeWidth = 1.dp.toPx())
            drawLine(line.copy(alpha = 0.55f), Offset(w * 0.70f, 0f), Offset(w * 0.65f, h * 0.20f), strokeWidth = 1.dp.toPx())
            drawCircle(line.copy(alpha = 0.6f), radius = 1.4.dp.toPx(), center = Offset(w * 0.30f, 2.dp.toPx()))
            drawCircle(line.copy(alpha = 0.6f), radius = 1.4.dp.toPx(), center = Offset(w * 0.70f, 2.dp.toPx()))
            // 木牌
            drawRoundRect(
                color = wood.copy(alpha = 0.30f),
                topLeft = Offset(w * 0.16f, h * 0.20f),
                size = Size(w * 0.68f, h * 0.76f),
                cornerRadius = CornerRadius(6.dp.toPx()),
            )
            drawRoundRect(
                color = wood.copy(alpha = 0.75f),
                topLeft = Offset(w * 0.16f, h * 0.20f),
                size = Size(w * 0.68f, h * 0.76f),
                cornerRadius = CornerRadius(6.dp.toPx()),
                style = Stroke(width = 1.dp.toPx()),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "拾光",
                style = MaterialTheme.typography.titleMedium,
                color = ShiguangColors.Chalk,
                letterSpacing = 2.sp,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Menu",
                style = MaterialTheme.typography.labelSmall,
                color = ShiguangColors.Chalk.copy(alpha = 0.72f),
            )
        }
    }
}

/**
 * 一块吊着的小黑板。高度自适应（min 72dp + 文本内边距），大字号时板跟着长；
 * testTag 与语义 contentDescription / role 保留 P7 的口径（`doorEntryTag(label)`）。
 */
@Composable
private fun DoorEntry(label: String, onClick: () -> Unit) {
    val string = MaterialTheme.colorScheme.secondary
    val board = ShiguangColors.Blackbord
    val rim = MaterialTheme.colorScheme.outline.copy(alpha = 0.40f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .testTag(doorEntryTag(label))
            .semantics {
                contentDescription = label
                role = Role.Button
            }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val boardTop = h * 0.20f
            val boardBottom = h * 0.98f
            val left = w * 0.16f
            val right = w * 0.84f
            // 吊绳 + 两颗钉（黑板从上往下挂着）
            drawLine(string.copy(alpha = 0.65f), Offset(w * 0.32f, 2.dp.toPx()), Offset(left + (right - left) * 0.18f, boardTop), strokeWidth = 1.dp.toPx())
            drawLine(string.copy(alpha = 0.65f), Offset(w * 0.68f, 2.dp.toPx()), Offset(left + (right - left) * 0.82f, boardTop), strokeWidth = 1.dp.toPx())
            drawCircle(string, radius = 1.6.dp.toPx(), center = Offset(w * 0.32f, 2.dp.toPx()))
            drawCircle(string, radius = 1.6.dp.toPx(), center = Offset(w * 0.68f, 2.dp.toPx()))
            // 粉笔板面
            drawRoundRect(
                color = board,
                topLeft = Offset(left, boardTop),
                size = Size(right - left, boardBottom - boardTop),
                cornerRadius = CornerRadius(5.dp.toPx()),
            )
            drawRoundRect(
                color = rim,
                topLeft = Offset(left, boardTop),
                size = Size(right - left, boardBottom - boardTop),
                cornerRadius = CornerRadius(5.dp.toPx()),
                style = Stroke(width = 1.dp.toPx()),
            )
            // 板槽（粉笔灰）
            drawLine(
                color = rim.copy(alpha = 0.55f),
                start = Offset(left + 6.dp.toPx(), boardBottom - 3.dp.toPx()),
                end = Offset(right - 6.dp.toPx(), boardBottom - 3.dp.toPx()),
                strokeWidth = 1.5.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.displaySmall,
            color = ShiguangColors.Chalk,
            letterSpacing = 2.sp,
            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
        )
    }
}
