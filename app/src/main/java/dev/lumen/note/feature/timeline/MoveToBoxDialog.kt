package dev.lumen.note.feature.timeline

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.lumen.note.core.design.BoxChipUi
import dev.lumen.note.core.design.boxColorOf

/**
 * 「移入盒子…」列表（[[D-005]] §8.5 的第二条交互）。
 *
 * 这是拖拽的**等价入口**，不是降级方案：长列表里要先把条目滚到顶部才能拖到盒子横条，
 * 而对话框在任何滚动位置都只有一次点击的距离；读屏用户也拿不到拖拽。
 *
 * 当前所在的盒子会标一个「当前」，而不是禁用它：禁用后用户会以为「点了没反应」，
 * 标出来才能说明「你现在就在这儿」。
 */
@Composable
fun MoveToBoxDialog(
    itemTitle: String,
    boxes: List<BoxChipUi>,
    currentCategoryId: String?,
    onDismiss: () -> Unit,
    onPick: (categoryId: String?, boxName: String?) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("移入盒子", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = itemTitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            // 高度上限 + LazyColumn：盒子可能有几十个，不限高会顶出屏幕。
            LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                item(key = "uncategorized") {
                    BoxRow(
                        name = "未分类",
                        count = null,
                        color = null,
                        current = currentCategoryId == null,
                        onClick = {
                            onPick(null, null)
                            onDismiss()
                        },
                    )
                }
                if (boxes.isNotEmpty()) {
                    item(key = "divider") {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                }
                items(boxes, key = { it.id }) { box ->
                    BoxRow(
                        name = box.name,
                        count = box.count,
                        color = boxColorOf(box.colorKey),
                        current = currentCategoryId == box.id,
                        onClick = {
                            onPick(box.id, box.name)
                            onDismiss()
                        },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun BoxRow(
    name: String,
    count: Int?,
    color: Color?,
    current: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 未分类没有专属色，用一条浅灰表示「不属于任何盒子」。
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color ?: MaterialTheme.colorScheme.outline),
        )
        Text(
            text = name,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (count != null) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (current) {
            Text(
                text = "当前",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
