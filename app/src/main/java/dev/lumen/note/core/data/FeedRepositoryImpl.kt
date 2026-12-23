package dev.lumen.note.core.data

import androidx.room.withTransaction
import dev.lumen.note.core.model.FeedEntry
import dev.lumen.note.core.model.FeedEntryDraft
import dev.lumen.note.core.model.FeedRepository
import dev.lumen.note.core.model.FeedSource
import dev.lumen.note.core.model.FeedState
import dev.lumen.note.core.model.Ids
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/** P9 订阅仓库实现：只有这一处写 `feed_sources` / `feed_entries`。 */
class FeedRepositoryImpl(private val db: ShiguangDatabase) : FeedRepository {

    private val dao = db.feedDao()

    override fun observeSources(): Flow<List<FeedSource>> =
        combine(dao.observeSources(), dao.observeEntryCounts()) { sources, counts ->
            val byId = counts.associate { it.sourceId to it.entryCount }
            sources.map { it.toModel(byId[it.id] ?: 0) }
        }

    override fun observeEntries(sourceId: String): Flow<List<FeedEntry>> =
        dao.observeEntries(sourceId).map { list -> list.map { it.toModel() } }

    override fun observeAllEntries(): Flow<List<FeedEntry>> =
        dao.observeAllEntries().map { list -> list.map { it.toModel() } }

    override suspend fun findSource(id: String): FeedSource? = dao.findSource(id)?.toModel()

    override suspend fun findSourceByUrl(url: String): FeedSource? = dao.findSourceByUrl(url)?.toModel()

    override suspend fun findEntry(id: String): FeedEntry? = dao.findEntry(id)?.toModel()

    override suspend fun insertSource(source: FeedSource): Result<String> = runCatching {
        dao.insertSource(source.toEntity())
        source.id
    }

    override suspend fun applyParsed(
        sourceId: String,
        feedTitle: String,
        entries: List<FeedEntryDraft>,
        now: Long,
    ): Result<Int> = runCatching {
        db.withTransaction {
            val existing = dao.entriesFor(sourceId).associateBy { it.link }
            var inserted = 0
            val matched = mutableSetOf<String>()
            entries.forEachIndexed { index, draft ->
                val old = existing[draft.link]
                if (old == null) {
                    val newId = Ids.newItemId()
                    dao.insertEntry(
                        FeedEntryEntity(
                            id = newId,
                            sourceId = sourceId,
                            position = index,
                            title = draft.title,
                            link = draft.link,
                            summary = draft.summary,
                            publishedAt = draft.publishedAt,
                            fetchedAt = now,
                        )
                    )
                    matched += newId
                    inserted += 1
                } else {
                    dao.updateEntry(old.id, draft.title, draft.summary, index, draft.publishedAt, now)
                    matched += old.id
                }
            }
            // 旧条目如果已经不在这次 feed 里，不能继续占着 position 0「装最新」：
            // 统一挪到这次条目后面（按它们原来的相对次序）。
            val rest = dao.entriesFor(sourceId).filter { it.id !in matched }.sortedBy { it.position }
            rest.forEachIndexed { i, e -> dao.setPosition(e.id, entries.size + i) }
            val source = dao.findSource(sourceId)
            dao.markRefreshed(
                id = sourceId,
                title = feedTitle.ifBlank { source?.title.orEmpty() },
                siteName = source?.siteName,
                now = now,
            )
            inserted
        }
    }

    override suspend fun markSourceFailed(sourceId: String, message: String, now: Long): Result<Unit> =
        runCatching {
            val rows = dao.markFailed(sourceId, message, now)
            check(rows > 0) { "信源不存在：$sourceId" }
        }

    override suspend fun attachSnapshot(entryId: String, fileName: String, sha256: String, bytes: Long): Result<Unit> =
        runCatching {
            val rows = dao.attachSnapshot(entryId, fileName, sha256, bytes)
            check(rows > 0) { "条目不存在：$entryId" }
        }

    override suspend fun latestEntry(sourceId: String): FeedEntry? = dao.latestEntry(sourceId)?.toModel()

    override suspend fun allEntries(sourceId: String): List<FeedEntry> = dao.allEntries(sourceId).map { it.toModel() }
}

private fun FeedSourceEntity.toModel(entryCount: Int = 0): FeedSource = FeedSource(
    id = id,
    url = url,
    title = title,
    siteName = siteName,
    createdAt = createdAt,
    updatedAt = updatedAt,
    lastFetchedAt = lastFetchedAt,
    lastState = FeedState.fromDb(lastState),
    lastError = lastError,
    entryCount = entryCount,
)

private fun FeedSource.toEntity(): FeedSourceEntity = FeedSourceEntity(
    id = id,
    url = url,
    title = title,
    siteName = siteName,
    createdAt = createdAt,
    updatedAt = updatedAt,
    lastFetchedAt = lastFetchedAt,
    lastState = lastState.name,
    lastError = lastError,
)

private fun FeedEntryEntity.toModel(): FeedEntry = FeedEntry(
    id = id,
    sourceId = sourceId,
    position = position,
    title = title,
    link = link,
    summary = summary,
    publishedAt = publishedAt,
    fetchedAt = fetchedAt,
    snapshotFile = snapshotFile,
    snapshotSha256 = snapshotSha256,
    snapshotBytes = snapshotBytes,
)
