package dev.lumen.note.feature.menu

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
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

/** 左侧玻璃门菜单的 testTag。 */
const val GLASS_DOOR_MENU_TAG = "glass-door-menu"

/** 三个门牌入口各自的 testTag：`door-entry-时光轴` 等。 */
fun doorEntryTag(label: String): String = "door-entry-$label"

/**
 * 左侧半屏「玻璃门」二级菜单（P7）。
 *
 * 用户当场纠正的口径（原话）：**「停停停，不是收进时光轴 是新建一个左侧半屏菜单，
 * 菜单的ui样式是玻璃门，门上有字迹（这个你也得设计一个字体），点击进行跳转，
 * 比如说点击时光轴再跳转到时光轴页面，从上往下依次排序作为二级菜单栏」**。
 *
 * 所以这一屏不是抽屉里的一个列表，而是**一扇门**：
 *
 * - 薄涂风格的玻璃门（咖啡厅门）：门框 + 玻璃芯 + 两道斜高光 + 右侧门把手 + 左侧合页。
 *   不是毛玻璃（毛玻璃要 blur，Android 上要 RenderEffect，Robolectric 也测不了；
 *   用户说的是「薄涂」——用细线浅色画出来的玻璃）。
 * - **门上的字就是入口**：普通 `Text`（主题的衬线字体，跟全站标题一致）
 *   从上往下排「时光轴 / 盒子 / 设置」，点哪去哪。
 *   P8：P7 曾用 `DoorFont` 在 Canvas 上手画笔画字（每个字是折线），真机反馈
 *   「恐怖谷效应」「非常惊悚」——自绘骨架字不像字。现在直接用系统的衬线字。
 * - 语义树：每个入口有 `contentDescription = 标签`（读屏念得出）、`role = Button`。
 *
 * 宽度由外层（`ModalDrawerSheet` 的 `fillMaxWidth(0.5f)`）给——半屏。
 */
@Composable
fun GlassDoorMenu(
    onOpenTimeline: () -> Unit,
    onOpenBoxes: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    /** P9：订阅页（二级菜单里单独列出的一位）。默认空 lambda：P7 的旧调用点不用改。 */
    onOpenSubscriptions: () -> Unit = {},
) {
    val edge = MaterialTheme.colorScheme.outline
    val glassFill = MaterialTheme.colorScheme.primary.copy(alpha = 0.05f)
    val shine = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    val grain = edge.copy(alpha = 0.16f)
    val brass = MaterialTheme.colorScheme.secondary

    Box(modifier = modifier.fillMaxSize().testTag(GLASS_DOOR_MENU_TAG)) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height

            // ---- 门框：外框 + 内框（两道线才像有厚度的木框）+ 木纹 ----
            drawRoundRect(
                color = edge.copy(alpha = 0.55f),
                topLeft = Offset(w * 0.06f, h * 0.02f),
                size = Size(w * 0.88f, h * 0.96f),
                cornerRadius = CornerRadius(10.dp.toPx()),
                style = Stroke(width = 2.dp.toPx()),
            )
            drawRoundRect(
                color = edge.copy(alpha = 0.30f),
                topLeft = Offset(w * 0.095f, h * 0.04f),
                size = Size(w * 0.81f, h * 0.92f),
                cornerRadius = CornerRadius(8.dp.toPx()),
                style = Stroke(width = 1.dp.toPx()),
            )
            // 木纹：左右框各 4 条短波浪线（P9 质感细化）
            for (i in 0 until 4) {
                val y = h * (0.16f + i * 0.19f)
                val wave = Path().apply {
                    moveTo(w * 0.072f, y)
                    quadraticTo(w * 0.082f, y - h * 0.025f, w * 0.076f, y + h * 0.04f)
                }
                drawPath(wave, grain, style = Stroke(width = 1.dp.toPx()))
                drawPath(
                    Path().apply {
                        moveTo(w * 0.918f, y)
                        quadraticTo(w * 0.928f, y - h * 0.025f, w * 0.922f, y + h * 0.04f)
                    },
                    grain,
                    style = Stroke(width = 1.dp.toPx()),
                )
            }

            // ---- 玻璃芯：竖向渐变（上淡下浓）而不是一块平色 ----
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(glassFill.copy(alpha = 0.035f), glassFill.copy(alpha = 0.11f), glassFill.copy(alpha = 0.04f)),
                    startY = h * 0.06f,
                    endY = h * 0.94f,
                ),
                topLeft = Offset(w * 0.12f, h * 0.06f),
                size = Size(w * 0.76f, h * 0.88f),
                cornerRadius = CornerRadius(8.dp.toPx()),
            )
            // 门楣横档线 + 门下踢脚板（两条细线）
            drawLine(
                color = edge.copy(alpha = 0.18f),
                start = Offset(w * 0.12f, h * 0.145f),
                end = Offset(w * 0.88f, h * 0.145f),
                strokeWidth = 1.dp.toPx(),
            )
            drawRoundRect(
                color = edge.copy(alpha = 0.14f),
                topLeft = Offset(w * 0.16f, h * 0.905f),
                size = Size(w * 0.68f, h * 0.035f),
                cornerRadius = CornerRadius(4.dp.toPx()),
            )

            // 两道斜向高光（和 P6 横杆门铃的窗玻璃同一手法）+ 一小段第三道
            drawLine(
                color = shine,
                start = Offset(w * 0.20f, h * 0.80f),
                end = Offset(w * 0.46f, h * 0.10f),
                strokeWidth = 5.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawLine(
                color = shine.copy(alpha = 0.4f),
                start = Offset(w * 0.30f, h * 0.84f),
                end = Offset(w * 0.52f, h * 0.16f),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawLine(
                color = shine.copy(alpha = 0.22f),
                start = Offset(w * 0.56f, h * 0.80f),
                end = Offset(w * 0.72f, h * 0.48f),
                strokeWidth = 1.2.dp.toPx(),
                cap = StrokeCap.Round,
            )

            // ---- 右侧门把手：黄铜（secondary）的底板 + 竖条 + 圆钮 + 一颗高光 ----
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

            // 左侧合页：两颗小圆 + 外圈（像螺钉头）
            repeat(2) { i ->
                val cy = if (i == 0) h * 0.22f else h * 0.78f
                drawCircle(color = edge.copy(alpha = 0.45f), radius = 3.2.dp.toPx(), center = Offset(w * 0.08f, cy), style = Stroke(width = 1.dp.toPx()))
                drawCircle(color = edge.copy(alpha = 0.5f), radius = 1.6.dp.toPx(), center = Offset(w * 0.08f, cy))
            }
            // 四角的小螺钉（质感的末梢）
            listOf(
                Offset(w * 0.075f, h * 0.055f), Offset(w * 0.925f, h * 0.055f),
                Offset(w * 0.075f, h * 0.945f), Offset(w * 0.925f, h * 0.945f),
            ).forEach { p ->
                drawCircle(edge.copy(alpha = 0.25f), radius = 1.1.dp.toPx(), center = p)
            }
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Top,
        ) {
            Spacer(Modifier.height(36.dp))
            // 门牌：「拾光」用主题衬线字（P8：不再用手画的 DoorFont 笔画字）。
            Text(
                text = "拾光",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                letterSpacing = 2.sp,
                modifier = Modifier.semantics { contentDescription = "门牌 拾光" },
            )
            Spacer(Modifier.height(28.dp))

            // 从上到下：时光轴 → 订阅 → 盒子 → 设置（P9 在 P7 的三项里加了「订阅」）。
            DoorEntry(label = "时光轴", onClick = onOpenTimeline)
            DoorEntry(label = "订阅", onClick = onOpenSubscriptions)
            DoorEntry(label = "盒子", onClick = onOpenBoxes)
            DoorEntry(label = "设置", onClick = onOpenSettings)
        }
    }
}

@Composable
private fun DoorEntry(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag(doorEntryTag(label))
            .semantics {
                contentDescription = label
                role = Role.Button
            }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.displaySmall,
            color = MaterialTheme.colorScheme.onSurface,
            letterSpacing = 2.sp,
        )
    }
}
