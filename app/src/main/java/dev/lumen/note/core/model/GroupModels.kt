package dev.lumen.note.core.model

import kotlinx.coroutines.flow.Flow

/**
 * P10：关联文档 = **组**（扁平集合），不是边。
 *
 * 用户第四轮反馈先要「关联文档」，第五轮指出：只要按边来存，`a-b`、`b-c` 之后再 `c-a`
 * 必然成环。P9.1 用「星形 + 并查集挡环」只是不打环，语义上 b 与 c 并不互认。
 * 用户拍板「搞个组？搞点边我感觉就一定会出现环问题」——所以改成组：
 *
 * - 一个条目**最多属于一个组**（`item_group_members.itemId` 是主键）。
 * - 组是**集合**，不是树：**没有父子、不做嵌套**。这一条是刻意的，见下。
 * - 「关联」只有两种操作：把若干条目并进同一个组（[ItemGroupRepository.join]）、
 *   把一条移出组（[ItemGroupRepository.leave]）。
 *
 * **为什么不做组嵌套**（用户点名要考虑）：
 * 组一旦能套组，就重新需要「父子边 + 环检测 + 深度上限 + 删父组时子组怎么办」，
 * 等于把刚甩掉的图问题请回来，还多一层「同一篇文档同时属于祖先组与子组」的歧义
 * （详情页该显示同组全部还是只显示直接父组？计数算不算祖先成员？）。
 * V1 只有扁平组：语义单一、无环、无深度、合并就是集合并集，行为可穷举。
 * 将来真需要层级，正确形态是「标签（多对多）+ 组（最强绑定）」两套并存，
 * 而不是把组改成树。
 */
data class ItemGroup(
    val id: String,
    val createdAt: Long,
    /** 1.1.0：用户第一个选定的那篇（藤蔓覆盖更重的锚点）。可能暂无（旧数据/锚点被硬删）。 */
    val anchorItemId: String? = null,
)

/**
 * 1.1.0：时光流画藤蔓所需的组信息（[ItemGroupRepository.observeGroupMap] 的 value）。
 *
 * [memberCount] 是组内人数（含自己）：人数越多，元素框被藤蔓覆盖得越重；
 * [anchorItemId] 是用户第一个选定的那篇，它的藤蔓又比同组其他成员多一档。
 */
data class GroupVineInfo(
    val groupId: String,
    val memberCount: Int,
    val anchorItemId: String? = null,
) {
    fun isAnchor(itemId: String): Boolean = itemId == anchorItemId

    /**
     * 藤蔓覆盖档（纯函数，能单测）：0 = 不画；1 = 轻（角上一小段）；2 = 中；3 = 重（绕框）。
     *
     * 规则：`members - 2` 为基数（2 人 → 1 档），锚点多一档，封顶 3。
     * 两条用户原话：**「组内关联越多，元素框被藤蔓覆盖得越多」**、
     * **「用户选定了 a，后来再次选定了 b 或 c 或 d，那么 a 就长出来的比较多」**。
     */
    fun vineLevel(itemId: String): Int {
        val base = when {
            memberCount <= 1 -> 0
            memberCount == 2 -> 1
            memberCount == 3 -> 2
            else -> 3
        }
        if (base == 0) return 0
        return if (isAnchor(itemId)) minOf(3, base + 1) else base
    }
}

/**
 * 1.1.0：列表里「相邻同组」的连接判定（纯函数，能单测）。
 *
 * 给一串按显示顺序排列的条目 id 与「id → 组 id」，返回「这一条要向下一条伸连接」的 id 集合。
 * 只有**紧邻**且同组才连：中间隔着别的组的文档时硬拉一根藤穿过去会像在说谎。
 */
fun connectedToNextIds(order: List<String>, groupOf: Map<String, String>): Set<String> {
    val out = LinkedHashSet<String>()
    for (i in 0 until order.size - 1) {
        val a = order[i]
        val b = order[i + 1]
        val ga = groupOf[a]
        if (ga != null && ga == groupOf[b]) out.add(a)
    }
    return out
}

/**
 * [ItemGroupRepository.join] 的结果，用来给界面说人话。
 *
 * [groupId] 为空 = 输入不足两条（没做任何事）。
 * [added] = 新加进组的条数；[merged] = 从别的组并过来的条数（不是新文档，只是换了组）。
 */
data class GroupJoin(
    val groupId: String = "",
    val members: Int = 0,
    val added: Int = 0,
    val merged: Int = 0,
)

/**
 * 跨组并组时「以谁为准」：[memberships] 是「候选组 id → 该组当前人数」。
 *
 * 规则是**人最多的那个**，一样多时取先遇到的一个——这只决定并完之后组 id 归谁，
 * 不影响最终成员集合（并完都是那一堆人）。提成纯函数是为了能直接测这条规则：
 * 它是 `join` 里唯一带判断的一步，其余都是读写。
 */
fun pickTargetGroup(memberships: Map<String, Int>): String? =
    memberships.maxByOrNull { it.value }?.key

interface ItemGroupRepository {

    /**
     * 每个条目「同组其他成员」的篇数（藤蔓徽标）。
     * 组里 3 条 → 每条的计数都是 2；不在组里或组里只有自己 → 不在 map 里。
     */
    fun observeCounts(): Flow<Map<String, Int>>

    /** 详情页「关联文档」：同组的其他条目（排除已软删的）。 */
    fun observeRelatedItems(itemId: String): Flow<List<Item>>

    /** 这一条所在的组；不在组里返回 null。 */
    fun observeGroupOf(itemId: String): Flow<ItemGroup?>

    /**
     * 1.1.0：每条属于组（>1 人）的文档 → 组信息（组 id / 人数 / 锚点）。
     * 没有组的条目不在 map 里。时光流据此画藤蔓覆盖与相邻连接。
     */
    fun observeGroupMap(): Flow<Map<String, GroupVineInfo>>

    /**
     * 把 [ids] 并进同一个组：
     * 都不在任何组 → 新建一个组；部分已在组里 → 以人多的那个组为目标，把其余的并过来
     * （并完若旧组空了就删掉）。输入不足两条或全在同一组时不写任何行。
     */
    suspend fun join(ids: Collection<String>, now: Long): Result<GroupJoin>

    /** 把一条移出组。组里只剩它自己时，组解散（不留一人组）。 */
    suspend fun leave(itemId: String): Result<Unit>
}
