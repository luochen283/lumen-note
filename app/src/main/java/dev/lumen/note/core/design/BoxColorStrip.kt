package dev.lumen.note.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.lumen.note.core.model.BoxColors
import dev.lumen.note.ui.theme.ShiguangColors

/** 色条本体（可横滑的那一片）的 testTag。测试靠它在语义树里找到滚动容器。 */
const val BOX_COLOR_STRIP_TAG = "box-color-strip"

/**
 * 单个色块的 testTag。
 *
 * 色块只有颜色、没有文字，语义树里本来完全不可定位；`testTag` 是它唯一的抓手。
 * 测试靠它断言「第 8 个颜色滑出来之后真的可见」。
 */
fun boxColorSwatchTag(colorKey: String): String = "box-color-swatch-$colorKey"

/**
 * 盒子换色用的 8 个色块（[[D-005]] §8.1）。
 *
 * **P6 修的真机缺陷**：这里原本是一个不滚动的 `Row`。8 个色块 28dp + 7 个间隔 10dp
 * 共 294dp，而 `AlertDialog` 的 text 槽在多数机型上只有 ~280dp 宽——
 * 最后两个颜色被裁在屏幕外，而且**没法滑过去**（`Row` 不滚，手指左右拖什么也不会动）。
 * 用户报的「改色界面向右拖动时，色块不会滑动」就是这一条。
 *
 * 修法：横向滚动 + 每个色块带 testTag。加 testTag 是为了能在无设备时用
 * 「滑一下之后最后一个色块变成可见」这条断言把它钉住，而不是只靠肉眼。
 *
 * 色板本身是设计约束：只有这 8 色，不做自由取色（放开会让界面失去统一的莫兰迪气质）。
 */
@Composable
fun BoxColorStrip(
    current: String,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .testTag(BOX_COLOR_STRIP_TAG),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BoxColors.KEYS.forEachIndexed { index, key ->
            val color = ShiguangColors.BoxPalette[index]
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .background(color, CircleShape)
                    .border(
                        width = if (key == current) 2.dp else 1.dp,
                        color = if (key == current) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        },
                        shape = CircleShape,
                    )
                    .clickable { onPick(key) }
                    .testTag(boxColorSwatchTag(key)),
            )
        }
    }
}
