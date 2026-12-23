package dev.lumen.note.core.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * 盒子芯片（[[D-005]] §8.4 屏幕 1 的「盒子横条」）。
 *
 * 刻意只接受原始类型（名字、计数、颜色、是否选中）而不接受 `Category`：
 * 这个组件同时被「时光流顶部筛选条」和「盒子页网格」用，两处需要的字段不一样；
 * 传领域模型会把两处的耦合写死。
 *
 * [modifier] 是关键接缝——时光流把 `dragAndDropTarget` 挂在这里，
 * 盒子页则什么都不挂。组件本身不关心拖拽，也就不需要 import 拖拽 API。
 *
 * 选中态用「淡色底 + 同色描边」而不是实心填充：莫兰迪底色本身饱和度低，
 * 实心块在小屏上会显得太重，与「朴素」的定位冲突（[[D-005]] §8.3）。
 */
@Composable
fun BoxChip(
    name: String,
    count: Int,
    color: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** 拖拽悬停时的高亮。默认 false；只有作为落点的芯片会传 true。 */
    highlighted: Boolean = false,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = when {
            highlighted -> color.copy(alpha = 0.32f)
            selected -> color.copy(alpha = 0.20f)
            else -> MaterialTheme.colorScheme.surface
        },
        border = BorderStroke(
            width = if (highlighted) 2.dp else 1.dp,
            color = if (selected || highlighted) color else MaterialTheme.colorScheme.outlineVariant,
        ),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(color, CircleShape),
            )
            Text(
                text = name,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            // 计数用 tnum：横条里一排计数上下对齐，不等宽时 1 和 11 的宽度差会让文字抖动。
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
