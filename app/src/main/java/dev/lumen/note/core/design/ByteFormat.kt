package dev.lumen.note.core.design

import java.util.Locale

/**
 * 存储用量的可读化（[[D-005]] §8.4 屏幕 6「存储用量」）。
 *
 * 抽成纯函数有两个理由，都不是洁癖：
 *
 * 1. **能单测**。「1234 字节显示成 1.2 KB 还是 1 KB」这种判断在界面上肉眼看不出错，
 *    而设置页恰恰是用户判断「我要不要清快照」的唯一依据，显示错了会误导他删东西。
 * 2. **单位口径只有一处**。用 1024 进位（与 `Files.size`、系统设置页、`du` 一致），
 *    不用 1000：混用两套口径会让「文件管理器显示 4 MB、应用里显示 4.2 MB」。
 *
 * 刻意**不本地化单位**（仍写 `KB`/`MB`）：这些是符号不是单词，中文环境下同样通用；
 * 而按语言切换单位和进位的应用，最容易出现「同一个文件在两台设备上大小不同」。
 */
object ByteFormat {

    private const val KB = 1024.0
    private const val MB = KB * 1024
    private const val GB = MB * 1024

    /**
     * 人类可读的字节数。
     *
     * 小数位随量级递减（KB 一位、MB/GB 两位），是为了不出现 `1.00 KB` 这种
     * 「精度比源数据还高」的假精确，也不出现 `1234.5678 MB` 这种读不出来的串。
     */
    fun human(bytes: Long): String {
        if (bytes < 0) return "0 B"
        val value = bytes.toDouble()
        return when {
            value < KB -> "$bytes B"
            value < MB -> String.format(Locale.US, "%.1f KB", value / KB)
            value < GB -> String.format(Locale.US, "%.2f MB", value / MB)
            else -> String.format(Locale.US, "%.2f GB", value / GB)
        }
    }

    /**
     * 「已用 / 配额」一行文案，附带百分比。
     *
     * 配额为 0 或负数时**不除**：那说明调用方传错了，除下去会得到 `Infinity%` 或
     * `NaN%` 直接显示在界面上。返回 `—` 比显示一个假的百分比诚实。
     */
    fun usage(usedBytes: Long, quotaBytes: Long): String {
        if (quotaBytes <= 0L) return "${human(usedBytes)} / —"
        val percent = (usedBytes.coerceAtLeast(0L) * 100.0 / quotaBytes)
            .coerceIn(0.0, 100.0)
        return "${human(usedBytes)} / ${human(quotaBytes)}（${percent.toInt()}%）"
    }
}
