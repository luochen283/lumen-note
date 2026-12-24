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
 *   字号收小；P14：字改 ShiguangFonts.Hand 手写体（Ma Shan Zheng））——**唯一保留的黑板**；
 * - P15：除「拾光」门牌外，其余四块吊挂小黑板（板、木框、吊绳、挂钉）全部拆掉；
 *   「时光轴 / 订阅 / 盒子 / 设置」四个入口改成手写体 [ShiguangFonts.Hand] 直接写在
 *   门板上（透明可点热区，testTag / 语义不变）。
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

            // 从上到下：时光轴 → 订阅 → 盒子 → 设置；P15 起是直接写在门板上的手写体（无黑板）。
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

/** P15：门板上手写菜单入口的字号（30sp；纯文字，无黑板）。 */
internal const val DOOR_ENTRY_TEXT_SP = 30f

/** P15：手写菜单入口的整行点击热区最小高度（仍 72dp，与之前黑板行的热区口径一致）。 */
internal const val DOOR_ENTRY_MIN_HEIGHT_DP = 72

/**
 * P15：直接写在门板上的菜单入口。
 *
 * 用户第十一轮反馈原话：**「我要的是除了拾光的小黑板以外的小黑板都拆了，然后字是
 * 手写体直接写门板上」**。1.4.0 只改了门牌的字，四块入口仍是「吊挂小黑板」——
 * 这一轮把四块黑板（板面/木框/吊绳/挂钉/粉笔擦痕）整块删掉，只剩手写体
 * [ShiguangFonts.Hand] 的「时光轴 / 订阅 / 盒子 / 设置」直接写在门上。
 *
 * 可点热区仍是整行（min 72dp），testTag（[doorEntryTag]）、contentDescription 与
 * Role.Button 的口径不变，P7/P9/P12 的用例照旧。
 */
@Composable
private fun DoorEntry(label: String, onClick: () -> Unit) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    // 「直接写在门上」的墨色：浅色门上是深墨；深色门（暖光玻璃）上是粉笔白。
    val handInk = if (dark) {
        ShiguangColors.Chalk.copy(alpha = 0.92f)
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = DOOR_ENTRY_MIN_HEIGHT_DP.dp)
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
            style = MaterialTheme.typography.displaySmall.copy(
                fontFamily = ShiguangFonts.Hand,
                fontSize = DOOR_ENTRY_TEXT_SP.sp,
                lineHeight = 38.sp,
            ),
            color = handInk,
            letterSpacing = 2.sp,
        )
    }
}
