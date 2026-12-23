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
import dev.lumen.note.core.data.ExportService
import dev.lumen.note.core.data.SnapshotStore
import dev.lumen.note.core.data.PrefsStore
import dev.lumen.note.core.data.ThemeMode
import dev.lumen.note.core.model.ItemRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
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
    /** 读最近一次崩溃记录。默认空实现，方便只关心主题/占用的用例不造文件系统。 */
    private val readLatestCrash: () -> String? = { null },
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val message = MutableStateFlow<String?>(null)
    private val usage = MutableStateFlow(UsageSnapshot())
    private val exporting = MutableStateFlow(false)
    private val crash = MutableStateFlow<String?>(null)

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
                        "导出了 ${payload.itemCount} 条（已达上限，超出部分未包含）"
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
                    readLatestCrash = app.container::readLatestCrash,
                )
            }
        }
    }
}
