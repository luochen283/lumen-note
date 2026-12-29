package dev.lumen.note.core.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * 数据访问对象。
 *
 * 约定：
 * - 所有写方法返回受影响行数，Repository 据此判断「这条到底存不存在」，
 *   而不是先查再写（先查再写有竞态，且多一次 IO）。
 * - 所有查询都带 `:param` 绑定，没有任何字符串拼接 SQL（[[D-005]] §7.2）。
 * - 读路径对 `deletedAt` 的处理一律写在 SQL 里，不交给调用方记得过滤。
 */

@Dao
interface ItemDao {

    /** 时光流：未删除、按置顶优先、再按创建时间倒序。 */
    @Query(
        "SELECT * FROM items WHERE deletedAt IS NULL " +
            "ORDER BY pinned DESC, createdAt DESC LIMIT :limit"
    )
    fun observeRecent(limit: Int): Flow<List<ItemEntity>>

    @Query(
        "SELECT * FROM items WHERE deletedAt IS NULL AND categoryId = :categoryId " +
            "ORDER BY pinned DESC, createdAt DESC LIMIT :limit"
    )
    fun observeByCategory(categoryId: String, limit: Int): Flow<List<ItemEntity>>

    /** 「未分类」不能用 `categoryId = NULL` 比较——SQL 里那永远是 NULL，必须用 `IS NULL`。 */
    @Query(
        "SELECT * FROM items WHERE deletedAt IS NULL AND categoryId IS NULL " +
            "ORDER BY pinned DESC, createdAt DESC LIMIT :limit"
    )
    fun observeUncategorized(limit: Int): Flow<List<ItemEntity>>

    @Query("SELECT * FROM items WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC LIMIT :limit")
    fun observeRecycleBin(limit: Int): Flow<List<ItemEntity>>

    /**
     * 搜索（[[D-006]] F9：V1 用 `LIKE`，不上 FTS）。
     *
     * 三处刻意写清楚：
     *
     * 1. `ESCAPE '\'` 必须与 [dev.lumen.note.core.model.SearchPattern] 把 `%`/`_`
     *    转义成 `\%`/`\_` 时用的那个字符一致。少了这个子句，转义就只转了个寂寞——
     *    SQLite 默认根本没有转义符，`\%` 会去匹配「反斜杠 + 任意串」。
     * 2. 搜 `url` 是有意的：网页条目的标题常常是站点自己起的怪名字，用户往往记得
     *    域名而记不得标题。
     * 3. **不搜回收站**（`deletedAt IS NULL`），与列表其它查询的口径一致。
     */
    @Query(
        "SELECT * FROM items WHERE deletedAt IS NULL " +
            "AND (title LIKE :pattern ESCAPE '\\' OR body LIKE :pattern ESCAPE '\\' " +
            "OR url LIKE :pattern ESCAPE '\\') " +
            "ORDER BY pinned DESC, createdAt DESC LIMIT :limit"
    )
    fun observeSearch(pattern: String, limit: Int): Flow<List<ItemEntity>>

    @Query("SELECT * FROM items WHERE id = :id")
    suspend fun find(id: String): ItemEntity?

    /**
     * 单条观察。详情页用它，而不是「先 find 再手动刷新」——
     * 后台抓取回填 `captureState` 时，界面应当自己更新，不需要用户下拉。
     */
    @Query("SELECT * FROM items WHERE id = :id")
    fun observe(id: String): Flow<ItemEntity?>

    /** 去重只看未删除的：同一条链接删了再加回来，应该允许重新建条目。 */
    @Query("SELECT * FROM items WHERE url = :url AND deletedAt IS NULL LIMIT 1")
    suspend fun findByUrl(url: String): ItemEntity?

    /**
     * 2.0 修正：在一批 id 中筛出**未进回收站**的。
     *
     * 并组（[ItemGroupDao]）只应看见活条目；回收站里的旧行即使还留着成员行，
     * 也不能被选中、搬组或参与人数统计（与 F6 的读路径同一口径）。
     */
    @Query("SELECT id FROM items WHERE id IN (:ids) AND deletedAt IS NULL")
    suspend fun aliveIds(ids: List<String>): List<String>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: ItemEntity)

    @Query("UPDATE items SET title = :title, body = :body, updatedAt = :now WHERE id = :id AND deletedAt IS NULL")
    suspend fun updateContent(id: String, title: String, body: String, now: Long): Int

    @Query("UPDATE items SET categoryId = :categoryId, updatedAt = :now WHERE id = :id AND deletedAt IS NULL")
    suspend fun updateCategory(id: String, categoryId: String?, now: Long): Int

    @Query("UPDATE items SET deletedAt = :now, updatedAt = :now WHERE id = :id AND deletedAt IS NULL")
    suspend fun softDelete(id: String, now: Long): Int

    @Query("UPDATE items SET deletedAt = NULL, updatedAt = :now WHERE id = :id AND deletedAt IS NOT NULL")
    suspend fun restore(id: String, now: Long): Int

    /** 硬删除：`capture_attempts` 靠外键 CASCADE 跟着走。 */
    @Query("DELETE FROM items WHERE id = :id")
    suspend fun hardDelete(id: String): Int

    @Query("SELECT COUNT(*) FROM items WHERE deletedAt IS NULL")
    suspend fun countAlive(): Int

    @Query("SELECT COUNT(*) FROM items")
    suspend fun countAll(): Int

    /**
     * 每个盒子里的未删除条目数。
     *
     * 只返回「有东西的盒子」：空盒子不会出现在结果里，调用方用 `?: 0` 补齐。
     * 这样查询本身不会为「盒子多但都是空」的场景返回一堆 0 行。
     *
     * 别名用 `itemCount` 而不是 `count`：`count` 是 SQL 函数名，当别名虽然多数时候合法，
     * 但不同 SQLite 版本对保留字的宽松程度不一致，换个名字就完全没风险。
     */
    @Query(
        "SELECT categoryId, COUNT(*) AS itemCount FROM items " +
            "WHERE deletedAt IS NULL AND categoryId IS NOT NULL GROUP BY categoryId"
    )
    fun observeCategoryCounts(): Flow<List<CategoryCount>>

    /** 未分类的条数。单独一条查询，而不是从总数里减：减法在有盒子为空时也对，
     * 但「未分类」是个独立概念，单独查更不容易在以后加索引时出错。 */
    @Query("SELECT COUNT(*) FROM items WHERE deletedAt IS NULL AND categoryId IS NULL")
    fun observeUncategorizedCount(): Flow<Int>

    /** 回收站里有多少条，设置页/回收站入口显示用。 */
    @Query("SELECT COUNT(*) FROM items WHERE deletedAt IS NOT NULL")
    fun observeTrashCount(): Flow<Int>

    // ------------------------------------------------ P4 抓取回写

    /**
     * 抓取成功：一次性写回标题/正文/摘要/快照信息，并把状态推到 OK。
     *
     * `AND updatedAt = :expectedUpdatedAt` 是「迟到的旧结果不得覆盖新结果」（[[D-005]] §7.3）：
     * 抓取在后台跑，用户可能在这期间改过这条。行数为 0 就说明有别的写赢过了，
     * 调用方随后走 [applyCaptureFieldsOnly]，只认领快照，不碰用户写的内容。
     */
    @Query(
        "UPDATE items SET title = :title, body = :body, excerpt = :excerpt, siteName = :siteName, " +
            "publishedAt = :publishedAt, snapshotFile = :snapshotFile, snapshotSha256 = :snapshotSha256, " +
            "capturedAt = :capturedAt, captureState = 'OK', errorCode = NULL, errorMessage = NULL, updatedAt = :now " +
            "WHERE id = :id AND updatedAt = :expectedUpdatedAt"
    )
    suspend fun applyCaptureSuccess(
        id: String,
        title: String,
        body: String,
        excerpt: String?,
        siteName: String?,
        publishedAt: Long?,
        snapshotFile: String,
        snapshotSha256: String,
        capturedAt: Long,
        expectedUpdatedAt: Long,
        now: Long,
    ): Int

    /**
     * 把一条重新排队（「重试」按钮用）。
     *
     * 只改状态不动正文：失败过的条目可能还留着上次抓到的内容，
     * 重试期间把它清空会让用户以为「刚才读到的东西没了」。
     */
    @Query(
        "UPDATE items SET captureState = 'PENDING', errorCode = NULL, errorMessage = NULL, " +
            "updatedAt = :now WHERE id = :id AND deletedAt IS NULL"
    )
    suspend fun markPending(id: String, now: Long): Int

    /**
     * 「用户先改过」时的降级写回：只更新抓取产物，绝不覆盖 `title`/`body`。
     *
     * 没有 `expectedUpdatedAt` 条件：走到这里时调用方已经确认过写冲突，
     * 再加一次条件只会让「用户又改了一次」变成静默不写快照。
     */
    @Query(
        "UPDATE items SET snapshotFile = :snapshotFile, snapshotSha256 = :snapshotSha256, " +
            "capturedAt = :capturedAt, captureState = 'OK', errorCode = NULL, errorMessage = NULL, updatedAt = :now " +
            "WHERE id = :id"
    )
    suspend fun applyCaptureFieldsOnly(
        id: String,
        snapshotFile: String,
        snapshotSha256: String,
        capturedAt: Long,
        now: Long,
    ): Int

    /** 抓取失败：只改状态与错误码，正文保持原样（可能还留着上次成功的内容）。 */
    @Query(
        "UPDATE items SET captureState = 'FAILED', errorCode = :errorCode, errorMessage = :errorMessage, " +
            "updatedAt = :now WHERE id = :id"
    )
    suspend fun markCaptureFailed(id: String, errorCode: String, errorMessage: String, now: Long): Int

    /**
     * 仍待抓取的条目。`Application.onCreate` 用它扫一遍，把「进程被杀后没人再排」的行重排。
     *
     * 按 `createdAt` 升序：先来的先抓，否则用户会看到新链接抓完了、旧链接一直转圈。
     */
    @Query(
        "SELECT * FROM items WHERE captureState = 'PENDING' AND deletedAt IS NULL " +
            "ORDER BY createdAt ASC LIMIT :limit"
    )
    suspend fun pendingForFetch(limit: Int): List<ItemEntity>

    // ------------------------------------------------ P5 导出 / 回收站

    /**
     * 导出用：**包含回收站**的全量条目。
     *
     * 与 `observeRecent` 的三处差别都是故意的：
     * 1. 不过滤 `deletedAt` —— 备份不该悄悄丢掉用户删过的条目；
     * 2. 不是 `Flow` —— 导出是一次性快照，订阅式读取会在导出中途不断拿到新数据；
     * 3. 按 `createdAt ASC` —— 导出文件里时间向前，人读起来比倒序自然。
     */
    @Query("SELECT * FROM items ORDER BY createdAt ASC LIMIT :limit")
    suspend fun allForExport(limit: Int): List<ItemEntity>

    /** 清空回收站：只删软删过的，正常条目一条都不碰。 */
    @Query("DELETE FROM items WHERE deletedAt IS NOT NULL")
    suspend fun purgeRecycleBin(): Int

    /**
     * 回收站里各条目的 id，供清空时逐个删快照文件。
     *
     * 必须先取出 id 再删行：行删掉之后就再也查不到「哪些快照文件成了孤儿」。
     */
    @Query("SELECT id FROM items WHERE deletedAt IS NOT NULL")
    suspend fun recycleBinIds(): List<String>

    /** P7：回收站里到期（`deletedAt < cutoff`）的 id，给「30 天自动清理」先取再删快照。 */
    @Query("SELECT id FROM items WHERE deletedAt IS NOT NULL AND deletedAt < :cutoff")
    suspend fun recycleBinIdsBefore(cutoff: Long): List<String>

    /** P7：只删到期的软删条目（30 天自动清理）。 */
    @Query("DELETE FROM items WHERE deletedAt IS NOT NULL AND deletedAt < :cutoff")
    suspend fun purgeRecycleBinBefore(cutoff: Long): Int
}

/** `observeCategoryCounts` 的行类型。字段名必须与 SQL 别名一致，Room 靠它映射。 */
data class CategoryCount(
    val categoryId: String,
    val itemCount: Int,
)

@Dao
interface CategoryDao {

    @Query("SELECT * FROM categories ORDER BY sortOrder ASC, createdAt ASC")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY sortOrder ASC, createdAt ASC")
    suspend fun all(): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE id = :id")
    suspend fun find(id: String): CategoryEntity?

    /** 重名检查用 `COUNT`：UNIQUE 索引会拦，但拦下来是异常，用户看到的是崩溃而不是提示。 */
    @Query("SELECT COUNT(*) FROM categories WHERE name = :name")
    suspend fun countByName(name: String): Int

    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM categories")
    suspend fun maxSortOrder(): Int

    @Query("SELECT COUNT(*) FROM categories")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: CategoryEntity)

    @Query("UPDATE categories SET name = :name WHERE id = :id")
    suspend fun rename(id: String, name: String): Int

    @Query("UPDATE categories SET colorKey = :colorKey WHERE id = :id")
    suspend fun recolor(id: String, colorKey: String): Int

    /** 删盒子不改 `items`：外键 `ON DELETE SET NULL` 会把条目送回未分类。 */
    @Query("DELETE FROM categories WHERE id = :id")
    suspend fun delete(id: String): Int
}

@Dao
interface CaptureAttemptDao {

    @Query("SELECT * FROM capture_attempts WHERE itemId = :itemId ORDER BY startedAt DESC, id DESC")
    fun observeByItem(itemId: String): Flow<List<CaptureAttemptEntity>>

    @Insert
    suspend fun insert(entity: CaptureAttemptEntity): Long

    @Query("SELECT COUNT(*) FROM capture_attempts WHERE itemId = :itemId")
    suspend fun countFor(itemId: String): Int
}

@Dao
interface ClassifierRuleDao {

    @Query("SELECT * FROM classifier_rules WHERE enabled = 1 ORDER BY priority ASC, createdAt ASC")
    fun observeEnabled(): Flow<List<ClassifierRuleEntity>>

    @Query("SELECT * FROM classifier_rules WHERE enabled = 1 ORDER BY priority ASC, createdAt ASC")
    suspend fun enabled(): List<ClassifierRuleEntity>

    @Query("SELECT * FROM classifier_rules ORDER BY priority ASC, createdAt ASC")
    suspend fun all(): List<ClassifierRuleEntity>

    @Query("SELECT * FROM classifier_rules WHERE id = :id")
    suspend fun find(id: String): ClassifierRuleEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: ClassifierRuleEntity)

    @Query("DELETE FROM classifier_rules WHERE id = :id")
    suspend fun delete(id: String): Int
}

// ------------------------------------------------ P9：订阅信源

@Dao
interface FeedDao {

    @Query("SELECT * FROM feed_sources ORDER BY createdAt DESC")
    fun observeSources(): Flow<List<FeedSourceEntity>>

    /** 每个信源的条目数。没用条目的信源不出现在结果里（调用方 `?: 0`）。 */
    @Query("SELECT sourceId, COUNT(*) AS entryCount FROM feed_entries GROUP BY sourceId")
    fun observeEntryCounts(): Flow<List<FeedEntryCount>>

    @Query("SELECT * FROM feed_sources WHERE id = :id")
    suspend fun findSource(id: String): FeedSourceEntity?

    @Query("SELECT * FROM feed_sources WHERE url = :url LIMIT 1")
    suspend fun findSourceByUrl(url: String): FeedSourceEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSource(entity: FeedSourceEntity)

    @Query(
        "UPDATE feed_sources SET title = :title, siteName = :siteName, updatedAt = :now, " +
            "lastFetchedAt = :now, lastState = 'OK', lastError = NULL WHERE id = :id"
    )
    suspend fun markRefreshed(id: String, title: String, siteName: String?, now: Long): Int

    @Query(
        "UPDATE feed_sources SET updatedAt = :now, lastFetchedAt = :now, " +
            "lastState = 'FAILED', lastError = :message WHERE id = :id"
    )
    suspend fun markFailed(id: String, message: String, now: Long): Int

    @Query("SELECT * FROM feed_entries WHERE sourceId = :sourceId ORDER BY position ASC")
    fun observeEntries(sourceId: String): Flow<List<FeedEntryEntity>>

    @Query("SELECT * FROM feed_entries ORDER BY sourceId ASC, position ASC")
    fun observeAllEntries(): Flow<List<FeedEntryEntity>>

    @Query("SELECT * FROM feed_entries WHERE sourceId = :sourceId ORDER BY position ASC")
    suspend fun entriesFor(sourceId: String): List<FeedEntryEntity>

    @Query("SELECT * FROM feed_entries WHERE id = :id")
    suspend fun findEntry(id: String): FeedEntryEntity?

    @Query("SELECT * FROM feed_entries WHERE sourceId = :sourceId ORDER BY position ASC LIMIT 1")
    suspend fun latestEntry(sourceId: String): FeedEntryEntity?

    @Query("SELECT * FROM feed_entries WHERE sourceId = :sourceId ORDER BY position ASC")
    suspend fun allEntries(sourceId: String): List<FeedEntryEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertEntry(entity: FeedEntryEntity)

    @Query("UPDATE feed_entries SET position = :position WHERE id = :id")
    suspend fun setPosition(id: String, position: Int): Int

    @Query(
        "UPDATE feed_entries SET title = :title, summary = :summary, position = :position, " +
            "publishedAt = :publishedAt, fetchedAt = :now WHERE id = :id"
    )
    suspend fun updateEntry(
        id: String,
        title: String,
        summary: String,
        position: Int,
        publishedAt: Long?,
        now: Long,
    ): Int

    @Query(
        "UPDATE feed_entries SET snapshotFile = :fileName, snapshotSha256 = :sha256, " +
            "snapshotBytes = :bytes WHERE id = :id"
    )
    suspend fun attachSnapshot(id: String, fileName: String, sha256: String, bytes: Long): Int

    @Query("SELECT COUNT(*) FROM feed_sources")
    suspend fun sourceCount(): Int

    @Query("SELECT COUNT(*) FROM feed_entries")
    suspend fun entryCount(): Int
}

/** `observeEntryCounts` 的行类型。字段名必须与 SQL 别名一致。 */
data class FeedEntryCount(
    val sourceId: String,
    val entryCount: Int,
)

// ------------------------------------------------ P10：关联文档（组）

@Dao
interface ItemGroupDao {

    /** 详情页「关联文档」：同组的其他条目（自己和兄弟都排除已软删的）。 */
    @Query(
        "SELECT * FROM items WHERE deletedAt IS NULL AND id IN (" +
            "SELECT sibling.itemId FROM item_group_members me " +
            "JOIN item_group_members sibling ON sibling.groupId = me.groupId " +
            "JOIN items ime ON ime.id = me.itemId AND ime.deletedAt IS NULL " +
            "WHERE me.itemId = :itemId AND sibling.itemId != :itemId" +
            ") ORDER BY createdAt DESC"
    )
    fun observeRelatedItems(itemId: String): Flow<List<ItemEntity>>

    /**
     * 这一条所在的组；不在组里返回 null。
     * 1.1.0：同时带出锚点（子查询读 `item_group_anchors`，与 [observeGroupMap] 同一口径）。
     */
    @Query(
        "SELECT g.id AS id, g.createdAt AS createdAt, " +
            "(SELECT a.itemId FROM item_group_anchors a JOIN items ia ON ia.id = a.itemId " +
            "WHERE a.groupId = g.id AND ia.deletedAt IS NULL) AS anchorItemId " +
            "FROM item_groups g JOIN item_group_members m ON m.groupId = g.id " +
            "JOIN items i ON i.id = m.itemId " +
            "WHERE m.itemId = :itemId AND i.deletedAt IS NULL LIMIT 1"
    )
    fun observeGroupOf(itemId: String): Flow<ItemGroupRow?>

    /** 2.0：回收站条目对组完全不可见（软删行留着，等恢复/清理；下面所有组查询都只看活条目）。 */
    @Query(
        "SELECT m.groupId FROM item_group_members m JOIN items i ON i.id = m.itemId " +
            "WHERE m.itemId = :itemId AND i.deletedAt IS NULL"
    )
    suspend fun groupIdOf(itemId: String): String?

    @Query(
        "SELECT COUNT(*) FROM item_group_members m JOIN items i ON i.id = m.itemId " +
            "WHERE m.groupId = :groupId AND i.deletedAt IS NULL"
    )
    suspend fun memberCount(groupId: String): Int

    /** 一个组里的全部**活** itemId。并组时**整组搬**，不是只搬用户选中的那几条。 */
    @Query(
        "SELECT m.itemId FROM item_group_members m JOIN items i ON i.id = m.itemId " +
            "WHERE m.groupId = :groupId AND i.deletedAt IS NULL"
    )
    suspend fun membersOf(groupId: String): List<String>

    /** 2.0：含回收站行的原始成员。并组时整组搬，连软删行也搬走，恢复后仍能回到新组。 */
    @Query("SELECT itemId FROM item_group_members WHERE groupId = :groupId")
    suspend fun allMembersOf(groupId: String): List<String>

    @Query("SELECT COUNT(*) FROM item_group_members WHERE groupId = :groupId")
    suspend fun rawMemberCount(groupId: String): Int

    @Query("SELECT groupId FROM item_group_members WHERE itemId = :itemId")
    suspend fun rawGroupIdOf(itemId: String): String?

    @Insert
    suspend fun insertGroup(group: ItemGroupEntity)

    @Query("DELETE FROM item_groups WHERE id = :groupId")
    suspend fun deleteGroup(groupId: String)

    /** 换组 = 覆盖同一条 itemId 的成员行（主键是 itemId，所以一条最多一个组）。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMember(member: ItemGroupMemberEntity)

    @Query("DELETE FROM item_group_members WHERE itemId = :itemId")
    suspend fun deleteMember(itemId: String)

    /** 解散组时清空残余成员（一人组不留：一个人挂在组里没有信息量）。 */
    @Query("DELETE FROM item_group_members WHERE groupId = :groupId")
    suspend fun deleteMembersOfGroup(groupId: String)

    @Query("SELECT COUNT(*) FROM item_groups")
    suspend fun groupCount(): Int

    @Query("SELECT COUNT(*) FROM item_group_members")
    suspend fun memberTotal(): Int

    // ---- P11（1.1.0）：锚点 = 用户第一个选定的那篇（[GroupMemberRow.anchorItemId]）

    @Query(
        "SELECT m.itemId FROM item_group_members m JOIN items i ON i.id = m.itemId " +
            "WHERE m.groupId = :groupId AND i.deletedAt IS NULL ORDER BY m.joinedAt ASC LIMIT 1"
    )
    suspend fun firstMember(groupId: String): String?

    /** 锚点行即使条目在回收站里也保留：读路径会隐藏它，恢复后仍能重新生效；写路径不因此另立锚点。 */
    @Query("SELECT itemId FROM item_group_anchors WHERE groupId = :groupId")
    suspend fun anchorOf(groupId: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAnchor(anchor: ItemGroupAnchorEntity)

    @Query("DELETE FROM item_group_anchors WHERE groupId = :groupId")
    suspend fun deleteAnchor(groupId: String)

    /**
     * 时光流要的组信息：每条属于组（>1 人）的文档 → 组 id、锚点、组人数。
     * 锚点用标量子查询而不是 LEFT JOIN：本项目 sqlite 的方言不保证支持外连接。
     */
    @Query(
        "SELECT m.itemId AS itemId, m.groupId AS groupId, " +
            "(SELECT a.itemId FROM item_group_anchors a JOIN items ia ON ia.id = a.itemId " +
            "WHERE a.groupId = m.groupId AND ia.deletedAt IS NULL) AS anchorItemId, " +
            "(SELECT COUNT(*) FROM item_group_members m2 JOIN items i2 ON i2.id = m2.itemId " +
            "WHERE m2.groupId = m.groupId AND i2.deletedAt IS NULL) AS memberCount " +
            "FROM item_group_members m JOIN items i ON i.id = m.itemId " +
            "WHERE i.deletedAt IS NULL AND " +
            "(SELECT COUNT(*) FROM item_group_members m3 JOIN items i3 ON i3.id = m3.itemId " +
            "WHERE m3.groupId = m.groupId AND i3.deletedAt IS NULL) > 1"
    )
    fun observeGroupMap(): Flow<List<GroupMemberRow>>
}

/** `observeGroupOf` 的一行：组本身 + 锚点。 */
data class ItemGroupRow(
    val id: String,
    val createdAt: Long,
    val anchorItemId: String?,
)

/** `observeGroupMap` 的一行：成员、组、锚点、组人数。字段名必须与 SQL 别名一致。 */
data class GroupMemberRow(
    val itemId: String,
    val groupId: String,
    val anchorItemId: String?,
    val memberCount: Int,
)

// ------------------------------------------------ P11（1.1.0）：剪切板缓冲区 / 草稿

@Dao
interface BufferDao {

    @Query("SELECT * FROM buffer_entries WHERE state = 'PENDING' ORDER BY createdAt DESC")
    fun observePending(): Flow<List<BufferEntryEntity>>

    @Query("SELECT * FROM buffer_entries WHERE id = :id")
    suspend fun find(id: String): BufferEntryEntity?

    /** 去重：任何状态的历史行都算（存下/丢掉过的不再冒出来）。 */
    @Query("SELECT COUNT(*) FROM buffer_entries WHERE diggest = :diggest")
    suspend fun countByDigest(diggest: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: BufferEntryEntity)

    @Query("UPDATE buffer_entries SET state = :state WHERE id = :id")
    suspend fun markState(id: String, state: String): Int

    @Query("UPDATE buffer_entries SET state = 'DISMISSED' WHERE state = 'PENDING'")
    suspend fun dismissAll(): Int

    /** 非待处理历史，新→旧；仓库据此裁掉超过上限的旧行。 */
    @Query("SELECT id FROM buffer_entries WHERE state != 'PENDING' ORDER BY createdAt DESC")
    suspend fun historyIds(): List<String>

    @Query("DELETE FROM buffer_entries WHERE id = :id")
    suspend fun delete(id: String): Int
}

@Dao
interface DraftDao {

    @Query("SELECT * FROM note_drafts WHERE draftKey = :draftKey")
    suspend fun find(draftKey: String): NoteDraftEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entity: NoteDraftEntity)

    @Query("DELETE FROM note_drafts WHERE draftKey = :draftKey")
    suspend fun delete(draftKey: String): Int
}

// ------------------------------------------------ 2.0（B1）：导入作业 / 导入批次

@Dao
interface ImportJobDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(job: ImportJobEntity)

    @Query("SELECT * FROM import_jobs WHERE id = :id")
    suspend fun find(id: String): ImportJobEntity?

    /** 启动时找「还没收尾」的作业：有就弹「继续导入 / 放弃并清理」。 */
    @Query("SELECT * FROM import_jobs WHERE status = :status ORDER BY updatedAt DESC LIMIT 1")
    suspend fun latestWithStatus(status: String): ImportJobEntity?

    @Query("SELECT * FROM import_jobs ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun recent(limit: Int = 20): List<ImportJobEntity>

    @Query("UPDATE import_jobs SET done = :done, updatedAt = :now WHERE id = :id")
    suspend fun updateProgress(id: String, done: Int, now: Long): Int

    @Query("UPDATE import_jobs SET status = :status, updatedAt = :now WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, now: Long): Int

    @Query("DELETE FROM import_jobs WHERE id = :id")
    suspend fun delete(id: String): Int
}

@Dao
interface ImportBatchDao {

    @Insert
    suspend fun insert(batch: ImportBatchEntity): Long

    @Query("SELECT * FROM import_batches WHERE jobId = :jobId ORDER BY batchIndex ASC")
    suspend fun allFor(jobId: String): List<ImportBatchEntity>

    @Query("SELECT COUNT(*) FROM import_batches WHERE jobId = :jobId")
    suspend fun countFor(jobId: String): Int
}

// ------------------------------------------------ 2.0（B4）：任务 outbox

@Dao
interface TaskDao {

    /** `INSERT OR IGNORE`：同一 dedupeKey 已在队里就什么都不做（幂等入队）。 */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(task: TaskEntity): Long

    @Query("SELECT * FROM tasks WHERE dedupeKey = :dedupeKey LIMIT 1")
    suspend fun findByDedupe(dedupeKey: String): TaskEntity?

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun find(id: String): TaskEntity?

    @Query(
        "SELECT * FROM tasks WHERE status = 'PENDING' AND nextAt <= :now " +
            "ORDER BY nextAt ASC, createdAt ASC LIMIT 1"
    )
    suspend fun nextDue(now: Long): TaskEntity?

    @Query("SELECT * FROM tasks ORDER BY createdAt ASC, id ASC")
    suspend fun all(): List<TaskEntity>

    @Query("SELECT COUNT(*) FROM tasks")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM tasks WHERE status = :status")
    suspend fun countByStatus(status: String): Int

    @Query(
        "UPDATE tasks SET status = :status, attempts = :attempts, nextAt = :nextAt, " +
            "updatedAt = :now WHERE id = :id"
    )
    suspend fun update(id: String, status: String, attempts: Int, nextAt: Long, now: Long): Int

    /**
     * 原子认领：取出到期的那一条并立刻置 RUNNING。
     *
     * 两步包在同一个 `@Transaction` 里——两个 worker 同时来抢，只有一个能把
     * `status` 从 PENDING 改成 RUNNING（另一次 `nextDue` 已经看不到它）。
     */
    @Transaction
    suspend fun claimNext(now: Long): TaskEntity? {
        val t = nextDue(now) ?: return null
        val changed = update(t.id, "RUNNING", t.attempts, t.nextAt, now)
        return if (changed == 1) t.copy(status = "RUNNING", updatedAt = now) else null
    }
}
