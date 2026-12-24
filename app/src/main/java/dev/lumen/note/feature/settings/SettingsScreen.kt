package dev.lumen.note.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.lumen.note.ShiguangApp
import dev.lumen.note.core.data.ThemeMode
import dev.lumen.note.core.design.ByteFormat
import dev.lumen.note.core.design.swipeRightTo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 设置（[[D-005]] §8.4 屏幕 6）。
 *
 * 五项按「用户多久会点一次」排序：主题 → 存储 → 导出 → 诊断 → 关于。
 * 这个顺序不是美学选择：日记类应用里主题是最常改的，诊断日志几乎只在出问题时才看，
 * 把它放在最上面会让整页看起来像开发者工具。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenRecycleBin: () -> Unit,
    viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        // 用户点了取消：uri 为 null，什么都不做。不要提示「导出取消」——
        // 他知道自己按了返回，再弹一条只是噪声。
        if (uri != null) viewModel.export(context.contentResolver, uri)
    }

    LaunchedEffect(state.message) {
        val msg = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeMessage()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize().swipeRightTo(onBack),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "设置",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                },
                navigationIcon = {
                    TextButton(onClick = onBack) {
                        Text("返回", style = MaterialTheme.typography.bodyMedium)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SectionCard(title = "主题") {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        TextButton(onClick = { viewModel.setTheme(mode) }) {
                            Text(
                                text = mode.label(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (mode == state.themeMode) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
                Text(
                    text = "颜色是固定的莫兰迪色板，不跟随壁纸取色。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SectionCard(title = "存储") {
                KeyValueRow(
                    label = "快照占用",
                    value = ByteFormat.usage(state.snapshotBytes, state.quotaBytes),
                )
                KeyValueRow(
                    label = "条目",
                    value = "${state.aliveCount} 条 · 回收站 ${state.trashCount} 条",
                )
                Text(
                    text = "快照 ${state.snapshotCount} 个文件。超出配额时按最旧优先清理，数据库里的条目不会丢。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // P7：快照限额设置里可配（用户：200 兆 / 4 兆不是二选一，默认 4m）。
                SnapshotLimitChoices(
                    title = "单快照上限",
                    options = listOf(1L to "1 MB", 2L to "2 MB", 4L to "4 MB"),
                    current = state.snapshotMaxBytes,
                    onPick = viewModel::setSnapshotMaxBytes,
                )
                SnapshotLimitChoices(
                    title = "快照总配额",
                    options = listOf(100L to "100 MB", 200L to "200 MB", 500L to "500 MB"),
                    current = state.quotaBytes,
                    onPick = viewModel::setSnapshotQuotaBytes,
                )
                Text(
                    text = "单快照上限默认 4 MB；总量配额默认 200 MB。抓取时按这两个数判「太大」与「该清谁」。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { viewModel.refreshUsage() }) {
                        Text("重新统计", style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = onOpenRecycleBin) {
                        Text(
                            text = "打开回收站",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            SectionCard(title = "导出") {
                Text(
                    text = "导出一份 JSON（条目、盒子、分类规则）。**不含快照文件**——快照是网页缓存，" +
                        "换个应用也用不上，带上只会让备份变几十兆。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(
                    onClick = { exportLauncher.launch(defaultExportName()) },
                    enabled = !state.exporting,
                ) {
                    Text(
                        text = if (state.exporting) "正在导出…" else "导出到文件…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            SectionCard(title = "诊断") {
                Text(
                    text = "最近一次崩溃如果留下记录，会显示在下面。没有记录说明没崩过。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // 只读状态，不在这里读文件：`File.readText()` 是磁盘 IO，
                // 而这一句在 Compose 的测量阶段执行（[[D-005]] §7.1 禁止主线程 IO）。
                // 读取已挪到 `SettingsViewModel.loadCrashExcerpt` 的 IO 线程里。
                Text(
                    text = state.crashExcerpt?.take(2_000) ?: "（没有崩溃记录）",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SectionCard(title = "关于") {
                KeyValueRow(label = "应用", value = "拾光")
                KeyValueRow(label = "版本", value = ShiguangApp.APP_VERSION)
                KeyValueRow(label = "包名", value = "dev.lumen.note")
                Text(
                    text = "本地优先：没有账号、没有云同步。卸载即清空，导出是你的备份手段。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 建议文件名：`shiguang-20261223-1530.json`。排序友好、不含空格与冒号（部分文件管理器不接受冒号）。 */
private fun defaultExportName(): String {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
    return "shiguang-$stamp.json"
}

private fun ThemeMode.label(): String = when (this) {
    ThemeMode.SYSTEM -> "跟随系统"
    ThemeMode.LIGHT -> "浅色"
    ThemeMode.DARK -> "深色"
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            content()
        }
    }
}

/** P7：一行快照限额选项（1/2/4 MB 或 100/200/500 MB）。当前值高亮。 */
@Composable
private fun SnapshotLimitChoices(
    title: String,
    options: List<Pair<Long, String>>,
    current: Long,
    onPick: (Long) -> Unit,
) {
    Column {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            options.forEach { (bytes, label) ->
                val value = bytes * MB
                TextButton(onClick = { onPick(value) }) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (current == value) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
    }
}

private const val MB = 1024L * 1024L

@Composable
private fun KeyValueRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

