package dev.lumen.note.core.model

/**
 * 领域模型（纯 Kotlin，不依赖 Android / Room）。
 *
 * 为什么单独一份而不是直接拿 Room 实体当模型：数据层要能换实现、纯逻辑要能 JVM 单测
 * （docs/04-设计口径.md §2 的依赖方向：core/data → core/model，反向依赖视为设计错误）。
 */

/** 内容类型。由写入它的模块决定，写入后不可变（[[D-005]] §3.1）。 */
enum class ItemKind {
    NOTE,
    WEB,

    /** RSS / Atom 订阅源条目（P7）。 */
    RSS,
    ;

    companion object {
        fun fromDb(raw: String?): ItemKind = entries.firstOrNull { it.name == raw } ?: NOTE
    }
}

/** 抓取状态。便签恒为 [NONE]。 */
enum class CaptureState {
    NONE,
    PENDING,
    OK,
    FAILED,
    ;

    companion object {
        /**
         * 库里读到未知值时按 FAILED 处理，而不是假装成功。
         * null 视为 NONE：库里这一列 NOT NULL，真出现 null 说明是旧数据或人工改库，
         * 对便签（唯一合法为 NONE 的类型）无副作用。
         */
        fun fromDb(raw: String?): CaptureState = when {
            raw == null -> NONE
            else -> entries.firstOrNull { it.name == raw } ?: FAILED
        }
    }
}

/**
 * 一条采集结果。
 *
 * 时间戳全部是 UTC 毫秒（[[D-005]] §4.4），渲染时才按本地时区换算。
 * [traceId] 贯穿采集与抓取，是排查的唯一线索（[[D-005]] §9）。
 */
data class Item(
    val id: String,
    val kind: ItemKind,
    val title: String,
    val body: String,
    val url: String? = null,
    val siteName: String? = null,
    val excerpt: String? = null,
    val snapshotFile: String? = null,
    val snapshotSha256: String? = null,
    val captureState: CaptureState = CaptureState.NONE,
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val categoryId: String? = null,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val deletedAt: Long? = null,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
    val capturedAt: Long? = null,
    val publishedAt: Long? = null,
    val sourceApp: String? = null,
    val traceId: String,
) {
    /** 回收站里的条目。[deletedAt] 非空即视为已删（软删除）。 */
    val isDeleted: Boolean get() = deletedAt != null

    /** 便签标题取首行、≤80 字；网页标题取 `<title>`。空标题时给出可读兜底。 */
    val displayTitle: String get() = title.ifBlank {
        if (kind == ItemKind.WEB || kind == ItemKind.RSS) url.orEmpty() else "（无标题）"
    }
}

/**
 * 条目计数的快照。
 *
 * 一次给出「每个盒子多少条 / 未分类多少条 / 回收站多少条」，而不是拆成三个方法：
 * 盒子页要同时显示这三项，分三次订阅必然出现「盒子数已变、未分类还没变」的中间帧。
 *
 * [byCategory] 里**没有空盒子**——查不到就是 0，用 [of] 取即可，调用方不必自己判空。
 */
data class ItemCounts(
    val byCategory: Map<String, Int> = emptyMap(),
    val uncategorized: Int = 0,
    val trash: Int = 0,
) {
    /** 取某个盒子（null = 未分类）的条目数。 */
    fun of(categoryId: String?): Int =
        if (categoryId == null) uncategorized else byCategory[categoryId] ?: 0

    /** 未删除条目总数。回收站里的不算。 */
    val aliveTotal: Int get() = byCategory.values.sum() + uncategorized
}

/** 盒子（分类）。 */
data class Category(
    val id: String,
    val name: String,
    val colorKey: String,
    val sortOrder: Int,
    val createdAt: Long,
)

/**
 * 盒子 8 色的稳定键（[[D-005]] §8.1）。
 *
 * 库里存键、不存色值：色值属于 UI 层，换配色时只改 Theme.kt，不动数据。
 * 非法键一律回落第一个，读路径不因为脏数据崩。
 */
object BoxColors {
    const val SAGE = "sage"
    const val CLAY = "clay"
    const val MIST = "mist"
    const val SAND = "sand"
    const val ROSE = "rose"
    const val SLATE = "slate"
    const val MOSS = "moss"
    const val TAUPE = "taupe"

    /** 顺序即 `#93A08F #B79B8D #9AA7B0 #C4B79A #BFA0A3 #8E8F96 #97A99B #B4A6A0`。 */
    val KEYS: List<String> = listOf(SAGE, CLAY, MIST, SAND, ROSE, SLATE, MOSS, TAUPE)

    fun normalize(key: String?): String = if (key != null && key in KEYS) key else KEYS.first()

    /** 新建盒子时按序取色，用完循环。 */
    fun byIndex(index: Int): String = KEYS[((index % KEYS.size) + KEYS.size) % KEYS.size]
}

/**
 * 搜索关键词 → SQL `LIKE` 模式（[[D-006]] F9：V1 用 `LIKE`，不上 FTS）。
 *
 * 抽成纯函数是为了能单测。它要处理的三件事在界面里很难验，一旦写错也不会崩：
 *
 * 1. **转义通配符**。用户在搜索框里输入 `100%` 是找这四个字符，不是「任意后缀」；
 *    不转义时 `%` 与 `_` 会变成通配符，搜 `a_b` 会命中 `axb`，且用户永远猜不到为什么。
 * 2. **先转义反斜杠**。顺序反了的话，`%` 转出来的 `\\%` 会被当成「转义后的反斜杠 + 通配符」。
 * 3. **限长**。`LIKE '%…%'` 无法走索引，超长模式会让每条记录都做一次长字符串匹配。
 */
object SearchPattern {

    /** 搜索词上限。超出直接截断而不是拒绝：搜索框里多打几个字不是错误。 */
    const val MAX_QUERY_LENGTH = 100

    /**
     * SQL `LIKE` 的转义符：单个反斜杠字符。
     *
     * 单列成常量是因为它的字面量要写两个反斜杠，夹在下面的转义表里极其容易数错。
     */
    private const val ESC = "\\"

    /** 要转义成字面量的字符。顺序即处理顺序，见上面第 2 条。 */
    private val ESCAPE_ORDER = listOf(ESC to ESC + ESC, "%" to ESC + "%", "_" to ESC + "_")

    /**
     * 把原始输入变成 `%…%` 模式。空白输入返回 null——调用方据此回到「不搜索」的列表，
     * 而不是执行一次全表 `LIKE '%%'`。
     */
    fun likePattern(raw: String): String? {
        val clean = raw.trim()
        if (clean.isEmpty()) return null
        var escaped = clean.take(MAX_QUERY_LENGTH)
        ESCAPE_ORDER.forEach { (from, to) -> escaped = escaped.replace(from, to) }
        return "%$escaped%"
    }
}

/** 抓取链路的一行记录（[[D-005]] §3.3）。 */
data class CaptureAttempt(
    val id: Long = 0,
    val itemId: String,
    val traceId: String,
    val stage: String,
    val status: String,
    val message: String? = null,
    val httpStatus: Int? = null,
    val bytes: Long? = null,
    val startedAt: Long,
    val durationMs: Long = 0,
)

/** `capture_attempts.stage` 的取值。写成常量，避免各模块各拼一套字符串。 */
object AttemptStage {
    const val ENQUEUED = "ENQUEUED"
    const val FETCH_START = "FETCH_START"
    const val FETCH_HTTP = "FETCH_HTTP"
    const val EXTRACT = "EXTRACT"
    const val SNAPSHOT = "SNAPSHOT"
    const val SAVE = "SAVE"
}

/** `capture_attempts.status` 的取值。 */
object AttemptStatus {
    const val OK = "OK"
    const val FAILED = "FAILED"
    const val DEGRADED = "DEGRADED"
}
