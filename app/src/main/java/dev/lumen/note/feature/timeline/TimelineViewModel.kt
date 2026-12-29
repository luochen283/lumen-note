package dev.lumen.note.feature.timeline

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.lumen.note.ShiguangApp
import dev.lumen.note.core.auth.CaptureCaller
import dev.lumen.note.core.capture.CaptureService
import dev.lumen.note.core.data.PrefsStore
import dev.lumen.note.core.design.BirdVisit
import dev.lumen.note.core.design.BirdVisitSchedule
import dev.lumen.note.core.design.BoxChipUi
import dev.lumen.note.core.design.TimeFormat
import dev.lumen.note.core.model.BufferEntry
import dev.lumen.note.core.model.BufferRepository
import dev.lumen.note.core.model.CaptureTarget
import dev.lumen.note.core.model.CategoryRepository
import dev.lumen.note.core.model.GroupVineInfo
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemCounts
import dev.lumen.note.core.model.ItemGroupRepository
import dev.lumen.note.core.model.ItemRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * 时光流的筛选口径（[[D-005]] §8.4 屏幕 1）。
 *
 * 三种状态缺一不可：只给「全部」与「盒子」的话，未分类条目就没有入口；
 * 只给「全部」与「未分类」的话，用户点不到自己的盒子。
 * 用 sealed 而不是 `String?` + 布尔：`null` 同时可能表示「全部」和「未分类」，
 * 那种写法一定会有一处判断写反。
 */
sealed interface TimelineFilter {
    data object All : TimelineFilter
    data object Uncategorized : TimelineFilter
    data class Box(val id: String) : TimelineFilter
}

/**
 * P9：按当前筛选决定「新建落到哪个盒子」。
 *
 * 停在某个盒子里 → 显式落进该盒（用户报的 bug：新建的便签跑去了未分类）；
 * 停在「未分类」→ 显式 `CaptureTarget(null)`（不再被默认盒子半路改道）；
 * 在「全部」→ null，走 DataStore 的默认盒子（老行为）。
 */
internal fun captureTargetFor(filter: TimelineFilter): CaptureTarget? = when (filter) {
    is TimelineFilter.Box -> CaptureTarget(filter.id)
    TimelineFilter.Uncategorized -> CaptureTarget(null)
    TimelineFilter.All -> null
}

/**
 * 时光流界面的状态。
 *
 * [groups] 已按天分好组，UI 只负责画，不再做时间判断——
 * 分组逻辑放在 [TimeFormat] 里才能被单测覆盖（[[D-005]] §4.4）。
 */
data class TimelineUiState(
    val groups: List<TimeFormat.DayGroup> = emptyList(),
    val boxes: List<BoxChipUi> = emptyList(),
    val filter: TimelineFilter = TimelineFilter.All,
    /** 搜索框里的原文。非空时 [groups] 是搜索结果，盒子筛选暂时让位（见 [TimelineViewModel.setQuery]）。 */
    val query: String = "",
    val total: Int = 0,
    val uncategorizedCount: Int = 0,
    val trashCount: Int = 0,
    val loading: Boolean = true,
    /** P9：每个条目被关联的篇数（藤蔓徽标）。没有关联的条目不在 map 里。 */
    val linkCounts: Map<String, Int> = emptyMap(),
    /** 1.1.0：组信息（人数/锚点）→ 每条条目的藤蔓覆盖重与本地相邻连接。 */
    val groupVines: Map<String, GroupVineInfo> = emptyMap(),
    /** 1.1.0：剪贴板缓冲区里等用户拍板的条目（新→旧）。 */
    val bufferEntries: List<BufferEntry> = emptyList(),
)

/**
 * 时光流 ViewModel（[[D-005]] §4.1）。
 *
 * 数据源只有仓库的 Flow，写入只有一个入口 `CaptureService`（新建）与
 * `ItemRepository.moveToCategory`（归类）。**界面不直接碰 Room**，
 * 这样「列表怎么变」永远只有一条路径。
 *
 * 不缓存 `now()`：每次 Flow 发射时现取当前时间，否则跨过午夜后「今天/昨天」的标签会一直不变。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TimelineViewModel(
    private val items: ItemRepository,
    private val categories: CategoryRepository,
    private val capture: CaptureService,
    /**
     * P10：关联文档 = **组**（手动并组 + 时光流上的藤蔓徽标）。
     *
     * P9 用的是两两成对的边，用户指出 `a-b`→`b-c`→`c-a` 必然成环；改成组之后
     * 一条文档最多属于一个组，结构上不可能有环（[[D-006]] K53）。
     */
    private val groups: ItemGroupRepository,
    /** 1.1.0：剪贴板缓冲区（用户点「存下」才走 CaptureService）。 */
    private val buffer: BufferRepository,
    /**
     * 2.0 · F3：多选态存这里，旋转 / 进程重建不丢。
     * null（纯逻辑单测 / 未注入）时退化为内存态，行为与原来局部 remember 等价。
     */
    private val savedStateHandle: SavedStateHandle? = null,
    /** P17 · B3：鸟的访客排期（birdLastVisitAt / birdNextVisitAt）读写在 DataStore。 */
    private val prefs: PrefsStore? = null,
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val filter = MutableStateFlow<TimelineFilter>(TimelineFilter.All)
    private val query = MutableStateFlow("")
    private val _message = MutableStateFlow<String?>(null)

    /**
     * 2.0 · F3：多选态。
     *
     * 原来 `selecting` / `selectedIds` 是 TimelineScreen 里的 `remember`：旋转即丢。
     * 现在存进 [SavedStateHandle]，转屏、进程重建后选中集合都还在。
     * `selectedIds` 仍是 List 保序：第一条 = 组锚点（见 [joinItems] 注释）。
     * 没有注入句柄（纯逻辑单测）时退回内存 StateFlow，行为不变。
     */
    private val selectingFallback = MutableStateFlow(false)
    private val selectedIdsFallback = MutableStateFlow<List<String>>(emptyList())

    val selecting: StateFlow<Boolean> =
        savedStateHandle?.getStateFlow(KEY_SELECTING, false) ?: selectingFallback

    val selectedIds: StateFlow<List<String>> =
        savedStateHandle?.getStateFlow(KEY_SELECTED_IDS, emptyList<String>()) ?: selectedIdsFallback

    /**
     * P15：提示条消息独立成一路 StateFlow，**不再塞进 [TimelineUiState]**。
     *
     * 之前 message 是 uiState 的一个字段：Snackbar 一出现/一消费都会让整个
     * TimelineUiState 重新发射 → 整屏重组两次（审计 F4：每次操作掉 1–2 帧）。
     * 现在界面单独 collect 它；uiState 不因消息变化而重发。
     * 消费仍走 [consumeMessage]。
     */
    val message: StateFlow<String?> = _message

    /**
     * P17 · B3：下一只访客的「停栖开始」绝对时刻（DataStore 的 birdNextVisitAt，重启不重置）。
     * null = 还没排到（或没有 PrefsStore 的纯逻辑用例）。
     */
    val birdVisitAt: StateFlow<Long?> =
        (if (prefs == null) flowOf(null) else prefs.flow.map { it.birdNextVisitAt })
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        // P17 · B3：冷启动 / 第一次进来时若还没有排期 → 首屏 20–40s 内保底来一只。
        if (prefs != null) {
            viewModelScope.launch {
                val cur = prefs.flow.first()
                val memory = BirdVisitSchedule.Memory(cur.birdLastVisitAt, cur.birdNextVisitAt)
                val nowMs = now()
                val overdue = memory.nextVisitAt != null &&
                    memory.nextVisitAt + BirdVisit.STAY_MS + BirdVisit.FLIGHT_MS < nowMs
                val next = if (overdue) {
                    // 排期早已过期（比如好几天没开）：别按 90–240s 一格一格追，直接把下一只放到现在。
                    memory.copy(nextVisitAt = nowMs)
                } else {
                    BirdVisitSchedule.afterLaunch(nowMs, memory) { Random.nextDouble() }
                }
                if (next != memory) prefs.setBirdVisit(next.lastVisitAt, next.nextVisitAt)
            }
        }
    }

    /**
     * P17 · B3：一次访客走完（过了 visitAt + STAY + FLIGHT）→ 排下一只（uniform(90,240)s）并落盘。
     */
    fun onBirdVisitFinished(visitAt: Long) {
        val p = prefs ?: return
        viewModelScope.launch {
            val next = BirdVisitSchedule.afterVisit(visitAt) { Random.nextDouble() }
            p.setBirdVisit(next.lastVisitAt, next.nextVisitAt)
        }
    }

    /**
     * 一次数据源切换的结果。
     *
     * 把「当前筛选」「当前搜索词」「条目列表」三样绑在一起往下传，而不是各自一个 Flow：
     * 分开的话，界面会先收到新列表、后收到新搜索词，中间那一帧 `groups` 与 `query`
     * 对不上——搜索框里已经显示了关键词，列表却还是上一次的结果。
     */
    private data class Feed(
        val filter: TimelineFilter,
        val query: String,
        val items: List<Item>,
    )

    /**
     * 筛选或搜索词变化时**切换数据源**，而不是在内存里过滤。
     *
     * 在内存里过滤看起来更省事，但 `observeRecent()` 有 `LIMIT 300`：
     * 用户有 2000 条时，某个盒子里的 30 条很可能压根不在那 300 条里，
     * 于是点进盒子看到空列表——这是最难解释的那类 bug。搜索同理：
     * 在已加载的 300 条里搜，会漏掉第 301 条之后命中关键词的条目。
     */
    private val feed: Flow<Feed> = combine(filter, query) { current, q -> current to q }
        .flatMapLatest { (current, q) ->
            // 搜索**优先于**盒子筛选：用户打了字就是想找那条，此时还把盒子筛选叠上去，
            // 结果是「搜了但搜不到」——而真正的原因是他忘了自己正停在某个盒子里。
            val source: Flow<List<Item>> = if (q.isNotBlank()) {
                items.search(q)
            } else {
                when (current) {
                    TimelineFilter.All -> items.observeRecent()
                    TimelineFilter.Uncategorized -> items.observeByCategory(null)
                    is TimelineFilter.Box -> items.observeByCategory(current.id)
                }
            }
            source.map { list -> Feed(current, q, list) }
        }

    /**
     * 消息 / 计数 / 关联计数 / 组藤蔓 / 缓冲区打包成一路 Flow。
     *
     * 为什么不把七个 Flow 全丢给一个 `combine`：具名重载只到 5 个参数，
     * 多出来要走 `Array<Any?>` 版，每个元素都得强转——漏一次转就要运行期崩。
     * 两层（内 5 + 外 3）每个 lambda 都是强类型，且中间帧总是一起发。
     */
    private data class Aux(
        val counts: ItemCounts,
        val linkCounts: Map<String, Int>,
        val vines: Map<String, GroupVineInfo>,
        val buffer: List<BufferEntry>,
    )

    private val aux: Flow<Aux> = combine(
        items.observeCounts(),
        groups.observeGroupMap(),
        buffer.observePending(),
    ) { counts, vines, pending ->
        // 2.0 · F6：关联角标直接从藤蔓同一份组信息派生（memberCount - 1），
        // 不再单独订阅 groups.observeCounts()，避免两边在软删/恢复时出现不同步。
        val links = vines.mapValues { (_, info) -> info.memberCount - 1 }
        Aux(counts, links, vines, pending)
    }

    /**
     * 界面状态。
     *
     * **没有后台定时判定**：本类没有 `delay` / `while` / 定时器 / 轮询。这里的每一次发射
     * 都来自 Room 的 Flow（条目、计数、组、缓冲区）或用户输入（筛选、搜索、消息），
     * `stateIn` 也不会按时间自己重发；Room 的查询 Flow 由相关表的写入/失效触发重查，
     * 不是定时轮询。
     *
     * 「临近藤蔓」不是后端判定：`connectedToNextIds` 是 core/model 的纯函数，只在界面
     * 数据变化/重组时计算，无后台轮询。跨天标签同理——只在 Flow 发射时用 `now()` 重新
     * 分组，不设午夜定时器（见类注释）。
     */
    val uiState: StateFlow<TimelineUiState> = combine(
        feed,
        categories.observeAll(),
        aux,
    ) { feedValue, cats, extra ->
        TimelineUiState(
            groups = TimeFormat.groupByDay(feedValue.items, now()),
            boxes = cats.map { cat ->
                BoxChipUi(
                    id = cat.id,
                    name = cat.name,
                    colorKey = cat.colorKey,
                    count = extra.counts.byCategory[cat.id] ?: 0,
                )
            },
            filter = feedValue.filter,
            query = feedValue.query,
            total = feedValue.items.size,
            uncategorizedCount = extra.counts.uncategorized,
            trashCount = extra.counts.trash,
            loading = false,
            linkCounts = extra.linkCounts,
            groupVines = extra.vines,
            bufferEntries = extra.buffer,
        )
    }.stateIn(
        scope = viewModelScope,
        // 界面不可见 5 秒后停订阅：切后台时不再持有 Room 的 query 观察者。
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = TimelineUiState(),
    )

    fun selectFilter(next: TimelineFilter) {
        filter.value = next
    }

    /**
     * 搜索框输入。空串等同「不搜索」，回到当前的筛选视图。
     *
     * 不做 debounce：Room 的 `Flow` 本身就是「最后一次查询获胜」，
     * 而 `LIKE '%…%'` 在几千条量级上是一次全表扫描，快得感知不到。
     * 真到了需要 debounce 的量级，该做的是上 FTS（[[D-006]] F9），不是加延时。
     */
    fun setQuery(raw: String) {
        query.value = raw
    }

    // ------------------------------------------------ 2.0 · F3：多选态（SavedStateHandle）

    /**
     * 进入多选：清空上一次的选中集合。
     * 入口有两个：点标题「拾光」二字、主界面内容区右→左滑（见 TimelineScreen）。
     */
    fun enterSelection() {
        writeSelecting(true)
        writeSelectedIds(emptyList())
    }

    /** 退出多选并清空选中集合。 */
    fun exitSelection() {
        writeSelecting(false)
        writeSelectedIds(emptyList())
    }

    /** 点选/取消一条。顺序 = 点选顺序：第一条 = 组锚点（见 [joinItems]）。 */
    fun toggleSelection(id: String) {
        val current = selectedIds.value
        writeSelectedIds(if (id in current) current.filter { it != id } else current + id)
    }

    private fun writeSelecting(value: Boolean) {
        if (savedStateHandle != null) {
            savedStateHandle[KEY_SELECTING] = value
        } else {
            selectingFallback.value = value
        }
    }

    private fun writeSelectedIds(ids: List<String>) {
        if (savedStateHandle != null) {
            savedStateHandle[KEY_SELECTED_IDS] = ids
        } else {
            selectedIdsFallback.value = ids
        }
    }

    /** 把当前选中的条目并成一组，然后退出多选。 */
    fun linkSelected() {
        val ids = selectedIds.value
        exitSelection()
        joinItems(ids)
    }

    /** 快速捕获。所有失败都以 [message] 回到界面，不抛异常。 */
    fun submit(raw: String, sourceApp: String? = null) {
        if (raw.isBlank()) return
        viewModelScope.launch {
            val result = capture.submitText(raw, sourceApp, destination = captureTargetFor(filter.value))
            when (result) {
                is CaptureService.Result.Saved -> _message.value = when {
                    result.feed && result.noteId != null -> "已拆成两条：文字便签 + 订阅信源"
                    result.feed -> "已作为信源收下，去「订阅」看看"
                    result.noteId != null -> "已拆成两条：文字便签 + 链接"
                    else -> "已收进时光流"
                }
                is CaptureService.Result.Duplicate -> _message.value = when {
                    result.feed && result.noteId != null -> "信源已存过，文字已存为便签"
                    result.feed -> "这个信源已经存过了"
                    result.noteId != null -> "链接已存过，文字已存为便签"
                    else -> "这条已经存过了"
                }
                CaptureService.Result.Empty -> Unit
                is CaptureService.Result.Failed -> _message.value = result.reason
            }
        }
    }

    /**
     * P10：手动关联（右向左滑动选一条 → 再点选其余 → 点「关联」）。
     *
     * 语义是**并组**，不是连边：选中的这几条最后同属一个集合，彼此都算关联。
     * 所以这里不需要锚点，也不需要环检测——`itemId` 是成员表主键，
     * 一条最多属于一个组，结构上不可能成环（[[D-006]] K53）。
     *
     * 已经同组的会跳过；跨组的情况由仓库按「人多的那个组为准」合并，
     * 提示里分开报 `added`（新入组）与 `merged`（从别的组并过来）。
     */
    fun joinItems(ids: List<String>) {
        val targets = ids.distinct()
        if (targets.size < 2) return
        viewModelScope.launch {
            val r = groups.join(targets, now())
            _message.value = if (r.isSuccess) {
                val joined = r.getOrThrow()
                when {
                    joined.added == 0 && joined.merged == 0 -> "这些文档已经在同一组里"
                    joined.merged > 0 -> "已归为一组 ${joined.members} 篇（含合并 ${joined.merged} 篇）"
                    else -> "已归为一组 ${joined.members} 篇"
                }
            } else {
                r.exceptionOrNull()?.message ?: "关联失败"
            }
        }
    }

    /** 把一条移出关联组；组里只剩它自己时组自动解散。 */
    fun leaveGroup(itemId: String) {
        viewModelScope.launch {
            val r = groups.leave(itemId)
            _message.value = if (r.isSuccess) "已移出关联组" else (r.exceptionOrNull()?.message ?: "移出失败")
        }
    }

    /**
     * 把条目移入盒子（[categoryId] 为 null 表示移回未分类）。
     *
     * 拖拽与「移入盒子…」列表走的是同一个方法：两条入口如果各写一份，
     * 迟早会出现「拖进去生效、列表里选不生效」这类只在一条路径上的缺陷
     * （[[D-006]] F8 否决纯拖拽的另一个理由）。
     */
    fun moveTo(itemId: String, categoryId: String?, boxName: String?) {
        viewModelScope.launch {
            val result = items.moveToCategory(itemId, categoryId, now())
            _message.value = if (result.isSuccess) {
                if (boxName == null) "已移出盒子" else "已移入「$boxName」"
            } else {
                result.exceptionOrNull()?.message ?: "移入失败"
            }
        }
    }

    /**
     * 12-29：单选 / 多选删除。选中 1 条或多条 → 点「删除」→ 逐条软删进回收站（可找回）→ 退出选择态。
     *
     * 取代了原来「拖出屏幕 = 删除 + 兔子跳树桩动画」：用户 12-29 拍板删掉动画、改成标准的多选删除。
     * 空选（count=0）直接返回；全失败时留在选择态并提示，部分成功也退出选择态。
     */
    fun deleteSelected() {
        val ids = selectedIds.value
        if (ids.isEmpty()) return
        viewModelScope.launch {
            var ok = 0
            var firstError: String? = null
            for (id in ids) {
                val result = items.softDelete(id, now())
                if (result.isSuccess) {
                    ok += 1
                } else if (firstError == null) {
                    firstError = result.exceptionOrNull()?.message
                }
            }
            if (ok > 0) exitSelection()
            _message.value = if (ok == ids.size) {
                "已把 $ok 条移进回收站，可在设置里找回"
            } else {
                "已把 $ok 条移进回收站，${ids.size - ok} 条失败" + (firstError?.let { "：$it" } ?: "")
            }
        }
    }

    // ------------------------------------------------ 1.1.0：剪贴板缓冲区

    /**
     * 把缓冲区里的一条显式存成正式条目（[CaptureCaller.BUFFER]），成功/已存在都标记 PROMOTED。
     * 落点用当前筛选决定，与即时捕获同一个 [captureTargetFor] 口径。
     */
    fun promoteBuffer(id: String) {
        viewModelScope.launch {
            val entry = buffer.find(id) ?: return@launch
            val result = capture.submitText(
                raw = entry.text,
                sourceApp = entry.sourceApp,
                caller = CaptureCaller.BUFFER,
                destination = captureTargetFor(filter.value),
            )
            when (result) {
                is CaptureService.Result.Saved, is CaptureService.Result.Duplicate -> {
                    val marked = buffer.markPromoted(id)
                    _message.value = when {
                        marked.isFailure -> "已存下，但缓冲区状态没更新"
                        result is CaptureService.Result.Duplicate -> "这条已经存过了"
                        else -> "已从缓冲区存下"
                    }
                }
                CaptureService.Result.Empty -> _message.value = "这条内容是空的"
                is CaptureService.Result.Failed -> _message.value = "存下失败：${result.reason}"
            }
        }
    }

    /** 一次把缓冲区当前所有待处理条目逐个存下（串行，避免同时抢库；失败的不丢，留在缓冲区）。 */
    fun promoteAllBuffer() {
        viewModelScope.launch {
            val pending = buffer.observePending().first()
            if (pending.isEmpty()) return@launch
            val destination = captureTargetFor(filter.value)
            var done = 0
            var failed = 0
            var firstError: String? = null
            for (entry in pending) {
                when (
                    val result = capture.submitText(
                        raw = entry.text,
                        sourceApp = entry.sourceApp,
                        caller = CaptureCaller.BUFFER,
                        destination = destination,
                    )
                ) {
                    is CaptureService.Result.Saved, is CaptureService.Result.Duplicate -> {
                        if (buffer.markPromoted(entry.id).isSuccess) {
                            done += 1
                        } else {
                            failed += 1
                            if (firstError == null) firstError = "缓冲区状态没更新"
                        }
                    }
                    CaptureService.Result.Empty -> {
                        failed += 1
                        if (firstError == null) firstError = "内容为空"
                    }
                    is CaptureService.Result.Failed -> {
                        failed += 1
                        if (firstError == null) firstError = result.reason
                    }
                }
            }
            _message.value = if (failed == 0) {
                "缓冲区已存下 $done 条"
            } else {
                "存下 $done 条，$failed 条失败${firstError?.let { "：$it" } ?: ""}"
            }
        }
    }

    fun dismissBuffer(id: String) {
        viewModelScope.launch {
            val result = buffer.dismiss(id)
            _message.value = if (result.isSuccess) "已丢掉这条" else (result.exceptionOrNull()?.message ?: "丢弃失败")
        }
    }

    fun dismissAllBuffer() {
        viewModelScope.launch {
            val result = buffer.dismissAll()
            _message.value = if (result.isSuccess) "缓冲区已清空" else (result.exceptionOrNull()?.message ?: "清空失败")
        }
    }

    fun consumeMessage() {
        _message.value = null
    }

    companion object {
        /** 2.0 · F3：多选态的 SavedStateHandle 键（进程重建后按这两个键恢复）。 */
        private const val KEY_SELECTING = "timeline.selecting"
        private const val KEY_SELECTED_IDS = "timeline.selectedIds"

        /**
         * 手写 DI 的接法（[[D-005]] §2）。
         *
         * 用 `APPLICATION_KEY` 取 Application 再拿容器，而不是把容器塞进静态单例：
         * 静态单例在进程被系统回收后会变成空引用，`Application` 不会。
         */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) as ShiguangApp
                TimelineViewModel(
                    items = app.container.itemRepository,
                    categories = app.container.categoryRepository,
                    capture = app.container.captureService,
                    groups = app.container.itemGroupRepository,
                    buffer = app.container.bufferRepository,
                    savedStateHandle = createSavedStateHandle(),
                    prefs = app.container.prefsStore,
                )
            }
        }
    }
}
