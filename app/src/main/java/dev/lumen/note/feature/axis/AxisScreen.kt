package dev.lumen.note.feature.axis

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.lumen.note.ShiguangApp
import dev.lumen.note.core.design.TimeFormat
import dev.lumen.note.core.design.VineBucketUi
import dev.lumen.note.core.design.VineLayout
import dev.lumen.note.core.design.VinePeriod
import dev.lumen.note.core.design.VineZoom
import dev.lumen.note.core.design.drawBostonIvyLeaf
import dev.lumen.note.core.design.drawIvyNode
import dev.lumen.note.core.design.drawIvyTendril
import dev.lumen.note.core.design.drawIvyTimelineVine
import dev.lumen.note.core.design.isolatedDrawLayer
import dev.lumen.note.core.design.paperGrain
import dev.lumen.note.core.design.swipeRightTo
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.core.model.ItemRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** 时光轴页的状态：全部未删除条目（不受时光流当前盒子/搜索影响）。 */
data class AxisUiState(val items: List<Item> = emptyList())

/** 时光轴页的 ViewModel（P7：从原右侧抽屉的 `allItems` 独立出来）。 */
class AxisViewModel(private val items: ItemRepository) : ViewModel() {

    val uiState: StateFlow<AxisUiState> = items.observeRecent()
        .map { AxisUiState(items = it) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = AxisUiState(),
        )

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) as ShiguangApp
                AxisViewModel(app.container.itemRepository)
            }
        }
    }
}

/**
 * 「时光轴」独立页面（P7）。
 *
 * 用户的原话：*「点击时光轴再跳转到时光轴页面」* + *「上方的时间部分…做一个收折」*。
 * 所以原来右侧抽屉里的藤蔓时间轴整块搬到这里，并新增：
 * - 顶栏「返回」+ 标题「时光轴」；
 * - **时间筛选收折**：默认收起，只一行摘要（当前时间范围 + 缩放）；点「展开」才出现
 *   时间 / 缩放两组选项，点「收起」折回去。
 *
 * 原抽屉的底部「盒子 / 设置」入口不再在这里：它们现在是左侧玻璃门菜单的二级项。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AxisScreen(
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    viewModel: AxisViewModel = viewModel(factory = AxisViewModel.Factory),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // 1.1.0：左→右滑 = 返回（与主页面打开左侧菜单同一个方向；统一手势层，见 Gestures.kt）。
    Box(modifier = Modifier.fillMaxSize().swipeRightTo(onBack)) {
        Scaffold(
            modifier = Modifier.fillMaxSize().paperGrain(
                color = MaterialTheme.colorScheme.onBackground,
            ),
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = "时光轴",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    },
                    navigationIcon = {
                        TextButton(onClick = onBack) {
                            Text("返回", style = MaterialTheme.typography.bodyMedium)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                )
            },
        ) { padding ->
            AxisBody(
                items = state.items,
                onOpenItem = onOpenItem,
                modifier = Modifier.padding(padding),
            )
        }
    }
}

/**
 * 时光轴的主体（可单测：不依赖 ViewModel / Room）。
 *
 * 三件事在这一屏同时发生：
 * 1. **它是一张时间轴**：按时间串起丢进来的东西（藤蔓主干 + 银杏叶节点 + 两侧条目）；
 * 2. **时间筛选可收折**：默认折起，[filterOpen] 为真时展开 `SelectorRows`；
 * 3. **折叠**：同一段超过 4 条折成 3 条 +「还有 N 条」（沿用 P6 的 `VineLayout`）。
 *
 * 为什么主干画在**每一段自己身上**而不是整页一根：
 * 列表会滚动，一根画在滚动区之外的藤不可能跟着内容走。每段从 `-2f` 画到 `size.height + 2f`，
 * 相邻两段的端点在视觉上接住，看起来仍是连续的一根。
 */
@Composable
fun AxisBody(
    items: List<Item>,
    onOpenItem: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var period by rememberSaveable { mutableStateOf(VinePeriod.ALL) }
    var zoom by rememberSaveable { mutableStateOf(VineZoom.DAY) }
    var filterOpen by rememberSaveable { mutableStateOf(false) }
    var expandedKeys by remember { mutableStateOf(emptySet<String>()) }

    // `now()` 只取一次：页面开着时若跨过午夜，标签忽然从「今天」变成「昨天」
    // 比停在打开那一刻的标签更让人困惑。
    // P15：键原来写成 `remember(items)`——每次数据变化都会重取 now 并让下面整个
    // `buildState` 的 remember 失效（审计 F8）。改成无键 remember，真的只取一次。
    val nowMillis = remember { System.currentTimeMillis() }

    val state = remember(items, period, zoom, expandedKeys, nowMillis) {
        VineLayout.buildState(
            items = items,
            period = period,
            zoom = zoom,
            expandedKeys = expandedKeys,
            nowMillis = nowMillis,
        )
    }

    Box(modifier = modifier.fillMaxSize()) {
        // 衬底的两片爬山虎叶（1.1.0：取代银杏叶，与主列表/门上的藤蔓同一套叶形）。
        IvyBackdrop()

        Column(modifier = Modifier.fillMaxSize()) {
            Text(
                text = "全部 · ${state.total} 条",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, top = 4.dp),
            )

            FilterFold(
                period = period,
                zoom = zoom,
                open = filterOpen,
                onToggle = { filterOpen = !filterOpen },
                onPeriod = {
                    period = it
                    expandedKeys = emptySet()
                },
                onZoom = {
                    zoom = it
                    expandedKeys = emptySet()
                },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            if (state.buckets.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (items.isEmpty()) "还没有东西进来。" else "这个范围里没有东西，把时间放宽一点。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(bottom = 8.dp),
                ) {
                    items(state.buckets, key = { it.bucket.key }) { ui ->
                        VineBucketRow(
                            ui = ui,
                            onOpenItem = onOpenItem,
                            onToggleExpand = {
                                val key = ui.bucket.key
                                expandedKeys = if (key in expandedKeys) {
                                    expandedKeys - key
                                } else {
                                    expandedKeys + key
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

/**
 * 「时间筛选」的收折条（P7）。
 *
 * 默认 [open] = false：只有一行摘要 + 「展开」；
 * 点开才出现 `SelectorRows`（时间 / 缩放两排选项），并换成「收起」。
 * 收折状态用 `rememberSaveable`：转屏 / 回退再进来，别把用户的选择丢了。
 */
@Composable
private fun FilterFold(
    period: VinePeriod,
    zoom: VineZoom,
    open: Boolean,
    onToggle: () -> Unit,
    onPeriod: (VinePeriod) -> Unit,
    onZoom: (VineZoom) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "时间筛选 · ${period.label()} · ${zoom.label()}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.weight(1f))
            TextButton(onClick = onToggle) {
                Text(
                    text = if (open) "收起" else "展开",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        if (open) {
            SelectorRows(period = period, zoom = zoom, onPeriod = onPeriod, onZoom = onZoom)
        }
    }
}

/** 两片大爬山虎叶的衬底。位置刻意偏出边界，只露出一部分，像纸上的水印。 */
@Composable
private fun IvyBackdrop() {
    val scheme = MaterialTheme.colorScheme
    val fill = scheme.primary.copy(alpha = 0.065f)
    val stroke = scheme.outline.copy(alpha = 0.22f)
    val shade = scheme.scrim.copy(alpha = 0.10f)
    val highlight = scheme.secondary.copy(alpha = 0.18f)
    val tendril = scheme.outline.copy(alpha = 0.17f)
    Canvas(modifier = Modifier.fillMaxSize().isolatedDrawLayer()) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val line = 1.dp.toPx()

        // 左下：一片大叶 + 伴生小叶 + 一条卷须，作为纸面的水印。
        drawIvyTendril(
            start = Offset(-w * 0.02f, h * 0.76f),
            reach = w * 0.20f,
            lift = w * 0.12f,
            dirX = 1f,
            dirY = -1f,
            color = tendril.copy(alpha = 0.14f),
            strokeWidth = line,
        )
        drawBostonIvyLeaf(
            center = Offset(w * 0.08f, h * 0.88f),
            radius = w * 0.30f,
            rotationDeg = -32f,
            fill = fill,
            stroke = stroke,
            strokeWidth = line,
            shade = shade,
            highlight = highlight,
        )
        drawBostonIvyLeaf(
            center = Offset(w * 0.22f, h * 0.98f),
            radius = w * 0.13f,
            rotationDeg = 36f,
            fill = fill.copy(alpha = 0.044f),
            stroke = stroke.copy(alpha = 0.14f),
            strokeWidth = line * 0.9f,
            shade = shade,
            highlight = highlight,
        )

        // 右上：另一片大叶 + 伴生小叶 + 一条反卷的须。
        drawBostonIvyLeaf(
            center = Offset(w * 0.96f, h * 0.14f),
            radius = w * 0.22f,
            rotationDeg = 148f,
            fill = fill.copy(alpha = 0.05f),
            stroke = stroke.copy(alpha = 0.16f),
            strokeWidth = line,
            shade = shade,
            highlight = highlight,
        )
        drawBostonIvyLeaf(
            center = Offset(w * 0.82f, h * 0.055f),
            radius = w * 0.10f,
            rotationDeg = 208f,
            fill = fill.copy(alpha = 0.04f),
            stroke = stroke.copy(alpha = 0.12f),
            strokeWidth = line * 0.86f,
            shade = shade,
            highlight = highlight,
        )
        drawIvyTendril(
            start = Offset(w * 0.86f, h * 0.19f),
            reach = w * 0.09f,
            lift = w * 0.05f,
            dirX = -1f,
            dirY = 1f,
            color = tendril.copy(alpha = 0.12f),
            strokeWidth = line * 0.82f,
        )
    }
}

/** 时间筛选与缩放。两行文字按钮，不做下拉菜单：只有两个维度，摊开更省一次点击。 */
@Composable
private fun SelectorRows(
    period: VinePeriod,
    zoom: VineZoom,
    onPeriod: (VinePeriod) -> Unit,
    onZoom: (VineZoom) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "时间",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 4.dp),
            )
            VinePeriod.entries.forEach { option ->
                ChipButton(
                    text = option.label(),
                    selected = option == period,
                    onClick = { onPeriod(option) },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "缩放",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 4.dp),
            )
            VineZoom.entries.forEach { option ->
                ChipButton(
                    text = option.label(),
                    selected = option == zoom,
                    onClick = { onZoom(option) },
                )
            }
        }
    }
}

@Composable
private fun ChipButton(text: String, selected: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

/**
 * 时间轴上的一段。
 *
 * 结构：段标题坐在藤蔓节点上 → 可见条目左右交替 → 折叠提示居中。
 * 「左右交替」是「为两边都显示，藤蔓居中」的落点：偶数位走左边、奇数位走右边，
 * 于是主干两侧始终都有内容，视觉上才是「藤上挂的东西」，而不是「左边一列 + 中间一条线」。
 */
@Composable
private fun VineBucketRow(
    ui: VineBucketUi,
    onOpenItem: (String) -> Unit,
    onToggleExpand: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val stem = scheme.onSurfaceVariant.copy(alpha = 0.64f)
    val leafFill = scheme.primary.copy(alpha = 0.30f)
    val leafStroke = scheme.primary.copy(alpha = 0.80f)
    val leafShade = scheme.scrim.copy(alpha = 0.34f)
    val leafHighlight = scheme.secondary.copy(alpha = 0.32f)
    val leafAccent = scheme.secondary.copy(alpha = 0.58f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            // P14：整段藤蔓（每段 2~8 片叶的多层 Path）单独成层——滚动/任何 tick 不再重录。
            .isolatedDrawLayer()
            .drawBehind {
                val cx = size.width / 2f
                drawIvyTimelineVine(
                    top = Offset(cx, -2f),
                    bottom = Offset(cx, size.height + 2f),
                    stemColor = stem,
                    leafFill = leafFill,
                    leafStroke = leafStroke,
                    shade = leafShade,
                    highlight = leafHighlight,
                    accent = leafAccent,
                    width = 2.3.dp.toPx(),
                    waves = 3,
                    amplitude = 4.dp.toPx(),
                )
            },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = ui.bucket.label,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .isolatedDrawLayer()
                        .drawBehind {
                            drawIvyNode(
                                center = Offset(size.width / 2f, size.height / 2f),
                                radius = 15.dp.toPx(),
                                fill = leafFill,
                                stroke = leafStroke,
                                strokeWidth = 1.15.dp.toPx(),
                                shade = leafShade,
                                highlight = leafHighlight,
                            )
                        }
                        .padding(horizontal = 18.dp, vertical = 4.dp),
                )
            }

            ui.visibleItems.forEachIndexed { index, item ->
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    if (index % 2 == 0) {
                        VineItemCard(
                            item = item,
                            modifier = Modifier.weight(1f).padding(start = 10.dp, end = 8.dp),
                            onOpenItem = onOpenItem,
                        )
                        Spacer(modifier = Modifier.weight(1f))
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                        VineItemCard(
                            item = item,
                            modifier = Modifier.weight(1f).padding(start = 8.dp, end = 10.dp),
                            onOpenItem = onOpenItem,
                        )
                    }
                }
            }

            if (ui.hidden > 0 || ui.expanded) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    TextButton(onClick = onToggleExpand) {
                        Text(
                            text = if (ui.expanded) "收起" else "还有 ${ui.hidden} 条",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VineItemCard(item: Item, modifier: Modifier, onOpenItem: (String) -> Unit) {
    Surface(
        onClick = { onOpenItem(item.id) },
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            Text(
                text = item.displayTitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${TimeFormat.clock(item.createdAt)} · ${kindLabel(item)}",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 时光轴内部的类型标签。比列表行窄一档：半屏宽度里放不下站点名。 */
private fun kindLabel(item: Item): String = when (item.kind) {
    ItemKind.NOTE -> "便签"
    ItemKind.WEB -> "网页"
    ItemKind.RSS -> "订阅"
}

private fun VinePeriod.label(): String = when (this) {
    VinePeriod.ALL -> "全部"
    VinePeriod.TODAY -> "今天"
    VinePeriod.WEEK -> "7 天"
    VinePeriod.MONTH -> "30 天"
}

private fun VineZoom.label(): String = when (this) {
    VineZoom.HOUR -> "时"
    VineZoom.DAY -> "日"
    VineZoom.MONTH -> "月"
}
