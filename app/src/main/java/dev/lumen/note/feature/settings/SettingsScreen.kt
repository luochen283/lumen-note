package dev.lumen.note.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.lumen.note.ShiguangApp
import dev.lumen.note.core.data.ImportJobEntity
import dev.lumen.note.core.data.ImportPreview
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
    val importState by viewModel.importState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    var showQuotaDialog by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        // 用户点了取消：uri 为 null，什么都不做。不要提示「导出取消」——
        // 他知道自己按了返回，再弹一条只是噪声。
        if (uri != null) viewModel.export(context.contentResolver, uri)
    }

    // 2.0 · B1：导入只有一个入口——同一个「备份」盒子里的「从文件导入…」。
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.importFrom(uri, context.contentResolver)
    }

    LaunchedEffect(state.message, showQuotaDialog) {
        val msg = state.message ?: return@LaunchedEffect
        // 配额对话框打开时，校验提示写在对话框里，不塞到被遮住的 Snackbar。
        if (showQuotaDialog) return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeMessage()
    }

    if (showQuotaDialog) {
        QuotaSettingDialog(
            maxBytes = state.snapshotMaxBytes,
            quotaBytes = state.quotaBytes,
            hint = state.message,
            onCommitMax = viewModel::applySnapshotMaxBytesText,
            onCommitQuota = viewModel::applySnapshotQuotaText,
            onDismiss = {
                showQuotaDialog = false
                viewModel.consumeMessage()
            },
        )
    }

    // 2.0 · B1：预演确认框（B 阶段）/ 未完成作业的「继续导入」框。
    importState.preview?.let { preview ->
        ImportPreviewDialog(
            preview = preview,
            busy = importState.busy,
            onConfirm = viewModel::confirmImport,
            onDismiss = viewModel::cancelImportPreview,
        )
    }
    importState.resumable?.let { job ->
        ResumeImportDialog(
            job = job,
            busy = importState.busy,
            onResume = { viewModel.resumeImport(context.contentResolver) },
            onAbandon = viewModel::abandonResumable,
        )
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
                // 2.0 · B2：存储卡片只显示当前配额摘要；点一下才打开配额设置对话框，
                // 不再把两个输入框直接铺在设置页上。
                KeyValueRow(
                    label = "快照限额",
                    value = "单张 ${state.snapshotMaxBytes / MB} MB · 总配额 ${state.quotaBytes / MB} MB",
                    modifier = Modifier.clickable { showQuotaDialog = true },
                )
                TextButton(onClick = { showQuotaDialog = true }) {
                    Text(
                        text = "设置配额",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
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

            // 2.0 · B1：导出与导入合成一个「备份」盒子（不拆两页、不进侧栏）。
            SectionCard(title = "备份") {
                Text(
                    text = "一个 JSON 文件（schema 2）：条目、盒子、分类规则。**不含快照文件**——快照是网页缓存，" +
                        "换个应用也用不上，带上只会让备份变几十兆。导入先预演，确认后才分批写，可断点续作。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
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
                    TextButton(
                        onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) },
                        enabled = !importState.busy,
                    ) {
                        Text(
                            text = if (importState.busy) "正在读取…" else "从文件导入…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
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

/**
 * 2.0 · B2：快照限额的数字输入框（固定单位 MB）。
 *
 * 只在失焦或 IME 完成时 `onCommit`，输入过程中不写 prefs；`remember(currentBytes)` 让
 * 外部改动（比如校验失败后的回滚）能把显示值拉回真值。
 */
@Composable
private fun SnapshotLimitField(
    title: String,
    currentBytes: Long,
    onCommit: (String) -> Unit,
) {
    var text by remember(currentBytes) { mutableStateOf((currentBytes / MB).toString()) }
    var hadFocus by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            textStyle = MaterialTheme.typography.labelSmall,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onCommit(text) }),
            modifier = Modifier
                .width(132.dp)
                .onFocusChanged { state ->
                    if (state.isFocused) {
                        hadFocus = true
                    } else if (hadFocus) {
                        hadFocus = false
                        onCommit(text)
                    }
                },
        )
    }
}

/**
 * 2.0 · B2：快照限额设置对话框。
 *
 * 设置页的存储卡片只展示当前配额（「单张 x MB · 总配额 y MB」），点一下才打开这个对话框。
 * 两个数字输入框仍走 [SnapshotLimitField]：失焦 / IME 完成才提交，校验失败时提示写在
 * 对话框底部（[hint]），不写到被对话框盖住的 Snackbar 里。
 */
@Composable
private fun QuotaSettingDialog(
    maxBytes: Long,
    quotaBytes: Long,
    hint: String?,
    onCommitMax: (String) -> Unit,
    onCommitQuota: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("配额设置") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SnapshotLimitField(
                    title = "单快照上限（MB）",
                    currentBytes = maxBytes,
                    onCommit = onCommitMax,
                )
                SnapshotLimitField(
                    title = "快照总配额（MB）",
                    currentBytes = quotaBytes,
                    onCommit = onCommitQuota,
                )
                Text(
                    text = "单张 1–64 MB，总配额 16–4096 MB，且总配额至少是单张的 4 倍。只收整数 MB。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (hint != null) {
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )
}

/** 2.0 · B1：导入预演（B 阶段）的确认框。 */
@Composable
private fun ImportPreviewDialog(
    preview: ImportPreview,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val detail = buildString {
        if (preview.fatal != null) {
            append("文件不合法：")
            append(preview.fatal)
        } else {
            append(
                "共 ${preview.total} 条：新增 ${preview.added} / 覆盖 ${preview.overwritten} / " +
                    "跳过 ${preview.skipped} / 拒绝 ${preview.rejected}"
            )
            if (preview.trashIncoming > 0) {
                append("\n")
                append("文件含 ${preview.trashIncoming} 条回收站条目：导入后仍留在回收站，不进时光流")
            }
            if (preview.trashConflicts > 0) {
                append("\n")
                append("其中 ${preview.trashConflicts} 条与当前回收站 id 冲突，已跳过")
            }
            if (preview.reasons.isNotEmpty()) {
                append("\n")
                append(preview.reasons.take(5).joinToString("\n"))
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("导入预演") },
        text = { Text(detail, style = MaterialTheme.typography.labelSmall) },
        confirmButton = {
            if (preview.canImport) {
                TextButton(onClick = onConfirm, enabled = !busy) { Text("开始导入") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") }
        },
    )
}

/** 2.0 · B1：上次导入没做完（import_jobs.status=RUNNING）的「继续 / 放弃」框。 */
@Composable
private fun ResumeImportDialog(
    job: ImportJobEntity,
    busy: Boolean,
    onResume: () -> Unit,
    onAbandon: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text("上次导入没做完") },
        text = {
            Text(
                "已完成 ${job.done} / ${job.total}。可以继续导入，或放弃并清理。",
                style = MaterialTheme.typography.labelSmall,
            )
        },
        confirmButton = { TextButton(onClick = onResume, enabled = !busy) { Text("继续导入") } },
        dismissButton = { TextButton(onClick = onAbandon, enabled = !busy) { Text("放弃并清理") } },
    )
}

private const val MB = 1024L * 1024L

@Composable
private fun KeyValueRow(label: String, value: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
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

