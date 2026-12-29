package dev.lumen.note

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import dev.lumen.note.core.capture.AndroidClipboardReader
import dev.lumen.note.core.capture.CaptureService
import dev.lumen.note.core.capture.ClipboardGrate
import dev.lumen.note.core.capture.NoteModule
import dev.lumen.note.core.capture.RssModule
import dev.lumen.note.core.capture.TextBufferKind
import dev.lumen.note.core.capture.WebBufferKind
import dev.lumen.note.core.capture.WebModule
import dev.lumen.note.core.data.BufferRepositoryImpl
import dev.lumen.note.core.data.BackupImportService
import dev.lumen.note.core.data.CaptureLogRepositoryImpl
import dev.lumen.note.core.data.CategoryRepositoryImpl
import dev.lumen.note.core.data.DraftRepositoryImpl
import dev.lumen.note.core.data.ExportService
import dev.lumen.note.core.data.FeedRepositoryImpl
import dev.lumen.note.core.data.ItemGroupRepositoryImpl
import dev.lumen.note.core.data.ItemRepositoryImpl
import dev.lumen.note.core.data.PrefsStore
import dev.lumen.note.core.data.ShiguangDatabase
import dev.lumen.note.core.data.SnapshotLimits
import dev.lumen.note.core.data.SnapshotStore
import dev.lumen.note.core.model.BufferKindHandler
import dev.lumen.note.core.model.BufferRepository
import dev.lumen.note.core.model.CaptureLogRepository
import dev.lumen.note.core.model.CategoryRepository
import dev.lumen.note.core.model.ContentModule
import dev.lumen.note.core.model.DraftRepository
import dev.lumen.note.core.model.FeedRepository
import dev.lumen.note.core.model.ItemGroupRepository
import dev.lumen.note.core.model.ItemRepository
import dev.lumen.note.core.model.ModuleHost
import dev.lumen.note.core.model.ModuleRegistry
import dev.lumen.note.core.rss.FeedRefreshPipeline
import dev.lumen.note.core.schedule.CaptureStatistics
import dev.lumen.note.core.task.ContentRouter
import dev.lumen.note.core.task.IngestionRouter
import dev.lumen.note.core.task.TaskDispatch
import dev.lumen.note.core.task.TaskQueue
import dev.lumen.note.core.task.WorkManagerTaskDispatch
import dev.lumen.note.core.task.defaultTaskRouter
import dev.lumen.note.core.web.FetchPipeline
import dev.lumen.note.core.web.JinaFetcher
import dev.lumen.note.core.web.PageFetcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import java.io.File

/**
 * 手写 DI 容器（[[D-005]] §2）。
 *
 * **为什么不用 Hilt / Koin**：应用只有几种依赖、十来个组件，Hilt 会引入一整个注解处理器、
 * 拖慢编译、且报错经常指向生成代码而不是源头；Koin 是运行期查表，缺绑定要到运行时才发现。
 * 手写容器的所有装配都在这一屏里，缺东西编译期就报错。
 *
 * 三条约束：
 *
 * 1. **只持 `applicationContext`**。持有 Activity 会泄漏整个视图树（[[D-005]] §7.1）。
 * 2. **懒加载 + 单例**。数据库在第一次真正用到时才打开，冷启动不必等磁盘。
 * 3. **不在这里做业务判断**。容器只负责「谁依赖谁」，判断在仓库与模块里。
 */
class AppContainer(context: Context) {

    /** 只取 applicationContext，且不再向外暴露 Context。 */
    private val appContext: Context = context.applicationContext

    /** 容器的长生命周期作用域。只在 Application 级别使用，不用于 UI 计时任务。 */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: ShiguangDatabase by lazy { ShiguangDatabase.open(appContext) }

    /**
     * 快照目录固定为 `filesDir/snapshots`（[[D-005]] §3.7）。
     *
     * 不放 `cacheDir`：系统可在任意时刻清空 cacheDir，而快照是「离线也要能读」的资产，
     * 它的清理只能由我们的配额 LRU 决定。
     */
    val snapshotStore: SnapshotStore by lazy {
        SnapshotStore(File(appContext.filesDir, "snapshots"))
    }

    val itemRepository: ItemRepository by lazy {
        ItemRepositoryImpl(database, snapshotStore)
    }

    val categoryRepository: CategoryRepository by lazy {
        CategoryRepositoryImpl(database)
    }

    /** P9：订阅信源 / 条目仓库。 */
    val feedRepository: FeedRepository by lazy { FeedRepositoryImpl(database) }

    /**
     * 关联文档仓库（P10：组，不是边）。
     *
     * P9 存的是两两成对的边（`item_relations`），用户指出 `a-b`→`b-c`→`c-a` 必然成环；
     * P9.1 用「星形 + 并查集挡环」只是不打环，b 与 c 仍不互认。现在改成扁平组：
     * 一条文档最多属于一个组 → 结构上不可能有环（[[D-006]] K53）。
     */
    val itemGroupRepository: ItemGroupRepository by lazy { ItemGroupRepositoryImpl(database) }

    val captureLogRepository: CaptureLogRepository by lazy {
        CaptureLogRepositoryImpl(database)
    }

    /** 1.1.0：剪切板缓冲区仓库（缓冲区永不进资料库/导出/LLM，用户点「存下」才进）。 */
    val bufferRepository: BufferRepository by lazy { BufferRepositoryImpl(database) }

    /** 1.1.0：便签草稿仓库（没写完就退出/被杀/掉电，下次回来接上）。 */
    val draftRepository: DraftRepository by lazy { DraftRepositoryImpl(database) }

    /**
     * 1.1.0：缓冲区类型注册表。
     * 新增一种可进缓冲区的类型 = 新写一个 [BufferKindHandler] + 这里加一行（与 [captureModules] 同一套口径）。
     */
    val bufferKinds: ModuleRegistry<BufferKindHandler> by lazy {
        ModuleRegistry(listOf(WebBufferKind(), TextBufferKind()))
    }

    /** 缓冲区闸门：剪贴板 → 敏感拦截 → 注册表判类型 → 落缓冲区。 */
    val clipboardGrate: ClipboardGrate by lazy {
        ClipboardGrate(bufferRepository, bufferKinds, AndroidClipboardReader(appContext))
    }

    /** 1.1.0：Jina Reader 客户端（网页抓取默认路径，失败回落 [pageFetcher]）。 */
    val jinaFetcher: JinaFetcher by lazy {
        // P17 · B2：单张上限读设置里的 snapshotMaxBytes（不再写死 4 MiB）。
        JinaFetcher(limits = { limitsFromPrefs() })
    }

    /**
     * 抓取管线（[[D-005]] §5）。
     *
     * [PageFetcher] 全应用一份：它内部持有 OkHttpClient，而每个 client 各有一套连接池与
     * 线程池。低内存设备上同时存在两份是实打实的浪费，且两套连接池会让「共用一个域名的
     * 多次抓取」本该复用的连接全部重建。
     */
    val pageFetcher: PageFetcher by lazy {
        // P17 · B2：单张上限读设置里的 snapshotMaxBytes（不再写死 4 MiB）。
        PageFetcher(limits = { limitsFromPrefs() })
    }


    val fetchPipeline: FetchPipeline by lazy {
        FetchPipeline(
            fetcher = pageFetcher,
            items = itemRepository,
            snapshots = snapshotStore,
            logs = captureLogRepository,
            // P7：每次抓取现读设置里的快照限额（默认 4 MiB 单文件 / 200 MiB 总量）。
            limits = {
                val p = prefsStore.flow.first()
                SnapshotLimits(maxBytes = p.snapshotMaxBytes, quotaBytes = p.snapshotQuotaBytes)
            },
            // 1.1.0：先 Jina，失败回落本地 PageFetcher（见 FetchPipeline 的取页回退链）。
            jina = jinaFetcher,
        )
    }

    /** P9：订阅刷新管线（抓 feed → 条目 → 最新一条快照）。 */
    val feedRefreshPipeline: FeedRefreshPipeline by lazy {
        FeedRefreshPipeline(
            fetcher = pageFetcher,
            feeds = feedRepository,
            snapshots = snapshotStore,
            limits = {
                val p = prefsStore.flow.first()
                SnapshotLimits(maxBytes = p.snapshotMaxBytes, quotaBytes = p.snapshotQuotaBytes)
            },
        )
    }

    private val preferences: DataStore<Preferences> by lazy {
        val file = File(appContext.filesDir, "datastore/prefs.preferences_pb")
        file.parentFile?.mkdirs()
        PreferenceDataStoreFactory.create(
            // 文件损坏时退回空偏好，而不是让应用在启动路径上抛 CorruptionException。
            // 偏好里只有主题和开关，丢了可以重建；业务数据在 Room，不在这里。
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = appScope,
            produceFile = { file },
        )
    }

    val prefsStore: PrefsStore by lazy { PrefsStore(preferences) }

    /**
     * 导出装配（[[D-005]] §7.2）。
     *
     * 单独一份而不是挂在仓库上：它要跨三张表读，而仓库的职责是「按业务语义访问 items」。
     * 塞进 `ItemRepository` 会让那个接口继续变胖，且测试里的假实现又得多写一个空方法（K16）。
     */
    val exportService: ExportService by lazy { ExportService(database) }

    /** 2.0 · B1：备份导入引擎（导出仍是 [exportService]）。 */
    val backupImportService: BackupImportService by lazy { BackupImportService(database) }

    /**
     * 2.0 · B4：`tasks` outbox 的入队口与内容路由。
     *
     * 第②③步：网页抓取 + RSS 刷新都已经包成 `Processor` 挂到 [taskRouter]，
     * 旧的 `FetchQueue` / `FeedRefreshQueue` 直连已删——所有后台活只走 [ingestionRouter]。
     */
    val taskQueue: TaskQueue by lazy { TaskQueue(database.taskDao()) }

    val taskRouter: ContentRouter by lazy { defaultTaskRouter(fetchPipeline, feedRefreshPipeline) }

    /** 2.0 · B4：队列 → WorkManager 的唤醒口（唯一名按 kind 分）。 */
    val taskDispatch: TaskDispatch by lazy { WorkManagerTaskDispatch(appContext) }

    /** 2.0 · B4（第③步）：摄取路由 —— 捕获 / 重试 / 启动补排都只走这里。 */
    val ingestionRouter: IngestionRouter by lazy {
        IngestionRouter(
            queue = taskQueue,
            dispatch = taskDispatch,
            logs = captureLogRepository,
        )
    }

    /** P17 · B2：从 DataStore 现读一份快照限额（PageFetcher / JinaFetcher 共用）。 */
    private suspend fun limitsFromPrefs(): SnapshotLimits {
        val p = prefsStore.flow.first()
        return SnapshotLimits(maxBytes = p.snapshotMaxBytes, quotaBytes = p.snapshotQuotaBytes)
    }

    /**
     * 注册表（[[D-005]] §6）。**新增内容类型 = 新建一个模块类 + 这一行**。
     *
     * 排的是各模块自己声明的 `priority`，不靠这里的书写顺序。
     */
    val captureModules: ModuleRegistry<ContentModule> by lazy {
        ModuleRegistry(
            listOf(
                NoteModule(itemRepository),
                RssModule(feedRepository),
                WebModule(itemRepository),
            )
        )
    }

    /**
     * 模块生命周期（P7）：注册后 startAll() 才可分派。
     * `CaptureService.isModuleActive` 读它——停掉某个模块，它就再也接不到内容。
     */
    val moduleHost: ModuleHost by lazy { ModuleHost(captureModules).also { it.startAll() } }

    /** 统计面（P7）：捕获结果计数，只在内存里。 */
    val captureStatistics: CaptureStatistics by lazy { CaptureStatistics() }

    /**
     * 读最近一次崩溃记录，供设置页「诊断」展示（不是实时诊断日志：没有 ShiguangLog 门面，
     * 见 docs/DEBUGGING.md §1 的口径修正）。
     *
     * 放在容器上而不是让 ViewModel 持 `Context`：容器本来就持着 `applicationContext`，
     * 而 ViewModel 跨配置变更活得更久，多一份 Context 就多一个泄漏口。
     * 调用方负责放到 IO 线程（`readText()` 是磁盘 IO，见 [[D-005]] §7.1）。
     */
    fun readLatestCrash(): String? = CrashLog.latest(appContext)

    /**
     * 首启初始化（[[D-005]] §3.2／[[D-006]] Q2 定为「要 3 个种子盒子」）。
     *
     * 只是转调 [bootstrapCategories]。判断逻辑抽成顶层函数是为了**能测**：
     * 在测试里再造一个 `AppContainer` 会撞上「同一个 DataStore 文件不允许两个实例」，
     * 那样验的就不是我们的逻辑，而是框架的限制。抽出去之后，测试可以用
     * 「临时 DataStore + 内存库」直接调它。
     */
    suspend fun bootstrap(now: () -> Long = System::currentTimeMillis) {
        bootstrapCategories(prefsStore, categoryRepository, now)
    }

    /**
     * 唯一写入口（[[D-005]] §4.1）。
     *
     * 默认盒子每次提交时现读 DataStore，而不是缓存一份：用户刚在设置里改了默认盒子，
     * 下一条就该落到新盒子里，缓存会让这个改动「延迟生效」到下次冷启动。
     */
    val captureService: CaptureService by lazy {
        CaptureService(
            modules = captureModules,
            items = itemRepository,
            defaultCategoryId = { prefsStore.flow.first().defaultCategoryId },
            // P7：调度面从构造函数回调提成 CaptureScheduler（数据面 / 调度面分离）。
            // 2.0 · B4（第③步）：调度面换成 ingestionRouter —— 网页 / RSS 都落一行 `tasks`，
            // 再由 TaskWorker 经 ContentRouter 选 Processor；旧的 FetchQueue / FeedRefreshQueue 已删。
            scheduler = ingestionRouter,
            statistics = captureStatistics,
            isModuleActive = { id -> moduleHost.isActive(id) },
            feeds = feedRepository,
            groups = itemGroupRepository,
        )
    }
}
