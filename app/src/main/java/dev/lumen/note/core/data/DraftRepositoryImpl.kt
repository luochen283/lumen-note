package dev.lumen.note.core.data

import dev.lumen.note.core.model.DraftRepository
import dev.lumen.note.core.model.NoteDraft

/**
 * 便签草稿仓库（1.1.0，[[D-005]] §16.6）。
 *
 * 每次正文变化写一行（REPLACE 主键），保存成功后删掉。
 * 用 Room 的写事务做持久化：进程被杀/没电时，最后**已完成**的那次写入还在；
 * 不吹「零丢失」——最后一次按键若还没落到磁盘，仍旧会丢，但窗口从「整个编辑过程」
 * 缩到了「最后一次写入之前的一瞬」。这一点写在设计口径里，不假装成绝对。
 */
class DraftRepositoryImpl(private val db: ShiguangDatabase) : DraftRepository {

    private val dao = db.draftDao()

    override suspend fun find(key: String): NoteDraft? = dao.find(key)?.let {
        NoteDraft(key = it.draftKey, body = it.body, categoryId = it.categoryId, updatedAt = it.updatedAt)
    }

    override suspend fun save(draft: NoteDraft): Result<Unit> = runCatching {
        dao.put(
            NoteDraftEntity(
                draftKey = draft.key,
                body = draft.body,
                categoryId = draft.categoryId,
                updatedAt = draft.updatedAt,
            )
        )
    }

    override suspend fun delete(key: String): Result<Unit> = runCatching {
        dao.delete(key)
        Unit
    }
}
