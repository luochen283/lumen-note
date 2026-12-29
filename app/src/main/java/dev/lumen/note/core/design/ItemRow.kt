package dev.lumen.note.core.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.lumen.note.core.model.CaptureState
import dev.lumen.note.core.model.GroupVineInfo
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemKind

/**
 * 时间戳（[[D-005]] §8.2）。
 *
 * `fontFeatureSettings = "tnum"` 让数字等宽：列表里一列时间上下对齐，
 * 不等宽时 `11:11` 比 `10:00` 窄，整列看起来会歪。
 */
@Composable
fun Timestamp(epochMillis: Long, modifier: Modifier = Modifier) {
    Text(
        text = TimeFormat.clock(epochMillis),
        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
        color = MaterialTheme.colorScheme.outline,
        modifier = modifier,
    )
}

/**
 * 时光流中的一行（[[D-005]] §8.4 屏幕 1）。
 *
 * 刻意**不显示正文全文**：列表只负责「让你认出这是哪一条」，两行足够；
 * 全文在详情页。这样即使一条便签有 200k 字，列表的测量开销也恒定。
 */
@Composable
fun ItemRow(
    item: Item,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * 「归类」入口（[[D-005]] §8.5 的列表路径）。
     *
     * 为 null 时不渲染按钮——预览与 UI 测试只关心展示，不该被迫传一个空 lambda。
     * 拖拽与这个入口最终调用同一个 ViewModel 方法，不是两套逻辑（[[D-006]] F8）。
     */
    onClassify: (() -> Unit)? = null,
    /** P9：有被关联的文档时在卡片底部留空档画「背后叠置的藤蔓」。 */
    linkedCount: Int = 0,
    /** P9：多选态。选中时的底色与边框。 */
    selected: Boolean = false,
    /**
     * 1.1.0：所在组的藤蔓信息（人数 / 锚点）。null = 不在任何组或组已不足两人。
     * 覆盖档由 `GroupVineInfo.vineLevel(item.id)` 算，不在这里再写一遍人数判断。
     */
    groupVine: GroupVineInfo? = null,
    /** 1.1.0：下方紧邻同组（列表显示顺序里）；在卡片底边露出一点藤蔓。 */
    connectedToNext: Boolean = false,
    /** 1.1.0：上方紧邻同组；在卡片顶边露出一点藤蔓。 */
    connectedFromPrev: Boolean = false,
    /**
     * P17 修复：卡片下方的留白归卡片自己所有（而不是 LazyColumn 的 spacedBy）。
     * 覆盖层按整块 Box 烘焙，只有把留白算进 Box，向下伸的藤才能越过留白、
     * 真正接到下一张卡向上伸的藤尖上，不再在间隙处断开。
     */
    bottomGutter: Dp = 0.dp,
) {
    val vineLevel = groupVine?.vineLevel(item.id) ?: 0
    val hasOverlay = vineLevel > 0 || connectedToNext || connectedFromPrev
    Box(modifier = Modifier.fillMaxWidth()) {
        // P17 修复：卡片下方留白归卡片自己，覆盖层（matchParentSize）才能把藤画进留白、
        // 与下一张卡向上伸的藤尖接上。
        Column {
            Surface(
                onClick = onClick,
                modifier = modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                // 1dp 细边、无阴影（[[D-005]] §8.3）。阴影在浅色莫兰迪底上显脏，
                // 用一条 outlineVariant 的分隔线代替层级感。
                border = BorderStroke(
                    1.dp,
                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                ),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(verticalAlignment = Alignment.Top) {
                        Text(
                            text = item.displayTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Timestamp(item.createdAt, Modifier.padding(start = 12.dp))
                    }

                    // P14：每条正文的 lineSequence 摘要只在 item 变时算一次，别每次重组重跑。
                    val preview = remember(item) { previewOf(item) }
                    if (preview.isNotBlank()) {
                        Text(
                            text = preview,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = kindLabel(item),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val state = stateLabel(item)
                        if (state != null) {
                            Text(
                                text = " · $state",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (item.pinned) {
                            Text(
                                text = " · 置顶",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        // 归类入口（[[D-005]] §8.5 的列表路径）。
                        // 用 Spacer 把按钮推到行尾，而不是给它 weight：
                        // weight 会让按钮吃掉剩余宽度，长标题行里的点击热区变得不可预测。
                        Spacer(Modifier.weight(1f))
                        if (onClassify != null) {
                            TextButton(
                                onClick = onClassify,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) {
                                Text(
                                    text = "移入盒子",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }

                    if (linkedCount > 0) {
                        LinkedVineStrip(linkedCount)
                    }
                }
            }
            if (bottomGutter > 0.dp) {
                Spacer(Modifier.height(bottomGutter))
            }
        }

        // 爬山虎覆盖与相邻连接画在卡片上层（不接收指针）。颜色取主题，不写死。
        if (hasOverlay) {
            val scheme = MaterialTheme.colorScheme
            val vineColor = scheme.primary
            val vineAccent = scheme.secondary
            val vineShade = scheme.scrim.copy(alpha = 0.36f)
            val vineHighlight = scheme.secondary.copy(alpha = 0.44f)
            val anchor = groupVine?.isAnchor(item.id) == true
            // F2：果子 0–2 枚按 item id 做 seed（同一张卡稳定，不闪）。
            val berrySeed = item.id.hashCode()
            val description = when {
                vineLevel > 0 -> "同组藤蔓覆盖 $vineLevel 档"
                connectedFromPrev -> "接上一张的藤蔓"
                else -> "接下一张的藤蔓"
            }
            // P15：整层烘 ImageBitmap（431 draw → 1 drawImage）+ remember 稳住 modifier、
            // 不让 drawWithCache 因 lambda 重建而每次重组重烘。P14 的 isolatedDrawLayer
            // 仍然留着（同层重录时不至于冒到根 layer）。
            val overlay = remember(
                vineLevel, anchor, connectedFromPrev, connectedToNext, bottomGutter,
                vineColor, vineAccent, vineShade, vineHighlight, berrySeed,
            ) {
                Modifier
                    .matchParentSize()
                    .isolatedDrawLayer()
                    .semantics { contentDescription = description }
                    .ivyCoverageLayer(
                        level = vineLevel,
                        anchor = anchor,
                        fromPrev = connectedFromPrev,
                        toNext = connectedToNext,
                        bottomGutter = bottomGutter,
                        color = vineColor,
                        accent = vineAccent,
                        shade = vineShade,
                        highlight = vineHighlight,
                        berrySeed = berrySeed,
                    )
            }
            Spacer(overlay)
        }
    }
}

/**
 * P9 关联文档的藤蔓徽标：在条目卡片正中间底部留 24dp 的「背后叠置藤蔓」。
 *
 * 三根藤线是叠起来的（后面两根更淡，像叠影），呼应「关联文档的显示使用藤蔓相连，
 * 为盒子正中间底部，关联后会空出大概 24px 左右的距离显示背后叠置的藤蔓」。
 * 语义上给一句 `contentDescription = "关联 N 篇"`，读屏也知道这里有关联。
 */
@Composable
private fun LinkedVineStrip(linkedCount: Int) {
    val main = MaterialTheme.colorScheme.primary
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 24.dp)
            .semantics { contentDescription = "关联 $linkedCount 篇" },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Canvas(modifier = Modifier.matchParentSize().isolatedDrawLayer()) {
            drawLinkedVineStack(count = linkedCount, color = main, strokeWidth = 1.4.dp.toPx())
        }
        Text(
            text = "关联 $linkedCount 篇",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 2.dp),
        )
    }
}

/** 预览文本：网页优先摘要，便签取正文（去掉首行标题避免重复）。 */
private fun previewOf(item: Item): String = when (item.kind) {
    ItemKind.NOTE -> item.body.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && it != item.title }
        .take(2)
        .joinToString(" ")
    ItemKind.WEB, ItemKind.RSS -> item.excerpt?.takeIf { it.isNotBlank() } ?: item.url.orEmpty()
}

private fun kindLabel(item: Item): String = when (item.kind) {
    ItemKind.NOTE -> "便签"
    ItemKind.WEB -> item.siteName?.takeIf { it.isNotBlank() } ?: "网页"
    ItemKind.RSS -> "订阅"
}

/** 抓取未完成/失败时才显示状态；成功的网页不额外加字，免得每行都挂一句废话。 */
private fun stateLabel(item: Item): String? = when (item.captureState) {
    CaptureState.PENDING -> "待抓取"
    CaptureState.FAILED -> item.errorMessage?.takeIf { it.isNotBlank() } ?: "抓取失败"
    CaptureState.OK, CaptureState.NONE -> null
}
