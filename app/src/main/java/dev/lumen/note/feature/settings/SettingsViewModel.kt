package dev.lumen.note.feature.settings

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.lumen.note.ShiguangApp
import dev.lumen.note.core.data.BackupImportService
import dev.lumen.note.core.data.ExportService
import dev.lumen.note.core.data.ImportJobEntity
import dev.lumen.note.core.data.ImportPreview
import dev.lumen.note.core.data.LimitInputResult
import dev.lumen.note.core.data.SnapshotStore
import dev.lumen.note.core.data.PrefsStore
import dev.lumen.note.core.data.ThemeMode
import dev.lumen.note.core.data.parseLimitInput
import dev.lumen.note.core.data.readBackupText
import dev.lumen.note.core.data.validateLimits
import dev.lumen.note.core.model.ItemRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 设置页状态（[[D-005]] §8.4 屏幕 6）。
 *
 * [snapshotBytes] 与 [snapshotCount] 是**查一次的快照**，不是 Flow：
 * 快照目录的增删不经过数据库，没有可订阅的事件源。它们由 [SettingsViewModel.refreshUsage] 刷新，
 * 进入页面时与每次导出后各调一次——比轮询目录便宜，也比假装它实时更诚实。
 */
data class SettingsUiState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val snapshotBytes: Long = 0L,
    val snapshotCount: Int = 0,
    /** 单快照上限（P7：设置里可配，默认 4 MiB）。 */
    val snapshotMaxBytes: Long = SnapshotStore.MAX_SNAPSHOT_BYTES,
    val quotaBytes: Long = SnapshotStore.QUOTA_BYTES,
    val aliveCount: Int = 0,
    val trashCount: Int = 0,
    val exporting: Boolean = false,
    /** 最近一次崩溃记录（截断后的前若干字符）。null 表示没有记录，或还没读出来。 */
    val crashExcerpt: String? = null,
    val message: String? = null,
)

/**
 * 2.0 · B1：导入流程的界面状态（独立 StateFlow，不塞进 [SettingsUiState]）。
 *
 * [preview] 非 null = 正在弹「预演结果」对话框；[resumable] 非 null = 上次没导完的作业
 * 还在（启动时查出来），弹「继续导入 / 放弃并清理」。
 */
data class ImportUiState(
    val busy: Boolean = false,
    val preview: ImportPreview? = null,
    val resumable: ImportJobEntity? = null,
)

/**
 * 设置（主题 / 存储用量 / 导出 / 诊断 / 关于）。
 *
 * 诊断日志由 [readLatestCrash] 注入，而不是让 ViewModel 持有 `Context`：
 * 持 Context 的 ViewModel 会跨过配置变更活得比 Activity 长，等于留了一个泄漏口；
 * 而读崩溃日志这件事只需要一个 `() -> String?`，注入之后它在 JVM 单测里也能被替换。
 *
 * 读文件本身仍要放到 IO 线程（[[D-005]] §7.1）：`readText()` 是磁盘 IO，
 * 长日志（上限 256 KB）在低端机上足以卡掉一帧。
 */
class SettingsViewModel(
    private val prefs: PrefsStore,
    private val snapshots: SnapshotStore,
    private val items: ItemRepository,
    private val exporter: ExportService,
    /** 2.0 · B1：备份导入引擎。 */
    private val importer: BackupImportService,
    /** 读最近一次崩溃记录。默认空实现，方便只关心主题/占用的用例不造文件系统。 */
    private val readLatestCrash: () -> String? = { null },
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val message = MutableStateFlow<String?>(null)
    private val usage = MutableStateFlow(UsageSnapshot())
    private val exporting = MutableStateFlow(false)
    private val crash = MutableStateFlow<String?>(null)

    private val _import = MutableStateFlow(ImportUiState())

    /** 2.0 · B1：导入对话框状态（与 [uiState] 分开：预览只在需要时变化，不该让整页重发）。 */
    val importState: StateFlow<ImportUiState> = _import

    /** 预演之后到确认之前，暂存读到的原文（确认时不再重新读文件）。 */
    private var pendingImportText: String? = null
    private var pendingImportUri: String? = null

    private data class UsageSnapshot(val bytes: Long = 0L, val files: Int = 0)

    val uiState: StateFlow<SettingsUiState> = combine(
        prefs.flow,
        items.observeCounts(),
        usage,
        combine(message, exporting) { m, e -> m to e },
        crash,
    ) { prefsValue, counts, usageSnapshot, (msg, busy), crashText ->
        SettingsUiState(
            themeMode = prefsValue.themeMode,
            snapshotBytes = usageSnapshot.bytes,
            snapshotCount = usageSnapshot.files,
            snapshotMaxBytes = prefsValue.snapshotMaxBytes,
            quotaBytes = prefsValue.snapshotQuotaBytes,
            aliveCount = counts.aliveTotal,
            trashCount = counts.trash,
            exporting = busy,
            crashExcerpt = crashText,
            message = msg,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState(),
    )

    init {
        refreshUsage()
        loadCrashExcerpt()
        refreshResumable()
    }

    /** 重算快照占用。目录 IO，必须在 IO 线程。 */
    fun refreshUsage() {
        viewModelScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                UsageSnapshot(bytes = snapshots.usageBytes(), files = snapshots.count())
            }
            usage.value = snapshot
        }
    }

    /**
     * 读最近一次崩溃记录。
     *
     * 读的是磁盘文件（上限 256 KB），必须在 IO 线程：`readText()` 在低端机上
     * 足以卡掉一帧，而设置页正是用户觉得「卡」时第一个会来的地方（[[D-005]] §7.1）。
     *
     * 读取失败吞掉不给提示：`readLatestCrash` 本身就返回 null 表示「没有记录」，
     * 再区分「没崩过」与「读不出来」对用户没有意义——两种情况下他都没有可做的事。
     */
    private fun loadCrashExcerpt() {
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) { readLatestCrash() }
            crash.value = text
        }
    }

    fun setTheme(mode: ThemeMode) {
        viewModelScope.launch {
            prefs.setThemeMode(mode)
            message.value = "主题已切换"
        }
    }

    /** P7：设置里的「单快照上限」——单位字节，默认 4 MiB。 */
    fun setSnapshotMaxBytes(bytes: Long) {
        viewModelScope.launch {
            prefs.setSnapshotMaxBytes(bytes)
            message.value = "单快照上限已更新"
        }
    }

    /** P7：设置里的「快照总配额」——单位字节，默认 200 MiB。 */
    fun setSnapshotQuotaBytes(bytes: Long) {
        viewModelScope.launch {
            prefs.setSnapshotQuotaBytes(bytes)
            message.value = "快照配额已更新"
        }
    }

    /** 2.0 · B2：设置页的数字输入框（MB 文本）。只在失焦 / IME 完成时调用，不在输入过程中写 prefs。 */
    fun applySnapshotMaxBytesText(raw: String) {
        when (val parsed = parseLimitInput(raw)) {
            is LimitInputResult.Invalid -> message.value = parsed.reason
            is LimitInputResult.Valid -> {
                val err = validateLimits(parsed.bytes, uiState.value.quotaBytes)
                if (err != null) {
                    message.value = err
                } else {
                    viewModelScope.launch {
                        prefs.setSnapshotMaxBytes(parsed.bytes)
                        message.value = "单快照上限已更新"
                    }
                }
            }
        }
    }

    /** 2.0 · B2：快照总配额的数字输入框（MB 文本）。 */
    fun applySnapshotQuotaText(raw: String) {
        when (val parsed = parseLimitInput(raw)) {
            is LimitInputResult.Invalid -> message.value = parsed.reason
            is LimitInputResult.Valid -> {
                val err = validateLimits(uiState.value.snapshotMaxBytes, parsed.bytes)
                if (err != null) {
                    message.value = err
                } else {
                    viewModelScope.launch {
                        prefs.setSnapshotQuotaBytes(parsed.bytes)
                        message.value = "快照配额已更新"
                    }
                }
            }
        }
    }

    /**
     * 导出到 SAF 给出的 Uri。
     *
     * 为什么 ViewModel 直接收 [ContentResolver] 而不收 `Context`：一对 `(resolver, uri)`
     * 就是写这个文件所需的全部，而 `Context` 会顺手把「还能干别的」的口子留着。
     * 调用方（Composable）从 `LocalContext` 取，用完即弃。
     *
     * 失败一律变成一句提示：SAF 的 Uri 可能已被撤销（用户把那个目录删了），
     * 抛出去会变成崩溃，而这不是程序缺陷。
     */
    fun export(resolver: ContentResolver, uri: Uri) {
        if (exporting.value) return
        exporting.value = true
        viewModelScope.launch {
            val result = runCatching {
                val payload = withContext(Dispatchers.IO) { exporter.exportJson(now()) }
                withContext(Dispatchers.IO) {
                    // "wt" 截断写入：不加它，覆盖一个更长的旧文件会留下尾部残渣，
                    // 那份 JSON 就再也解析不了了。
                    resolver.openOutputStream(uri, "wt")?.use { out ->
                        out.write(payload.json.toByteArray(Charsets.UTF_8))
                        out.flush()
                    } ?: error("这个位置写不进去")
                }
                payload
            }
            exporting.value = false
            result.fold(
                onSuccess = { payload ->
                    message.value = if (payload.truncated) {
                        "已导出 ${payload.itemCount} 条（${payload.truncationNote}）"
                    } else {
                        "已导出 ${payload.itemCount} 条、${payload.categoryCount} 个盒子"
                    }
                    // 导出后重新算一次：导出的不是快照文件，占用不会变，
                    // 但把「刚做过一次重活」之后的状态刷新一遍没有坏处，也不会误导。
                    refreshUsage()
                },
                onFailure = { message.value = it.message ?: "导出失败" },
            )
        }
    }

    // ------------------------------------------------ 2.0 · B1：备份导入

    /** 用户选好文件之后：读文本（IO）→ 预演（只读，不写库）→ 弹预演对话框。 */
    fun importFrom(uri: Uri, resolver: ContentResolver) {
        if (_import.value.busy) return
        _import.update { it.copy(busy = true) }
        viewModelScope.launch {
            val result = runCatching {
                val text = withContext(Dispatchers.IO) { readBackupText(resolver, uri) }
                text to withContext(Dispatchers.IO) { importer.preview(text) }
            }
            result.fold(
                onSuccess = { (text, preview) ->
                    pendingImportText = text
                    pendingImportUri = uri.toString()
                    _import.update { it.copy(busy = false, preview = preview) }
                },
                onFailure = { t ->
                    _import.update { it.copy(busy = false) }
                    message.value = t.message ?: "读不到这个文件"
                },
            )
        }
    }

    /** 用户在预演对话框点了「开始导入」：分批写（200 条/事务）→ 收尾。 */
    fun confirmImport() {
        val preview = _import.value.preview ?: return
        val text = pendingImportText
        if (!preview.canImport || text == null) {
            message.value = preview.fatal ?: "预演未通过：有 ${preview.rejected} 条被拒绝"
            return
        }
        _import.update { it.copy(busy = true) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                importer.confirm(preview, pendingImportUri ?: "", now())
            }
            _import.update { it.copy(busy = false, preview = null) }
            pendingImportText = null
            pendingImportUri = null
            message.value = importSummary(outcome.ok, outcome.inserted, outcome.skipped, outcome.message)
            refreshResumable()
        }
    }

    /** 预演对话框点「取消」：什么都没写，清掉预览即可。 */
    fun cancelImportPreview() {
        _import.update { it.copy(preview = null) }
        pendingImportText = null
        pendingImportUri = null
    }

    /** 启动 / 回到设置页时查：有没有还挂着的 RUNNING 导入作业。 */
    fun refreshResumable() {
        viewModelScope.launch {
            val job = withContext(Dispatchers.IO) { importer.findResumable() }
            _import.update { it.copy(resumable = job) }
        }
    }

    /** 「继续导入」：重新读同一个 SAF uri 的文本，从 import_jobs.done 续写。 */
    fun resumeImport(resolver: ContentResolver) {
        val job = _import.value.resumable ?: return
        if (_import.value.busy) return
        _import.update { it.copy(busy = true) }
        viewModelScope.launch {
            val result = runCatching {
                val text = withContext(Dispatchers.IO) { readBackupText(resolver, Uri.parse(job.uri)) }
                withContext(Dispatchers.IO) { importer.resume(job.id, text, now()) }
            }
            _import.update { it.copy(busy = false, resumable = null) }
            result.fold(
                onSuccess = { outcome ->
                    message.value = importSummary(outcome.ok, outcome.inserted, outcome.skipped, outcome.message)
                },
                onFailure = { message.value = it.message ?: "续作失败" },
            )
            refreshResumable()
        }
    }

    /** 「放弃并清理」：删 import_jobs 行。 */
    fun abandonResumable() {
        val job = _import.value.resumable ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { importer.abandon(job.id) }
            _import.update { it.copy(resumable = null) }
            message.value = "已放弃上次的导入"
        }
    }

    private fun importSummary(ok: Boolean, inserted: Int, skipped: Int, message: String?): String =
        if (ok) "已导入：新增 $inserted 条，跳过 $skipped 条" else message ?: "导入失败"

    fun consumeMessage() {
        message.value = null
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) as ShiguangApp
                SettingsViewModel(
                    prefs = app.container.prefsStore,
                    snapshots = app.container.snapshotStore,
                    items = app.container.itemRepository,
                    exporter = app.container.exportService,
                    importer = app.container.backupImportService,
                    readLatestCrash = app.container::readLatestCrash,
                )
            }
        }
    }
}
