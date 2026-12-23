package dev.lumen.note.core.design

import androidx.compose.ui.graphics.Color
import dev.lumen.note.core.model.BoxColors
import dev.lumen.note.ui.theme.ShiguangColors

/**
 * 盒子色键 → 实际颜色（[[D-005]] §8.1）。
 *
 * 库里存的是键（`sage`、`clay`…），不是色值：换配色时只改 `Theme.kt`，不动数据。
 * 这也是为什么 `BoxColors.KEYS` 的顺序必须与 `ShiguangColors.BoxPalette` 严格一致——
 * 两边靠下标对齐，错一位就会出现「名字叫 sage 但显示成 clay」的静默错色。
 *
 * [BoxColors.normalize] 兜住脏数据：库里读到不认识的键时回落第一个颜色，而不是抛异常。
 * 盒子颜色错成灰色可以接受，列表页整页崩掉不行。
 */
fun boxColorOf(colorKey: String?): Color {
    val normalized = BoxColors.normalize(colorKey)
    val index = BoxColors.KEYS.indexOf(normalized)
    return ShiguangColors.BoxPalette[if (index >= 0) index else 0]
}
