package dev.lumen.note.core.model

import kotlinx.coroutines.flow.Flow

/**
 * P9：订阅信源与订阅条目（从 `items` 里拆出来的独立一类数据）。
 *
 * 用户第四轮反馈：RSS 地址被当成一个普通「订阅」条目，正文是整张条目列表——
 * 「把 rss 显示拆开，在二级菜单中单独列出部分；收到 rss 连接即默认作为信源录入」。
 * 所以信源 / 条目各有自己的表（`feed_sources` / `feed_entries`），**不再占 `items` 的行**。
 */

enum class FeedState {
    PENDING,
    OK,
    FAILED,
    ;

    companion object {
        fun fromDb(raw: String?): FeedState = entries.firstOrNull { it.name == raw } ?: PENDING
    }
}

/** 一个订阅信源。`entryCount` 由仓库把计数流合并进来，不是表里的列。 */
data class FeedSource(
    val id: String,
    val url: String,
    val title: String,
    val siteName: String? = null,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
    val lastFetchedAt: Long? = null,
    val lastState: FeedState = FeedState.PENDING,
    val lastError: String? = null,
    val entryCount: Int = 0,
)

/** 订阅源里的一条。`position` 0 = 最新（feed 原文顺序）。 */
data class FeedEntry(
    val id: String,
    val sourceId: String,
    val position: Int,
    val title: String,
    val link: String,
    val summary: String = "",
    val publishedAt: Long? = null,
    val fetchedAt: Long,
    val snapshotFile: String? = null,
    val snapshotSha256: String? = null,
    val snapshotBytes: Long? = null,
)

/** 解析出来待落库的一条（还没有 id，属数据面之前的中间形状）。 */
data class FeedEntryDraft(
    val title: String,
    val link: String,
    val summary: String = "",
    val publishedAt: Long? = null,
)

/** 订阅仓库。实现放 core/data；接口在 model，UI/管线只认这一层。 */
interface FeedRepository {
    fun observeSources(): Flow<List<FeedSource>>

    fun observeEntries(sourceId: String): Flow<List<FeedEntry>>

    /** 全部条目（按 sourceId + position 排）。订阅页一次订阅就够了，不必按信源开 N 个 Flow。 */
    fun observeAllEntries(): Flow<List<FeedEntry>>

    suspend fun findSource(id: String): FeedSource?

    suspend fun findSourceByUrl(url: String): FeedSource?

    suspend fun findEntry(id: String): FeedEntry?

    /** 新建信源。`url` 唯一索引会挡重名；去重由 CaptureService 先查一次。 */
    suspend fun insertSource(source: FeedSource): Result<String>

    /**
     * 一次抓取解析的结果落库：新条目插入、已有条目更新标题/摘要/次序；
     * 信源标题与 `lastFetchedAt/lastState=OK` 一并写。返回**新插入的条数**。
     */
    suspend fun applyParsed(
        sourceId: String,
        feedTitle: String,
        entries: List<FeedEntryDraft>,
        now: Long,
    ): Result<Int>

    /** 抓取/解析失败：只记状态，不删已有条目。 */
    suspend fun markSourceFailed(sourceId: String, message: String, now: Long): Result<Unit>

    /** 给一条条目挂上它的快照文件。 */
    suspend fun attachSnapshot(entryId: String, fileName: String, sha256: String, bytes: Long): Result<Unit>

    /** 最新一条（position 最小）。没有条目返回 null。 */
    suspend fun latestEntry(sourceId: String): FeedEntry?

    suspend fun allEntries(sourceId: String): List<FeedEntry>
}

/** P9：订阅条的「最新 / 往期」折叠口径（纯函数，不在 UI 里再写一遍）。 */
data class FeedDigest(
    val latest: FeedEntry? = null,
    val older: List<FeedEntry> = emptyList(),
) {
    val olderCount: Int get() = older.size
}

fun digestFeed(entries: List<FeedEntry>): FeedDigest {
    if (entries.isEmpty()) return FeedDigest()
    val ordered = entries.sortedBy { it.position }
    return FeedDigest(latest = ordered.first(), older = ordered.drop(1))
}
