package dev.lumen.note.core.data

import androidx.room.withTransaction
import dev.lumen.note.core.model.AttemptStage
import dev.lumen.note.core.model.BoxColors
import dev.lumen.note.core.model.CaptureAttempt
import dev.lumen.note.core.model.CaptureLogRepository
import dev.lumen.note.core.model.CaptureReport
import dev.lumen.note.core.model.CaptureWrite
import dev.lumen.note.core.model.Category
import dev.lumen.note.core.model.CategoryRepository
import dev.lumen.note.core.model.Ids
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemCounts
import dev.lumen.note.core.model.ItemRepository
import dev.lumen.note.core.model.SearchPattern
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 仓库实现（[[D-005]] §3 / §7.3）。
 *
 * 三条贯穿全文件的约定：
 *
 * 1. **写串行、读并行**。所有写方法过同一把 [Mutex]——Room 本身能处理并发，
 *    但「先查重再插入」「先算 maxSortOrder 再插入」这类逻辑查与写之间有空隙，
 *    并发下会插进两条同名盒子。加锁换掉的是出错时的排查成本，很划算。
 * 2. **写方法一律返回 `Result`**。UI 需要区分「存下来了」与「名字重复/条目不存在」，
 *    而不是接一个异常把界面炸掉。
 * 3. **受影响行数为 0 就是失败**。不去先 `find` 再 `update`：那有竞态且多一次 IO，
 *    而 `UPDATE ... WHERE id = ?` 的行数本身就准确回答了「这条还在不在」。
 */

internal class ItemRepositoryImpl(
    private val db: ShiguangDatabase,
    /** 可为 null：纯数据层测试不需要真实文件系统。 */
    private val snapshotStore: SnapshotStore?,
) : ItemRepository {

    private val dao = db.itemDao()
    private val writeLock = Mutex()

    override fun observeRecent(limit: Int): Flow<List<Item>> =
        dao.observeRecent(clampLimit(limit)).map { rows -> rows.map(ItemEntity::toModel) }

    override fun observeByCategory(categoryId: String?, limit: Int): Flow<List<Item>> {
        // 「未分类」在 SQL 里必须写 IS NULL；用 = NULL 永远不成立。
        val flow = if (categoryId == null) {
            dao.observeUncategorized(clampLimit(limit))
        } else {
            dao.observeByCategory(categoryId, clampLimit(limit))
        }
        return flow.map { rows -> rows.map(ItemEntity::toModel) }
    }

    override fun observeRecycleBin(limit: Int): Flow<List<Item>> =
        dao.observeRecycleBin(clampLimit(limit)).map { rows -> rows.map(ItemEntity::toModel) }

    /**
     * 搜索（[[D-006]] F9）。转义在 [SearchPattern] 里做，这里只负责「空白就不查」。
     *
     * 空白时返回 `flowOf(emptyList())` 而不是走 DAO：`LIKE '%%'` 会把整库拉出来，
     * 而用户清空搜索框时最不需要的就是一次全表扫描。
     */
    override fun search(rawQuery: String, limit: Int): Flow<List<Item>> {
        val pattern = SearchPattern.likePattern(rawQuery) ?: return flowOf(emptyList())
        return dao.observeSearch(pattern, clampLimit(limit)).map { rows ->
            rows.map(ItemEntity::toModel)
        }
    }

    override suspend fun find(id: String): Item? = dao.find(id)?.toModel()

    override fun observe(id: String): Flow<Item?> =
        dao.observe(id).map { row -> row?.toModel() }

    override suspend fun findByUrl(url: String): Item? = dao.findByUrl(url)?.toModel()

    override suspend fun insert(item: Item): Result<String> = writeLock.withLock {
        runCatching { dao.insert(item.toEntity()) }.map { item.id }
    }

    override suspend fun updateContent(id: String, title: String, body: String, now: Long): Result<Unit> =
        writeLock.withLock {
            runCatching { dao.updateContent(id, title, body, now) }.mapCatching { rows ->
                require(rows > 0) { "条目不存在或已在回收站：$id" }
            }
        }

    override suspend fun moveToCategory(id: String, categoryId: String?, now: Long): Result<Unit> =
        writeLock.withLock {
            runCatching { dao.updateCategory(id, categoryId, now) }.mapCatching { rows ->
                require(rows > 0) { "条目不存在或已在回收站：$id" }
            }
        }

    override suspend fun softDelete(id: String, now: Long): Result<Unit> = writeLock.withLock {
        runCatching { dao.softDelete(id, now) }.mapCatching { rows ->
            require(rows > 0) { "条目不存在或已在回收站：$id" }
        }
    }

    override suspend fun restore(id: String, now: Long): Result<Unit> = writeLock.withLock {
        runCatching { dao.restore(id, now) }.mapCatching { rows ->
            require(rows > 0) { "条目不在回收站：$id" }
        }
    }

    /**
     * 彻底删除。DB 行删掉之后才删快照文件——顺序反了会出现「文件没了但行还在指向它」的窗口，
     * 那时列表页会显示一个点开即报错的条目。
     */
    override suspend fun hardDelete(id: String): Result<Unit> = writeLock.withLock {
        runCatching {
            val rows = dao.hardDelete(id)
            if (rows > 0) snapshotStore?.delete(id)
            require(rows > 0) { "条目不存在：$id" }
        }
    }

    /**
     * 清空回收站（[[D-005]] §8.4 屏幕 6 的「回收站」）。
     *
     * 顺序是「先取 id → 删行 → 删文件」，两处都对顺序有依赖：
     * - 先取 id：行删掉之后 `recycleBinIds()` 就查不出任何东西，快照文件会永久成为孤儿；
     * - 删行在删文件之前：反过来的话，中途崩溃会留下「行还在、文件没了」的条目，
     *   用户点开就报错；而「行没了、文件还在」只是浪费配额，配额 LRU 会自己收掉。
     */
    override suspend fun purgeRecycleBin(): Result<Int> = writeLock.withLock {
        runCatching {
            val ids = dao.recycleBinIds()
            val deleted = dao.purgeRecycleBin()
            // 即使 `deleted` 为 0 也照删一遍文件：`recycleBinIds()` 与 `purgeRecycleBin()`
            // 之间的窗口里可能有别的东西删过行，那些 id 的文件仍然该清。删不存在的文件是空操作。
            ids.forEach { id -> snapshotStore?.delete(id) }
            deleted
        }
    }

    /** P7：回收站 30 天自动清理。顺序同 [purgeRecycleBin]：先取 id → 删行 → 删文件。 */
    override suspend fun purgeRecycleBinOlderThan(cutoff: Long): Result<Int> = writeLock.withLock {
        runCatching {
            val ids = dao.recycleBinIdsBefore(cutoff)
            val deleted = dao.purgeRecycleBinBefore(cutoff)
            ids.forEach { id -> snapshotStore?.delete(id) }
            deleted
        }
    }

    override suspend fun count(includeDeleted: Boolean): Int =
        if (includeDeleted) dao.countAll() else dao.countAlive()

    /**
     * 三项计数合成一个 Flow（[[D-005]] §8.4 屏幕 5）。
     *
     * 用 `combine` 而不是三个独立 Flow 给界面各自 collect：后者在盒子刚被删、
     * 条目还没归还未分类的那一瞬间，会渲染出「盒子已消失但条目数还对不上」的中间帧。
     * 合成一个之后，界面每帧看到的都是同一次快照。
     */
    override fun observeCounts(): Flow<ItemCounts> = combine(
        dao.observeCategoryCounts(),
        dao.observeUncategorizedCount(),
        dao.observeTrashCount(),
    ) { byCategory, uncategorized, trash ->
        ItemCounts(
            byCategory = byCategory.associate { it.categoryId to it.itemCount },
            uncategorized = uncategorized,
            trash = trash,
        )
    }

    // ------------------------------------------------ P4 抓取回写

    /**
     * 抓取结果写回（[[D-005]] §5.4 / §7.3）。
     *
     * 三步，顺序不能换：
     * 1. 带 `expectedUpdatedAt` 条件全量写。行数 > 0 就是没人抢，结束。
     * 2. 行数为 0 时**必须再查一次条目还在不在**：可能只是用户改过（该降级写），
     *    也可能是被抓取期间硬删了（该报 ItemGone 并让调用方删快照）。
     *    这一步不能省——省了就会把 `ItemGone` 误判成 `FieldsOnly`，
     *    于是一个已删条目的快照文件永远留在磁盘上。
     * 3. 还在就降级写：只认领快照，不碰 `title`/`body`。
     */
    override suspend fun applyCapture(
        itemId: String,
        report: CaptureReport,
        expectedUpdatedAt: Long,
        now: Long,
    ): CaptureWrite = writeLock.withLock {
        val written = dao.applyCaptureSuccess(
            id = itemId,
            title = report.title,
            body = report.body,
            excerpt = report.excerpt,
            siteName = report.siteName,
            publishedAt = report.publishedAt,
            snapshotFile = report.snapshotFile,
            snapshotSha256 = report.snapshotSha256,
            capturedAt = report.capturedAt,
            expectedUpdatedAt = expectedUpdatedAt,
            now = now,
        )
        if (written > 0) return@withLock CaptureWrite.Written

        if (dao.find(itemId) == null) {
            // 行没了：快照是孤儿，调用方负责删文件。
            return@withLock CaptureWrite.ItemGone
        }
        dao.applyCaptureFieldsOnly(
            id = itemId,
            snapshotFile = report.snapshotFile,
            snapshotSha256 = report.snapshotSha256,
            capturedAt = report.capturedAt,
            now = now,
        )
        CaptureWrite.FieldsOnly
    }

    override suspend fun markCaptureFailed(
        itemId: String,
        errorCode: String,
        errorMessage: String,
        now: Long,
    ): Result<Unit> = writeLock.withLock {
        runCatching {
            require(dao.markCaptureFailed(itemId, errorCode, errorMessage, now) > 0) {
                "条目不存在：$itemId"
            }
        }
    }

    override suspend fun markPending(itemId: String, now: Long): Result<Unit> = writeLock.withLock {
        runCatching { require(dao.markPending(itemId, now) > 0) { "条目不存在或已删除：$itemId" } }
    }

    override suspend fun pendingForFetch(limit: Int): List<Item> =
        dao.pendingForFetch(limit.coerceIn(1, HARD_LIMIT)).map(ItemEntity::toModel)

    /**
     * 请求条数上限二次夹紧。
     *
     * 接口的默认值是 300，但不拦住调用方传 100000——那一次查询就能把内存吃掉，
     * 而 `LazyColumn` 并不会因为数据没显示就不占内存（[[D-005]] §7.1）。
     */
    private fun clampLimit(limit: Int): Int = limit.coerceIn(1, HARD_LIMIT)

    private companion object {
        const val HARD_LIMIT = 1000
    }
}

internal class CategoryRepositoryImpl(
    private val db: ShiguangDatabase,
) : CategoryRepository {

    private val dao = db.categoryDao()
    private val writeLock = Mutex()

    override fun observeAll(): Flow<List<Category>> =
        dao.observeAll().map { rows -> rows.map(CategoryEntity::toModel) }

    override suspend fun all(): List<Category> = dao.all().map(CategoryEntity::toModel)

    override suspend fun find(id: String): Category? = dao.find(id)?.toModel()

    override suspend fun create(name: String, colorKey: String?, now: Long): Result<Category> =
        writeLock.withLock {
            runCatching {
                val clean = validateName(name)
                require(dao.countByName(clean) == 0) { "已经有叫「$clean」的盒子了" }
                val sortOrder = dao.maxSortOrder() + 1
                val entity = CategoryEntity(
                    id = Ids.newItemId(),
                    name = clean,
                    colorKey = BoxColors.normalize(colorKey ?: BoxColors.byIndex(sortOrder)),
                    sortOrder = sortOrder,
                    createdAt = now,
                )
                dao.insert(entity)
                entity.toModel()
            }
        }

    override suspend fun rename(id: String, name: String): Result<Unit> = writeLock.withLock {
        runCatching {
            val clean = validateName(name)
            val current = dao.find(id) ?: error("盒子不存在：$id")
            // 改成自己原来的名字不算重名，否则「打开→确认」会莫名报错。
            if (clean != current.name) {
                require(dao.countByName(clean) == 0) { "已经有叫「$clean」的盒子了" }
            }
            require(dao.rename(id, clean) > 0) { "盒子不存在：$id" }
        }
    }

    override suspend fun recolor(id: String, colorKey: String): Result<Unit> = writeLock.withLock {
        runCatching {
            require(dao.recolor(id, BoxColors.normalize(colorKey)) > 0) { "盒子不存在：$id" }
        }
    }

    /**
     * 删盒子。条目**不删**，靠外键 `ON DELETE SET NULL` 回到未分类（[[D-005]] §3.2）。
     * 这条外键是否真生效由 `DataLayerTest` 的用例证明，不靠这段注释。
     */
    override suspend fun delete(id: String): Result<Unit> = writeLock.withLock {
        runCatching { require(dao.delete(id) > 0) { "盒子不存在：$id" } }
    }

    override suspend fun ensureSeeded(now: Long): Int = writeLock.withLock {
        db.withTransaction {
            if (dao.count() > 0) return@withTransaction 0
            CategoryRepository.SEED_NAMES.forEachIndexed { index, name ->
                dao.insert(
                    CategoryEntity(
                        id = Ids.newItemId(),
                        name = name,
                        colorKey = BoxColors.byIndex(index),
                        sortOrder = index,
                        createdAt = now,
                    )
                )
            }
            CategoryRepository.SEED_NAMES.size
        }
    }

    /** 去首尾空格、非空、≤30 字。空白名或超长名在 UI 上很难解释，在这里给出具体原因。 */
    private fun validateName(raw: String): String {
        val clean = raw.trim()
        require(clean.isNotEmpty()) { "盒子名不能为空" }
        require(clean.length <= CategoryRepository.MAX_NAME_LENGTH) {
            "盒子名最多 ${CategoryRepository.MAX_NAME_LENGTH} 个字，当前 ${clean.length} 个"
        }
        return clean
    }
}

internal class CaptureLogRepositoryImpl(
    private val db: ShiguangDatabase,
) : CaptureLogRepository {

    private val dao = db.captureAttemptDao()

    override fun observeByItem(itemId: String): Flow<List<CaptureAttempt>> =
        dao.observeByItem(itemId).map { rows -> rows.map(CaptureAttemptEntity::toModel) }

    override suspend fun append(attempt: CaptureAttempt): Long =
        // stage 写空白会在详情页显示一行没有阶段名的记录，落库前就补成 ENQUEUED。
        dao.insert(attempt.copy(stage = attempt.stage.ifBlank { AttemptStage.ENQUEUED }).toEntity())

    override suspend fun countFor(itemId: String): Int = dao.countFor(itemId)
}
