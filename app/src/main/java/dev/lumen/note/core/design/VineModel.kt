package dev.lumen.note.core.design

import dev.lumen.note.core.model.Item
import java.time.Instant
import java.time.ZoneId

/**
 * 藤蔓时间轴的数据口径（[[D-005]] §8.7）。
 *
 * 这一层是**纯函数**：不吃 `Context`、不读系统时钟、不碰 Compose。
 * 理由和 [TimeFormat] 一样——「同一小时合成一段」「同一段太多就折叠」这类判断
 * 在无真机的情况下只能靠用例证明，写进可组合项里就再也验不了了。
 */

/** 缩放粒度。顺序即界面上的排列顺序（时 → 日 → 月，从细到粗）。 */
enum class VineZoom { HOUR, DAY, MONTH }

/** 期间筛选。顺序即界面上的排列顺序（全部 → 今天 → 7 天 → 30 天）。 */
enum class VinePeriod { ALL, TODAY, WEEK, MONTH }

/**
 * 时间轴上的一段。
 *
 * [key] 只用于 LazyColumn 的稳定 key 与「这一桶展开了没有」的记忆，
 * 不参与展示；[label] 才是画在藤蔓节点上的字。
 */
data class VineBucket(
    val key: String,
    val label: String,
    val items: List<Item>,
) {
    val count: Int get() = items.size
}

/**
 * 一段在界面上的样子：折叠与否已经算好，界面不再自己判 `count > 4`。
 *
 * 折叠状态放在这里而不是界面里的 `remember`：切缩放粒度后 key 全变，
 * 旧 key 的展开状态留着没有意义，集中在一处才能一起清掉。
 */
data class VineBucketUi(
    val bucket: VineBucket,
    val expanded: Boolean,
) {
    // P14：原为 getter —— 每次重组读一次就 `bucket.items.take(...)` 新建一个 List，还会重复算
    // `hidden`；现在在构造时算一次（bucket 不变，expanded 变了会 copy 出新的 Ui）。
    val visibleItems: List<Item> = bucket.items.take(VineLayout.visibleCount(bucket, expanded))

    /** 折叠后还剩几条没露面。0 表示不用画「展开」。 */
    val hidden: Int = VineLayout.hiddenCount(bucket, expanded)
}

/** 抽屉里整块时间轴的状态。 */
data class VineUiState(
    val period: VinePeriod = VinePeriod.ALL,
    val zoom: VineZoom = VineZoom.DAY,
    val buckets: List<VineBucketUi> = emptyList(),
    /** 筛选后还剩多少条。抽屉标题上用它，让「我到底有多少东西」有个数字。 */
    val total: Int = 0,
)

object VineLayout {

    /**
     * 超过这个条数就折叠。
     *
     * 取 4 而不是 3：一段里 3 条以内是「刚好记了几笔」，4 条起就开始把藤蔓拉得很长，
     * 用户要滑很久才能看到下一段——折叠的意义是「先看见骨架，再决定要不要展开」。
     */
    const val COLLAPSE_ABOVE = 4

    /** 折叠时先露出的条数。 */
    const val COLLAPSE_SHOW = 3

    /**
     * 期间筛选。
     *
     * 一律按**自然日**截断而不是按毫秒差：
     * 「7 天」在用户心里是「连同今天在内的 7 个日子」，若按 `now - 7*24h` 算，
     * 昨天上午的条目会在今天下午被算成「超过 7 天」，看起来像凭空少了几条。
     * 所以 WEEK 是「今天和前 6 天」，MONTH 是「今天和前 29 天」。
     */
    fun filter(
        items: List<Item>,
        period: VinePeriod,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<Item> {
        if (period == VinePeriod.ALL) return items
        val today = dateOf(nowMillis, zone)
        val earliest = when (period) {
            VinePeriod.ALL -> today
            VinePeriod.TODAY -> today
            VinePeriod.WEEK -> today.minusDays(6)
            VinePeriod.MONTH -> today.minusDays(29)
        }
        return items.filter { !dateOf(it.createdAt, zone).isBefore(earliest) }
    }

    /**
     * 按粒度分段。
     *
     * 与 [TimeFormat.groupByDay] 同一个约定：**只把相邻同段的条目并成一段**，不重排。
     * 仓库已按 `pinned DESC, createdAt DESC` 排好，把置顶条目从原位挪到它所属时段的
     * 开头会让「置顶」看起来像「时间变了」。
     */
    fun buckets(
        items: List<Item>,
        zoom: VineZoom,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<VineBucket> {
        if (items.isEmpty()) return emptyList()
        val result = ArrayList<VineBucket>()
        var currentKey: String? = null
        var currentLabel = ""
        var bucket = ArrayList<Item>()

        for (item in items) {
            val key = keyOf(item.createdAt, zoom, zone)
            if (key != currentKey) {
                val previousKey = currentKey
                if (previousKey != null) {
                    result += VineBucket(previousKey, currentLabel, bucket.toList())
                }
                currentKey = key
                currentLabel = labelOf(item.createdAt, zoom, nowMillis, zone)
                bucket = ArrayList()
            }
            bucket.add(item)
        }
        val lastKey = currentKey
        if (lastKey != null) result += VineBucket(lastKey, currentLabel, bucket.toList())
        return result
    }

    /**
     * 一次算出抽屉要画的全部东西：筛选 → 分段 → 套上折叠状态。
     *
     * 界面只消费结果，不再自己调 [filter] 与 [buckets]：那两处各有「按自然日」「只并相邻」
     * 的判断，散到界面里就会出现「抽屉和列表的日子对不上」这种没人报得清的缺陷。
     *
     * [expandedKeys] 是用户手动展开过的段 key。
     */
    fun buildState(
        items: List<Item>,
        period: VinePeriod,
        zoom: VineZoom,
        expandedKeys: Set<String>,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): VineUiState {
        val filtered = filter(items, period, nowMillis, zone)
        val buckets = buckets(filtered, zoom, nowMillis, zone).map { bucket ->
            VineBucketUi(bucket = bucket, expanded = bucket.key in expandedKeys)
        }
        return VineUiState(
            period = period,
            zoom = zoom,
            buckets = buckets,
            total = filtered.size,
        )
    }

    /**
     * 这一段该画几条。
     *
     * 折叠与否都由这一个函数回答，界面不自己判断：界面里写 `if (count > 4)` 的话，
     * 「折叠阈值」就有两个副本，改一个忘一个时测试也发现不了。
     */
    fun visibleCount(bucket: VineBucket, expanded: Boolean): Int =
        if (expanded || bucket.count <= COLLAPSE_ABOVE) bucket.count else COLLAPSE_SHOW

    /** 折叠后还剩几条没露面。0 表示不需要画「展开」。 */
    fun hiddenCount(bucket: VineBucket, expanded: Boolean): Int =
        bucket.count - visibleCount(bucket, expanded)

    private fun keyOf(epochMillis: Long, zoom: VineZoom, zone: ZoneId): String {
        val at = Instant.ofEpochMilli(epochMillis).atZone(zone)
        return when (zoom) {
            VineZoom.HOUR -> "H|${at.toLocalDate()}|${at.hour}"
            VineZoom.DAY -> "D|${at.toLocalDate()}"
            VineZoom.MONTH -> "M|${at.year}-${at.monthValue}"
        }
    }

    private fun labelOf(epochMillis: Long, zoom: VineZoom, nowMillis: Long, zone: ZoneId): String {
        val at = Instant.ofEpochMilli(epochMillis).atZone(zone)
        return when (zoom) {
            // 小时段必须带日期：跨过午夜时两个「09时」同时出现，用户分不清是今天的还是昨天的。
            VineZoom.HOUR -> "${TimeFormat.dayLabel(epochMillis, nowMillis, zone)} ${at.hour}时"
            VineZoom.DAY -> TimeFormat.dayLabel(epochMillis, nowMillis, zone)
            VineZoom.MONTH -> "${at.year}年${at.monthValue}月"
        }
    }

    private fun dateOf(epochMillis: Long, zone: ZoneId) =
        Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate()
}
