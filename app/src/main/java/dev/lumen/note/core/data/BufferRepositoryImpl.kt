package dev.lumen.note.core.data

import androidx.room.withTransaction
import dev.lumen.note.core.model.BufferCaptureResult
import dev.lumen.note.core.model.BufferDetected
import dev.lumen.note.core.model.BufferEntry
import dev.lumen.note.core.model.BufferKind
import dev.lumen.note.core.model.BufferRepository
import dev.lumen.note.core.model.BufferState
import dev.lumen.note.core.model.Ids
import dev.lumen.note.core.model.SensitiveDetector
import dev.lumen.note.core.model.clipDigest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 剪切板缓冲区仓库（1.1.0，[[D-005]] §16.1）。
 *
 * 写入口只有 [addClipboard]（剪贴板）与 [markPromoted]/[dismiss]（用户拍板）。
 * 历史行不删只换状态（[BufferState.DIMISSED] / [BufferState.PROMOTED]），
 * 这样才能做到「同一段剪贴板在每次回到应用时被读到，但不反复冒出来」；
 * 历史只保留最近 [HISTORY_KEEP] 条，防止表无限长。
 */
class BufferRepositoryImpl(private val db: ShiguangDatabase) : BufferRepository {

    private val dao = db.bufferDao()

    override fun observePending(): Flow<List<BufferEntry>> =
        dao.observePending().map { rows -> rows.map { it.toModel() } }

    override suspend fun find(id: String): BufferEntry? = dao.find(id)?.toModel()

    override suspend fun addClipboard(detected: BufferDetected, sourceApp: String?, now: Long): BufferCaptureResult {
        // 兜底：即使调用方绕过 ClipboardGrate 直接调仓库，疑似凭据也不落库。
        if (SensitiveDetector.looksSensitive(detected.text)) return BufferCaptureResult.SENSITIVE
        val diggest = clipDigest(detected.text)
        // 查重与插入放在同一个事务里：两次几乎同时到达的剪贴板读取
        // （例如回到前台与新意图接踵而至）不能都查到「没有」然后各插一行。
        return db.withTransaction {
            if (dao.countByDigest(diggest) > 0) return@withTransaction BufferCaptureResult.DUPLICATE
            val entity = BufferEntryEntity(
                id = Ids.newItemId(),
                kind = detected.kind.name,
                text = detected.text,
                url = detected.url,
                sourceApp = sourceApp,
                state = BufferState.PENDING.name,
                sensitive = false,
                diggest = diggest,
                createdAt = now,
            )
            dao.insert(entity)
            pruneHistory()
            BufferCaptureResult.ADDED
        }
    }

    override suspend fun markPromoted(id: String): Result<Unit> = runCatching {
        val rows = dao.markState(id, BufferState.PROMOTED.name)
        if (rows == 0) error("缓冲区里没有这一条：$id")
        Unit
    }

    override suspend fun dismiss(id: String): Result<Unit> = runCatching {
        val rows = dao.markState(id, BufferState.DIMISSED.name)
        if (rows == 0) error("缓冲区里没有这一条：$id")
        Unit
    }

    override suspend fun dismissAll(): Result<Int> = runCatching { dao.dismissAll() }

    private suspend fun pruneHistory() {
        val ids = dao.historyIds()
        if (ids.size <= HSTORY_KEEP) return
        for (i in HSTORY_KEEP until ids.size) {
            dao.delete(ids[i])
        }
    }

    private fun BufferEntryEntity.toModel(): BufferEntry = BufferEntry(
        id = id,
        kind = BufferKind.entries.firstOrNull { it.name == this.kind } ?: BufferKind.TEXT,
        text = text,
        url = url,
        sourceApp = sourceApp,
        state = BufferState.entries.firstOrNull { it.name == state } ?: BufferState.PENDING,
        sensitive = sensitive,
        diggest = diggest,
        createdAt = createdAt,
    )

    companion object {
        /** 非待处理历史最多留这么多行（去重记忆）。 */
        const val HSTORY_KEEP = 80
    }
}
