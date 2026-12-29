package dev.lumen.note.core.data

import androidx.room.withTransaction
import dev.lumen.note.core.model.GroupJoin
import dev.lumen.note.core.model.GroupVineInfo
import dev.lumen.note.core.model.Ids
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemGroup
import dev.lumen.note.core.model.ItemGroupRepository
import dev.lumen.note.core.model.pickTargetGroup
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 关联文档仓库实现（P10：组，不是边）。
 *
 * 全部写入都在一个事务里：`join` 会「挪人 + 删空组」，中途失败留下半个组的代价太高。
 *
 * **这里没有一行环检测代码**，因为组结构上不可能成环：`item_group_members.itemId` 是主键，
 * 一条文档最多属于一个组，并组只是把行从旧组改到新组，不存在「同一篇同时挂在两个组下」
 * 的分叉，也就无法绕回来闭合。噪声全在边的模型里，不在集合里。
 */
class ItemGroupRepositoryImpl(private val db: ShiguangDatabase) : ItemGroupRepository {

    private val dao = db.itemGroupDao()

    /**
     * 角标与藤蔓同源（2.0 · F6）：都从 [observeGroupMap] 派生，不再各查一套 SQL。
     * 软删/恢复/硬删时两者必然同时变化，不会出现「角标掉了藤蔓还在」。
     */
    override fun observeCounts(): Flow<Map<String, Int>> =
        observeGroupMap().map { map ->
            map.mapValues { (_, info) -> info.memberCount - 1 }
        }

    override fun observeRelatedItems(itemId: String): Flow<List<Item>> =
        dao.observeRelatedItems(itemId).map { list -> list.map { it.toModel() } }

    override fun observeGroupOf(itemId: String): Flow<ItemGroup?> =
        dao.observeGroupOf(itemId).map { e ->
            e?.let { ItemGroup(id = it.id, createdAt = it.createdAt, anchorItemId = it.anchorItemId) }
        }

    override fun observeGroupMap(): Flow<Map<String, GroupVineInfo>> =
        dao.observeGroupMap().map { rows ->
            rows.associate {
                it.itemId to GroupVineInfo(
                    groupId = it.groupId,
                    memberCount = it.memberCount,
                    anchorItemId = it.anchorItemId,
                )
            }
        }

    /**
     * 并组。
     *
     * 规则（只有这五步，没有环检测）：
     *
     * 1. 都不在任何组 → 建一个新组，把这批人放进去。
     * 2. 有人在组里 → [pickTargetGroup] 选**人最多**的那个组当目标（并列时取先遇到的）。
     * 3. 其余组**整组搬**进目标组，不是只搬用户选中的那几条。
     *    漏掉这一步就会出「并完之后同一堆人还散在两个组」——比成环更难查的错。
     * 4. 搬空的旧组删掉。
     * 5. 返回 `added`（本来没组、这次新进组的条数）与 `merged`（从别的组并过来的条数），
     *    界面据此说人话：`merged > 0` 时告诉用户「还合并了别组的几篇」。
     */
    override suspend fun join(ids: Collection<String>, now: Long): Result<GroupJoin> = runCatching {
        // 2.0 回收站隔离：软删条目不能进组、不能触发建组/并组，也不能把提示人数算进去。
        val alive = db.itemDao().aliveIds(ids.distinct()).toSet()
        val list = ids.distinct().filter { it in alive }
        if (list.size < 2) return@runCatching GroupJoin()
        db.withTransaction {
            val currentOf = list.associateWith { dao.groupIdOf(it) }
            val touched = currentOf.values.filterNotNull().distinct()
            val target = pickTargetGroup(touched.associateWith { dao.memberCount(it) })
                ?: Ids.newItemId().also { dao.insertGroup(ItemGroupEntity(id = it, createdAt = now)) }

            // 要搬的人 = 选中但还没组的 + 其余被触及组的**全部**成员（整组搬）。
            // 2.0 回收站隔离：整组搬连组里软删的旧行一起搬走，它们恢复后仍挂在并过去的新组里。
            val movers = LinkedHashMap<String, String?>()
            for (itemId in list) {
                if (currentOf[itemId] == null) movers[itemId] = null
            }
            for (g in touched) {
                if (g == target) continue
                for (member in dao.allMembersOf(g)) movers.putIfAbsent(member, g)
            }
            // 目标组里已经在的人不用动。
            for (member in dao.allMembersOf(target)) movers.remove(member)

            var added = 0
            var merged = 0
            for ((itemId, from) in movers) {
                val source = dao.rawGroupIdOf(itemId)
                if (source == target) continue
                dao.putMember(ItemGroupMemberEntity(itemId = itemId, groupId = target, joinedAt = now))
                if (from == null && source == null) added++ else merged++
            }

            // 搬空的旧组删掉（成员行已随 putMember 改到目标组，这里只剩空壳）。
            for (g in touched) {
                if (g != target && dao.rawMemberCount(g) == 0) {
                    dao.deleteGroup(g)
                    dao.deleteAnchor(g)
                }
            }

            // 1.1.0：锚点 = 用户**第一个选定**的那篇。旧数据没有锚点时补一个：
            // 仍按本次选定的顺序找第一篇已进目标组的；都没有才退回组内最早加入的成员。
            if (dao.anchorOf(target) == null) {
                val anchor = list.firstOrNull { dao.groupIdOf(it) == target }
                    ?: dao.firstMember(target)
                if (anchor != null) {
                    dao.putAnchor(ItemGroupAnchorEntity(groupId = target, itemId = anchor))
                }
            }

            GroupJoin(
                groupId = target,
                members = dao.memberCount(target),
                added = added,
                merged = merged,
            )
        }
    }

    /**
     * 把一条移出组。
     *
     * 组里只剩它自己时连组一起解散（「不留一人组」）：一个人挂在组里既没有信息量，
     * 又会让「关联 0 篇」这种不可能的状态出现在界面上。删条目导致的残组由
     * `observeCounts` 的 `> 1` 过滤兜住（那条路径没有 UI 能触发 leave）。
     */
    override suspend fun leave(itemId: String): Result<Unit> = runCatching {
        db.withTransaction {
            val groupId = dao.groupIdOf(itemId) ?: return@withTransaction
            val wasAnchor = dao.anchorOf(groupId) == itemId
            dao.deleteMember(itemId)
            if (dao.memberCount(groupId) <= 1) {
                dao.deleteMembersOfGroup(groupId)
                dao.deleteGroup(groupId)
                dao.deleteAnchor(groupId)
            } else if (wasAnchor || dao.anchorOf(groupId) == null) {
                // 锚点走了：顺位给组里最早加入的那篇，组不会没有锚点。
                val next = dao.firstMember(groupId)
                if (next == null) dao.deleteAnchor(groupId)
                else dao.putAnchor(ItemGroupAnchorEntity(groupId = groupId, itemId = next))
            }
        }
    }
}
