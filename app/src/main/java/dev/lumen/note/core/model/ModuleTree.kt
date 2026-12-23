package dev.lumen.note.core.model

/**
 * 模块分层（P7）：**主模块（域）→ 子模块** 的两层主从结构（[[D-005]] §6.1）。
 *
 * 用户的原话：*「爬虫只是 url 获取的一个子模块…时间轴应该作为文字处理的子模块存在…
 * 模块和子模块进行分层，形成一个主从结构」*。
 *
 * 这一层是**元数据**，不是新的注册表：真正的执行入口仍然是 `ModuleRegistry<ContentModule>`
 * （`note` / `web` / `rss` 三个内容模块 + 抓取管线）。分层回答的是「谁从属于谁」，
 * 让设置页/文档/排查能说清楚「这条东西是哪个域做的」，而不是再引一套运行时。
 *
 * 两条构造期校验（在 [ModuleTree] 的 init 里，不靠注释）：
 * 1. 全树 id 唯一且非空；
 * 2. 只有两层（根 = 主模块，其 children 才是子模块）——三层以上说明有人把树想复杂了。
 */
data class ModuleNode(
    val id: String,
    val displayName: String,
    val children: List<ModuleNode> = emptyList(),
)

class ModuleTree(roots: List<ModuleNode>) {

    val roots: List<ModuleNode> = roots

    private val nodesById: Map<String, ModuleNode>

    /** 子模块 id → 它的主模块 id（根不在表里）。 */
    private val parentById: Map<String, String>

    init {
        val nodes = LinkedHashMap<String, ModuleNode>()
        val parents = HashMap<String, String>()

        fun visit(node: ModuleNode, parent: String?) {
            require(node.id.isNotBlank()) { "模块 id 不能为空：${node.displayName}" }
            require(node.displayName.isNotBlank()) { "模块显示名不能为空：${node.id}" }
            require(nodes.put(node.id, node) == null) { "模块 id 重复：${node.id}" }
            if (parent != null) {
                parents[node.id] = parent
                require(node.children.isEmpty()) { "只做两层：子模块不能再有子模块（${node.id}）" }
            }
            node.children.forEach { visit(it, node.id) }
        }

        roots.forEach { visit(it, null) }
        nodesById = nodes
        parentById = parents
    }

    val all: List<ModuleNode> get() = nodesById.values.toList()

    fun has(id: String): Boolean = nodesById.containsKey(id)

    fun find(id: String): ModuleNode? = nodesById[id]

    fun childrenOf(id: String): List<ModuleNode> = nodesById[id]?.children.orEmpty()

    fun parentOf(id: String): String? = parentById[id]

    /** 子模块自己的主模块；根模块返回 null。 */
    fun rootOf(id: String): ModuleNode? = parentById[id]?.let { nodesById[it] }

    fun isSubmodule(id: String): Boolean = parentById.containsKey(id)

    /** 从根到自己的路径；查不到返回空表。例：`["url", "crawler"]`。 */
    fun pathOf(id: String): List<String> {
        if (!nodesById.containsKey(id)) return emptyList()
        val parent = parentById[id] ?: return listOf(id)
        return listOf(parent, id)
    }
}

/**
 * 拾光的模块主从树（P7 口径，[[D-005]] §6.1）。
 *
 * | 主模块 | 子模块 |
 * |---|---|
 * | 文字处理 `text` | 便签 `note` · 时间轴 `timeline` |
 * | URL 获取 `url` | 网页条目 `web` · 爬虫 `crawler` · RSS `rss` · 快照 `snapshot` |
 *
 * `note` / `web` / `rss` 同时是 `ModuleRegistry<ContentModule>` 里的条目 id——同一套 id
 * 贯穿两层，不另起名字，否则「这条走了哪个模块」会出现两个叫法。
 */
object ShiguangModuleTree {

    const val TEXT = "text"
    const val URL = "url"

    const val NOTE = "note"
    const val TIMELINE = "timeline"
    const val WEB = "web"
    const val CRAWLER = "crawler"
    const val RSS = "rss"
    const val SNAPSHOT = "snapshot"

    val roots: List<ModuleNode> = listOf(
        ModuleNode(
            id = TEXT,
            displayName = "文字处理",
            children = listOf(
                ModuleNode(NOTE, "便签"),
                ModuleNode(TIMELINE, "时间轴"),
            ),
        ),
        ModuleNode(
            id = URL,
            displayName = "URL 获取",
            children = listOf(
                ModuleNode(WEB, "网页条目"),
                ModuleNode(CRAWLER, "爬虫"),
                ModuleNode(RSS, "RSS"),
                ModuleNode(SNAPSHOT, "快照"),
            ),
        ),
    )

    val tree: ModuleTree = ModuleTree(roots)
}
