package dev.lumen.note.core.model

import kotlinx.coroutines.flow.Flow

/**
 * 条目仓库。
 *
 * 接口放在 model 层、实现放在 data 层，为的是 UI 侧测试可以塞假实现，
 * 也为的是「annotation 处理器生成的代码不进 model 层」这条依赖方向不被破坏。
 *
 * 所有写方法返回 `Result`：调用方（UI）必须能区分「存下来了」与「冲突/磁盘满」，
 * 而不是收到一个异常把界面炸掉。
 */
interface ItemRepository {

    fun observeRecent(limit: Int = DEFAULT_LIMIT): Flow<List<Item>>

    /** [categoryId] 传 null 表示只看未分类。 */
    fun observeByCategory(categoryId: String?, limit: Int = DEFAULT_LIMIT): Flow<List<Item>>

    fun observeRecycleBin(limit: Int = DEFAULT_LIMIT): Flow<List<Item>>

    /**
     * 按关键词搜索（[[D-006]] F9：`LIKE`，不上 FTS）。
     *
     * [rawQuery] 是用户原样的输入（含可能想搜的 `%`），转义在仓库里做、
     * 由 [SearchPattern] 完成——界面不该知道 SQL 通配符这件事。
     * 空白输入返回空列表而不是全表：调用方应当先判断 `null` 再决定要不要搜，
     * 但即使判断漏了，这里也不会把整库倒出来。
     */
    fun search(rawQuery: String, limit: Int = DEFAULT_LIMIT): Flow<List<Item>>

    suspend fun find(id: String): Item?

    /** 单条观察：详情页在后台回填（如抓取完成）时要能自动刷新。 */
    fun observe(id: String): Flow<Item?>

    /** 未删除条目里按 url 精确匹配，用于「这条已经存过了」去重（[[D-005]] §4.3）。 */
    suspend fun findByUrl(url: String): Item?

    suspend fun insert(item: Item): Result<String>

    suspend fun updateContent(id: String, title: String, body: String, now: Long): Result<Unit>

    suspend fun moveToCategory(id: String, categoryId: String?, now: Long): Result<Unit>

    suspend fun softDelete(id: String, now: Long): Result<Unit>

    suspend fun restore(id: String, now: Long): Result<Unit>

    /** 彻底删除，保留字给「清空回收站」。 */
    suspend fun hardDelete(id: String): Result<Unit>

    /**
     * 清空回收站：删掉所有软删条目，**并删掉各自的快照文件**。
     *
     * 返回删掉的条数（不是「清空成功/失败」）：用户点「清空」时想确认的是
     * 「刚才那 7 条真的走了」，一个布尔值回答不了这个。
     *
     * 先取 id 再删行，顺序不能反：行删掉之后，谁还指向 `snapshots/<id>.html`
     * 就再也查不出来了，那些文件会永久占着配额。
     */
    suspend fun purgeRecycleBin(): Result<Int>

    /**
     * P7：「回收站 30 天自动清理」。只删 `deletedAt < cutoff` 的软删条目，并删快照文件。
     *
     * 与 [purgeRecycleBin] 的区别：那个是用户手动「清空」；这个是启动时扫一次的到期清理。
     * 语义与顺序同 [purgeRecycleBin]：先取 id → 删行 → 删文件。
     */
    suspend fun purgeRecycleBinOlderThan(cutoff: Long): Result<Int>

    suspend fun count(includeDeleted: Boolean = false): Int

    /**
     * 计数快照：每个盒子多少条、未分类多少条、回收站多少条。
     *
     * 放在一个 Flow 里而不是三个方法：盒子页要同时显示这三项，
     * 分三次订阅会得到「盒子数已变、未分类还没变」的中间帧，界面会闪。
     */
    fun observeCounts(): Flow<ItemCounts>

    // ------------------------------------------------ P4 抓取回写

    /**
     * 把一次成功的抓取写回条目（[[D-005]] §5.4）。
     *
     * [expectedUpdatedAt] 是发起抓取那一刻的 `updatedAt`。写回时带这个条件，是为了
     * 「迟到的旧结果不得覆盖新结果」（[[D-005]] §7.3）：后台抓取可能跑十几秒，
     * 用户完全来得及在这期间改标题。
     *
     * **不抛异常**：抓取是后台路径，抛出去只会变成 Worker 的 `failure`，
     * 而调用方需要知道的是「写没写进去、写成了哪一种」，所以返回 [CaptureWrite]。
     */
    suspend fun applyCapture(
        itemId: String,
        report: CaptureReport,
        expectedUpdatedAt: Long,
        now: Long,
    ): CaptureWrite

    /** 抓取失败：只落状态与错误码，正文保持原样。 */
    suspend fun markCaptureFailed(
        itemId: String,
        errorCode: String,
        errorMessage: String,
        now: Long,
    ): Result<Unit>

    /** 「重试」：把条目重新排成待抓取。 */
    suspend fun markPending(itemId: String, now: Long): Result<Unit>

    /**
     * 仍待抓取的条目（[[D-005]] §4.3 的「进程被杀后重排」）。
     *
     * 用 `suspend` 而不是 `Flow`：调用它的是进程启动时的一次性扫描，不是界面订阅。
     */
    suspend fun pendingForFetch(limit: Int = PENDING_FETCH_LIMIT): List<Item>

    companion object {
        /**
         * 列表硬上限（[[D-005]] §7.1）。
         * 全量加载会在数千条时把 Compose 的测量阶段拖死，分页由 UI 侧的 keyset 承担。
         */
        const val DEFAULT_LIMIT = 300

        /**
         * 进程启动时一次性重排的待抓取上限。
         *
         * 不设无穷：攒了几百条 `PENDING` 时一次性全排进去，会在冷启动瞬间
         * 触发几百个 WorkRequest 的写库，反而拖慢首屏。剩下的下一轮再扫。
         */
        const val PENDING_FETCH_LIMIT = 20

        /** P7：回收站到期自动清理的天数（用户拍板：「是 30 天自动清理，这个就是默认的」）。 */
        const val RECYCLE_RETENTION_DAYS = 30

        /** 一天毫秒数。 */
        const val DAY_MILLIS = 24L * 60 * 60 * 1000
    }
}

/** 盒子仓库。 */
interface CategoryRepository {

    fun observeAll(): Flow<List<Category>>

    suspend fun all(): List<Category>

    suspend fun find(id: String): Category?

    /** 名字去首尾空格、≤[MAX_NAME_LENGTH] 字、重名拒绝。 */
    suspend fun create(name: String, colorKey: String? = null, now: Long): Result<Category>

    suspend fun rename(id: String, name: String): Result<Unit>

    suspend fun recolor(id: String, colorKey: String): Result<Unit>

    /** 删盒子。条目不会被删，靠外键 `ON DELETE SET NULL` 回到未分类。 */
    suspend fun delete(id: String): Result<Unit>

    /** 首次启动种 3 个盒子（灵感 / 待读 / 收藏）。已存在则不动，返回 0。 */
    suspend fun ensureSeeded(now: Long): Int

    companion object {
        const val MAX_NAME_LENGTH = 30
        val SEED_NAMES = listOf("灵感", "待读", "收藏")
    }
}

/** 抓取链路仓库。只追加，不修改历史。 */
interface CaptureLogRepository {

    fun observeByItem(itemId: String): Flow<List<CaptureAttempt>>

    suspend fun append(attempt: CaptureAttempt): Long

    suspend fun countFor(itemId: String): Int
}
