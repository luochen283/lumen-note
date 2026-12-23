package dev.lumen.note.core.model

/**
 * 注册表的条目契约。
 *
 * [id] 必须全局唯一；[priority] 小的先被询问（便签优先于网页，避免纯文本被当成链接）。
 */
interface RegistryEntry {
    val id: String
    val priority: Int get() = 0
}

/**
 * 内容模块扩展点（[[D-005]] §6）。
 *
 * 新增一种内容类型 = 实现这个接口 + 在 AppContainer 的注册表里加一行。
 * **不用反射、不动态加载 Dex**：那需要 DexClassLoader、签名校验、版本兼容层，
 * 安全面（任意代码执行）与调试成本都不值，而本项目当前只有两种类型。
 */
interface ContentModule : RegistryEntry {
    val displayName: String

    fun canHandle(input: CaptureInput): Boolean

    /** 写库并返回新条目 id。实现方负责事务内写入，不得部分成功。 */
    suspend fun create(input: CaptureInput, ctx: CaptureContext): String
}

/**
 * `ContentModule.create` 能用到的东西。传上下文而不是整个容器，避免实现方拿到 DB 任意写。
 *
 * [categoryId] 是「这条默认落哪个盒子」，由调用方（读取 DataStore 里的默认盒子）决定；
 * 为 null 表示未分类。放在上下文里而不放进 [CaptureInput]，是因为它不属于用户输入的内容，
 * 属于「这次采集的会话状态」。
 */
interface CaptureContext {
    val now: Long
    val traceId: String
    val categoryId: String?
    fun newItemId(): String
}

/** 分类器扩展点。返回 null 表示「不表态」，不影响后续分类器与人工分类。 */
interface Classifier : RegistryEntry {
    suspend fun classify(item: Item): CategorySuggestion?
}

data class CategorySuggestion(
    val categoryId: String,
    val reason: String,
)

/**
 * 只读注册表快照。
 *
 * 构造时做三件事：校验 id 唯一、校验 id 非空、按 priority 稳定排序。
 * 之后不再接受修改——运行期改注册表会让「为什么这条走了那个模块」变得不可复现。
 */
class ModuleRegistry<T : RegistryEntry>(modules: List<T>) {

    val entries: List<T>

    init {
        val seen = HashSet<String>(modules.size)
        modules.forEach { module ->
            require(module.id.isNotBlank()) { "模块 id 不能为空：${module.javaClass.name}" }
            require(seen.add(module.id)) { "模块 id 重复：${module.id}" }
        }
        entries = modules.sortedBy { it.priority }
    }

    val size: Int get() = entries.size

    fun find(id: String): T? = entries.firstOrNull { it.id == id }

    fun firstMatch(predicate: (T) -> Boolean): T? = entries.firstOrNull(predicate)
}
