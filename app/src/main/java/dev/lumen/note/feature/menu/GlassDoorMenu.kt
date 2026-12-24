package dev.lumen.note.feature.menu

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lumen.note.core.design.doorBackdrop
import dev.lumen.note.core.design.doorInk
import dev.lumen.note.core.design.drawHangingPlaque
import dev.lumen.note.core.design.isolatedDrawLayer
import dev.lumen.note.ui.theme.ShiguangColors
import dev.lumen.note.ui.theme.ShiguangFonts

/** 左侧玻璃门菜单的 testTag。 */
const val GLASS_DOOR_MENU_TAG = "glass-door-menu"

/** 每个门牌入口各自的 testTag：`door-entry-时光轴` 等。 */
fun doorEntryTag(label: String): String = "door-entry-$label"

/** P14：门牌（收窄后的 56dp 小黑板）与它的两个字号——`P14LayerTest` 守住口径。 */
internal const val DOOR_PLAQUE_MIN_HEIGHT_DP = 56
internal const val DOOR_PLAQUE_TITLE_SP = 16f
internal const val DOOR_PLAQUE_MENU_SP = 10f

/**
 * 左侧半屏「玻璃门」二级菜单（P7；按参考图做的视觉还原）。
 *
 * 按用户要求「按照示意图建模，不考虑简化」把参考图的 Conservatory Door 尽量还原：
 * - 背景是一扇旧式木框玻璃门（木框线脚、3×4 窗格、下木裙板、左侧黄铜把手、右侧合页、
 *   木纹/旧漆高光；浅色奶油/灰木、深色深木 + 玻璃透暖黄光）；
 * - 右上沿门头爬到右门梃的波士顿常春藤（卷须 + 成簇五裂叶，叶片带叶柄接回主藤）；
 * - 门中央直接贴一块收窄的小黑板门牌：「拾光」+ 很小的「Menu」（P13：去吊绳/挂钉、
 *   字号收小；P14：字改 ShiguangFonts.Hand 手写体（Ma Shan Zheng））；
 * - 四块吊挂黑板入口保留「时光轴 / 订阅 / 盒子 / 设置」，高度自适应、整列纵向滚动。
 *
 * 状态栏遮挡：抽屉由 TimelinesScreen 的 `ModalDrawerSheet(windowInsets = WindowInsets(0))` 给出，
 * 内容从屏幕顶开始——门牌因此会被系统状态栏压住（真机截图）。这里用
 * `Modifier.statusBarsPadding()`（Compose 的 WindowInsets 系统 insets）把整列内容推到状态栏
 * 下方；门的背景画布不跟着缩，仍铺满抽屉。
 *
 * 门背景是静态层：在 `doorBackdrop` 里用 `drawWithCache` + `ImageBitmap` 烘成位图缓存，
 * 滚动/重组时只贴图（P13 前与 PaperGrain.kt 同一套写法；PaperGrain 已改 Modifier.Node，
 * 门这里仍用 drawWithCache + remember(ink)）。
 *
 * P13 主题切换：门背景的位图缓存必须跟着深浅主题刷新（用户真机出现「半边旧色」）。
 * 这里用 `key(dark)` 只重建这一枚无状态的背景 Canvas（不重建 Column / 滚动状态 / 导航），
 * 并用 `remember(ink)` 把同色板下的 modifier 留住（`DoorInk` 是 data class，按值比较），
 * 所以抽屉动画/重组帧不会反复重烘位图；深浅切换时色板不同，才重建缓存。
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
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val ink = doorInk(dark)

    Box(modifier = modifier.fillMaxSize().testTag(GLASS_DOOR_MENU_TAG)) {
        // 同色板重组（抽屉动画帧、滚动引起的重组）复用同一个门背景 modifier，不重烘位图；
        // dark 翻转时 key 组重建 + ink 按值变化，一起保证门背景换成新主题。
        val backdrop = remember(ink) { Modifier.matchParentSize().isolatedDrawLayer().doorBackdrop(ink) }
        key(dark) {
            Canvas(modifier = backdrop) {
                // 整扇门（木框/玻璃/爬山虎）已烘进 doorBackdrop 的位图缓存；这里不再逐帧画路径。
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                // 抽屉自身 windowInsets=0，这里补上系统状态栏高度，避免门牌被状态栏裁掉/压住。
                // 额外 16dp 的顶距是兜底：万一某些设备/测试环境拿不到状态栏 insets，
                // 加上 Spacer(8dp) 与门牌木框上沿，门牌板面仍落在状态栏（约 36dp）下方。
                .statusBarsPadding()
                .padding(top = 16.dp)
                .padding(horizontal = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Top,
        ) {
            Spacer(Modifier.heightIn(min = 8.dp))
            DoorPlaque()
            Spacer(Modifier.heightIn(min = 12.dp))

            // 从上到下：时光轴 → 订阅 → 盒子 → 设置；每块是一块吊着的小黑板。
            DoorEntry(label = "时光轴", onClick = onOpenTimeline)
            Spacer(Modifier.heightIn(min = 8.dp))
            DoorEntry(label = "订阅", onClick = onOpenSubscriptions)
            Spacer(Modifier.heightIn(min = 8.dp))
            DoorEntry(label = "盒子", onClick = onOpenBoxes)
            Spacer(Modifier.heightIn(min = 8.dp))
            DoorEntry(label = "设置", onClick = onOpenSettings)
            Spacer(Modifier.heightIn(min = 24.dp))
        }
    }
}

/**
 * 门中央的小黑板门牌（P13 用户原话：「保留一个小黑板（收窄一些黑板的高，使用较小的字体）
 * 使用手写体直接写在门上即可」）：「拾光」+ 很小的 Menu。
 *
 * 语义保留 contentDescription = "门牌 拾光"（P7/P8 测试口径）；P14 起主字「拾光」用门牌
 * 专用的 [ShiguangFonts.Hand] 手写体（Ma Shan Zheng，1.3.0 的 WenKai 不被认作手写体；
 * 拉丁小字 Menu 仍用 WenKai，Ma Shan Zheng 的拉丁字形太草）；
 * 高度从 80dp 收到 56dp，主字 16sp，Menu 10sp。门牌底板（drawHangingPlaque）不再画吊绳/挂钉。
 */
@Composable
private fun DoorPlaque() {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val ink = doorInk(dark)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = DOOR_PLAQUE_MIN_HEIGHT_DP.dp)
            .semantics { contentDescription = "门牌 拾光" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.matchParentSize().isolatedDrawLayer()) {
            drawHangingPlaque(ink)
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = "拾光",
                // P14：门牌字改手写体 ShiguangFonts.Hand（Ma Shan Zheng，用户「未换为手写字体」）。
                // 字号沿用 1.3.0 的 16sp / 21sp 行高（收窄后的黑板不顶框）。
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = ShiguangFonts.Hand,
                    fontSize = DOOR_PLAQUE_TITLE_SP.sp,
                    lineHeight = 21.sp,
                ),
                color = ShiguangColors.Chalk,
                letterSpacing = 2.sp,
            )
            Text(
                text = "Menu",
                // 「Menu」是拉丁字母：Ma Shan Zheng 的拉丁字形在 10sp 下太草、难读，所以小字
                // 仍用标题族 WenKai（中文主体「拾光」才是用户要的「手写体」）。
                style = MaterialTheme.typography.titleSmall.copy(
                    fontSize = DOOR_PLAQUE_MENU_SP.sp,
                    lineHeight = 12.sp,
                ),
                color = ShiguangColors.Chalk.copy(alpha = 0.72f),
                letterSpacing = 2.5.sp,
            )
        }
    }
}

/**
 * 一块吊着的小黑板（带木框）。高度自适应（min 72dp + 文本内边距），大字号时板跟着长；
 * testTag 与语义 contentDescription / role 保留 P7/P9 的口径（`doorEntryTag(label)`）。
 */
@Composable
private fun DoorEntry(label: String, onClick: () -> Unit) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val ink = doorInk(dark)
    val cord = MaterialTheme.colorScheme.secondary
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
        Canvas(modifier = Modifier.matchParentSize().isolatedDrawLayer()) {
            val w = size.width
            val h = size.height
            val u = 1.dp.toPx()
            val boardTop = h * 0.17f
            val boardBottom = h * 0.97f
            val left = w * 0.14f
            val right = w * 0.86f
            val boardW = right - left
            val boardH = boardBottom - boardTop
            val frameT = 2.6f * u

            // 吊绳 + 两颗钉（黑板从上往下挂着）
            val pinL = Offset(w * 0.32f, 2.5f * u)
            val pinR = Offset(w * 0.68f, 2.5f * u)
            val eyeL = Offset(left + boardW * 0.16f, boardTop + 4f * u)
            val eyeR = Offset(right - boardW * 0.16f, boardTop + 4f * u)
            drawLine(ink.shad, Offset(pinL.x + u, pinL.y + u), Offset(eyeL.x + u, eyeL.y + u), strokeWidth = 1.4f * u)
            drawLine(ink.shad, Offset(pinR.x + u, pinR.y + u), Offset(eyeR.x + u, eyeR.y + u), strokeWidth = 1.4f * u)
            drawLine(cord.copy(alpha = 0.70f), pinL, eyeL, strokeWidth = 1.2f * u, cap = StrokeCap.Round)
            drawLine(cord.copy(alpha = 0.70f), pinR, eyeR, strokeWidth = 1.2f * u, cap = StrokeCap.Round)
            drawCircle(cord, radius = 1.7f * u, center = pinL)
            drawCircle(cord, radius = 1.7f * u, center = pinR)

            // 板后落影 + 木框（与门牌的框同一套颜色）
            drawRoundRect(
                color = ink.shad,
                topLeft = Offset(left + 1.4f * u, boardTop + 2.2f * u),
                size = Size(boardW, boardH),
                cornerRadius = CornerRadius(5f * u),
            )
            drawRoundRect(
                color = ink.plackFrame,
                topLeft = Offset(left, boardTop),
                size = Size(boardW, boardH),
                cornerRadius = CornerRadius(5f * u),
            )
            drawLine(
                color = ink.plackLight.copy(alpha = 0.55f),
                start = Offset(left + 3f * u, boardTop + 1.6f * u),
                end = Offset(right - 3f * u, boardTop + 1.6f * u),
                strokeWidth = 0.9f * u,
                cap = StrokeCap.Round,
            )
            // 粉笔板面
            drawRoundRect(
                color = ink.board,
                topLeft = Offset(left + frameT, boardTop + frameT),
                size = Size(boardW - frameT * 2f, boardH - frameT * 2f),
                cornerRadius = CornerRadius(3.6f * u),
            )
            drawRoundRect(
                color = ink.plackLight.copy(alpha = 0.30f),
                topLeft = Offset(left + frameT + 1.2f * u, boardTop + frameT + 1.2f * u),
                size = Size(boardW - frameT * 2f - 2.4f * u, boardH - frameT * 2f - 2.4f * u),
                cornerRadius = CornerRadius(3f * u),
                style = Stroke(width = 0.7f * u),
            )
            // 低对比的粉笔擦痕
            drawLine(
                color = ink.chalk.copy(alpha = 0.05f),
                start = Offset(left + frameT + 8f * u, boardTop + boardH * 0.30f),
                end = Offset(right - frameT - 10f * u, boardTop + boardH * 0.33f),
                strokeWidth = 3f * u,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = ink.chalk.copy(alpha = 0.04f),
                start = Offset(left + frameT + 12f * u, boardTop + boardH * 0.67f),
                end = Offset(right - frameT - 8f * u, boardTop + boardH * 0.70f),
                strokeWidth = 2.4f * u,
                cap = StrokeCap.Round,
            )
            // 板槽（粉笔灰）
            drawLine(
                color = ink.chalk.copy(alpha = 0.16f),
                start = Offset(left + frameT + 5f * u, boardBottom - frameT - 2f * u),
                end = Offset(right - frameT - 5f * u, boardBottom - frameT - 2f * u),
                strokeWidth = 1.5f * u,
                cap = StrokeCap.Round,
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.displaySmall,
            color = ShiguangColors.Chalk,
            letterSpacing = 2.sp,
            modifier = Modifier.padding(top = 9.dp, bottom = 2.dp),
        )
    }
}
