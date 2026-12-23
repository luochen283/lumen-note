package dev.lumen.note.core.model

/** 模块生命周期状态（P7 的「生命周期管理，简单做一下」）。 */
enum class ModulePhase { REGISTERED, ACTIVE, STOPPED }

/**
 * 模块生命周期管理：注册 → 启动（ACTIVE）→ 停止（STOPPED）。
 *
 * 规则只有三条，都是可测的：
 * 1. 注册表里的每个模块初始是 [ModulePhase.REGISTERED]，**不**参与分派；
 * 2. [start] 之后是 [ModulePhase.ACTIVE]——只有 ACTIVE 的模块才会被 `CaptureService` 询问；
 * 3. [stop] 之后是 [ModulePhase.STOPPED]，再 [start] 可以回到 ACTIVE（幂等）。
 *
 * 为什么不引 Lifecycle 库 / 不做热插拔：这个应用没有动态模块，生命周期要解决的就是
 * 「启动时哪些模块可用」与「关掉一个模块的入口」，一个三态枚举足够。多了就是演戏。
 */
class ModuleHost(private val registry: ModuleRegistry<ContentModule>) {

    private val phases: MutableMap<String, ModulePhase> =
        registry.entries.associate { it.id to ModulePhase.REGISTERED }.toMutableMap()

    fun phaseOf(id: String): ModulePhase? = phases[id]

    /** 未知 id 返回 false（不抛异常：调用方可能是从注册表外拿来的字符串）。 */
    fun start(id: String): Boolean {
        if (!phases.containsKey(id)) return false
        phases[id] = ModulePhase.ACTIVE
        return true
    }

    fun stop(id: String): Boolean {
        if (!phases.containsKey(id)) return false
        phases[id] = ModulePhase.STOPPED
        return true
    }

    /** 启动全部注册模块，返回变 ACTIVE 的个数。`AppContainer` 初始化时调一次。 */
    fun startAll(): Int {
        var count = 0
        phases.keys.forEach { id ->
            phases[id] = ModulePhase.ACTIVE
            count += 1
        }
        return count
    }

    fun isActive(id: String): Boolean = phases[id] == ModulePhase.ACTIVE

    /** 当前可被分派的模块（按注册表原顺序）。 */
    fun activeEntries(): List<ContentModule> = registry.entries.filter { isActive(it.id) }
}
