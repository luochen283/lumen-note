package dev.lumen.note.core.design

import dev.lumen.note.core.model.Item
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 时间显示（[[D-005]] §4.4）。
 *
 * 全部时间戳在库里都是 UTC 毫秒，**只在渲染这一层**换算成本地时区。
 * 存储层永远不存本地时间：那会让「换个时区」从显示问题变成数据正确性问题。
 *
 * 抽成纯函数（不吃 `Context`、不自读系统时钟）是为了能单测：
 * 「今天 / 昨天 / M月d日」这三条分支靠肉眼在设备上验不出来（无真机），只能靠用例。
 */
object TimeFormat {

    private val CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
    private val FULL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.CHINA)

    /** 列表里的一天的分组。 */
    data class DayGroup(
        val label: String,
        val items: List<Item>,
    )

    /** 列表的日期分组标签：今天 / 昨天 / `M月d日` / 跨年时带年份。 */
    fun dayLabel(epochMillis: Long, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        labelOf(dateOf(epochMillis, zone), dateOf(nowMillis, zone))

    /**
     * 按自然日分组，顺序沿用输入顺序（仓库已按 `createdAt DESC` 排好）。
     *
     * **只把相邻同日的条目并成一组**，而不是把所有同日的条目合并后重排：
     * 后者会把置顶条目从它原本的位置挪走。同一天在列表里出现两次是可接受的，
     * 顺序被打乱不是。
     */
    fun groupByDay(
        items: List<Item>,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<DayGroup> {
        if (items.isEmpty()) return emptyList()
        val today = dateOf(nowMillis, zone)
        val result = ArrayList<DayGroup>()
        var currentDate: LocalDate? = null
        var bucket = ArrayList<Item>()

        for (item in items) {
            val date = dateOf(item.createdAt, zone)
            val previous = currentDate
            if (previous == null || date != previous) {
                if (previous != null) result += DayGroup(labelOf(previous, today), bucket.toList())
                currentDate = date
                bucket = ArrayList()
            }
            bucket.add(item)
        }
        val last = currentDate
        if (last != null) result += DayGroup(labelOf(last, today), bucket.toList())
        return result
    }

    /** 条目右侧的时间，`HH:mm`。渲染时配 tnum，数字等宽（[[D-005]] §8.2）。 */
    fun clock(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        CLOCK.format(at(epochMillis, zone))

    /** 详情页的完整时间。 */
    fun full(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        FULL.format(at(epochMillis, zone))

    private fun labelOf(date: LocalDate, today: LocalDate): String = when {
        date == today -> "今天"
        date == today.minusDays(1) -> "昨天"
        date.year == today.year -> "${date.monthValue}月${date.dayOfMonth}日"
        else -> "${date.year}年${date.monthValue}月${date.dayOfMonth}日"
    }

    private fun dateOf(epochMillis: Long, zone: ZoneId): LocalDate = at(epochMillis, zone).toLocalDate()

    private fun at(epochMillis: Long, zone: ZoneId) = Instant.ofEpochMilli(epochMillis).atZone(zone)
}
