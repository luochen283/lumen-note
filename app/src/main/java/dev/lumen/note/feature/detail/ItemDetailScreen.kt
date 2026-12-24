package dev.lumen.note.feature.detail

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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.lumen.note.core.design.ByteFormat
import dev.lumen.note.core.design.ShiguangMarkdown
import dev.lumen.note.core.design.TimeFormat
import dev.lumen.note.core.design.swipeRightTo
import dev.lumen.note.core.model.CaptureAttempt
import dev.lumen.note.core.model.CaptureState
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemKind

/**
 * 条目详情（[[D-005]] §8.4 屏幕 3）。
 *
 * 便签与网页共用一套骨架：标题 → 元信息 → 正文 → 抓取状态。
 * 分开写两个页面会有 80% 重复，而差别只有「正文来源」与「是否有抓取状态」。
 *
 * 「删除」走软删除（进回收站），不弹二次确认：误删可以恢复，
 * 每删一条都弹窗会让「清理列表」变成一件很烦的事。回收站 UI 在 P5。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemDetailScreen(
    itemId: String,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    /** 打开快照页。只在有快照时由界面调用（[Item.snapshotFile] 非空）。 */
    onOpenSnapshot: () -> Unit = {},
    /** P9：点「关联文档」里的某一篇，跳到它的详情页。 */
    onOpenRelated: (String) -> Unit = {},
    viewModel: ItemDetailViewModel = viewModel(factory = ItemDetailViewModel.factory(itemId)),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        val msg = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeMessage()
    }

    // 条目被删掉（或从没存在过）之后，留在空白页没有意义，直接退回列表。
    LaunchedEffect(state.gone) {
        if (state.gone && !state.loading) onBack()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize().swipeRightTo(onBack),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = when (state.item?.kind) {
                            ItemKind.WEB -> "网页"
                            ItemKind.RSS -> "订阅"
                            else -> "便签"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    TextButton(onClick = onBack) {
                        Text("返回", style = MaterialTheme.typography.bodyMedium)
                    }
                },
                actions = {
                    // 只有便签能改：网页正文是抓回来的，手改会和下次重抓的结果打架。
                    if (state.item?.kind == ItemKind.NOTE) {
                        TextButton(onClick = onEdit) {
                            Text("编辑", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    TextButton(onClick = { viewModel.delete(onDeleted = onBack) }) {
                        Text(
                            text = "删除",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        val item = state.item ?: return@Scaffold
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = item.displayTitle,
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                MetaBlock(item)

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                when {
                    item.kind == ItemKind.NOTE -> ShiguangMarkdown(markdown = item.body)
                    item.captureState == CaptureState.PENDING -> PendingBlock(item)
                    item.captureState == CaptureState.FAILED -> FailedBlock(
                        item = item,
                        onRetry = { viewModel.retry() },
                    )
                    else -> ShiguangMarkdown(markdown = item.body)
                }

                // 快照入口只在真有文件时出现。为什么不在「网页」类型上无条件显示：
                // `snapshotFile` 为空说明这次抓取没产出快照（失败、或配额清理掉了），
                // 点进去只会看到一句「这条还没有快照」，那条路径没有信息量。
                if ((item.kind == ItemKind.WEB || item.kind == ItemKind.RSS) && !item.snapshotFile.isNullOrBlank()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    TextButton(onClick = onOpenSnapshot) {
                        Text(
                            text = "查看快照",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                // P9：关联文档。关系可能是拆分自动建的（AUTO），也可能是滑动多选手动的（MANUAL）。
                if (state.related.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "关联文档",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        state.related.forEach { related ->
                            TextButton(onClick = { onOpenRelated(related.id) }) {
                                Text(
                                    text = related.displayTitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }

                // 抓取记录：用户报「这条没存下来」时，这一页就是现场。
                if (state.attempts.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    CaptureRecordSection(state.attempts)
                }
            }
        }
    }
}

/**
 * 抓取记录（[[D-005]] §8.4 屏幕 3 / §9）。
 *
 * 每行是一个 `capture_attempts` 阶段：`stage · status · 时刻 · 耗时`，下面挂 HTTP 状态、
 * 字节数与 message。**失败、重试、降级写**都在这里看得见，不用连 adb 才知道卡在哪。
 * 列表顺序沿用 DAO 的「新的在前」：排查时先看最后一次。
 */
@Composable
internal fun CaptureRecordSection(attempts: List<CaptureAttempt>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "抓取记录",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        // 追踪 id 直接摆在眼前：无设备时它是「只看这一页就能说清卡在哪」的入口，
        // 不用连 adb 去库里按 id 查。等宽字体便于与 logcat 里的 trace= 对齐。
        attempts.firstOrNull()?.traceId?.takeIf { it.isNotBlank() }?.let { traceId ->
            Text(
                text = "追踪 id：$traceId",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        attempts.forEach { attempt -> AttemptRow(attempt) }
    }
}

@Composable
private fun AttemptRow(attempt: CaptureAttempt) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val timing = buildString {
            append(attempt.stage).append(" · ").append(attempt.status)
            append(" · ").append(TimeFormat.clock(attempt.startedAt))
            if (attempt.durationMs > 0) append(" · ").append(attempt.durationMs).append("ms")
        }
        Text(
            text = timing,
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val extras = buildList {
            attempt.httpStatus?.let { add("HTTP $it") }
            attempt.bytes?.let { add(ByteFormat.human(it)) }
        }
        if (extras.isNotEmpty()) {
            Text(
                text = extras.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        attempt.message?.takeIf { it.isNotBlank() }?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 元信息：站点 / 时间 / 原始链接。缺的显示「—」而不是留空（[[D-005]] §4.4）。 */
@Composable
private fun MetaBlock(item: Item) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (item.kind == ItemKind.WEB || item.kind == ItemKind.RSS) {
            Text(
                text = item.siteName?.takeIf { it.isNotBlank() } ?: "—",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        MetaRow("记录于", TimeFormat.full(item.createdAt))
        if (item.updatedAt != item.createdAt) MetaRow("修改于", TimeFormat.full(item.updatedAt))
        if (item.capturedAt != null) MetaRow("抓取于", TimeFormat.full(item.capturedAt))
        if (item.publishedAt != null) MetaRow("发布于", TimeFormat.full(item.publishedAt))
        if ((item.kind == ItemKind.WEB || item.kind == ItemKind.RSS) && !item.url.isNullOrBlank()) {
            // 链接用等宽字体：长 URL 换行而不是横向滚动，横向滚动在手机上没人会发现。
            Text(
                text = item.url,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MetaRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 待抓取：链接已经进库，抓取任务排在 WorkManager 里，还没轮到或正在跑。
 *
 * P2 时这里的文案是「抓取功能在下一个里程碑接入」，P4 接上之后那句话就成了假话，
 * 所以改成说明**当前状态**：任务已入队，网络通了会自己更新。
 * 详情页订阅的是 `observe(id)`，抓完那一刻界面会自己从这块变成正文，不需要用户重进。
 */
@Composable
private fun PendingBlock(item: Item) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "这条链接还在排队抓取",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = item.excerpt?.takeIf { it.isNotBlank() }
                ?: "有网络时会自动抓取，抓到后这一页会自己变成正文。链接已经存下来了，不会丢。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 抓取失败：只给用户看一句人话，堆栈进诊断日志（[[D-005]] §5.6）。
 *
 * 「重试」按钮无条件给出，不按错误码区分该不该重试：
 * 用户看不到错误码背后的重试策略，让他能再试一次，比让他理解「这一类的失败重试也没用」更合理。
 * 真正的「不值得重试」由 Worker 判定——它只在 `retryable` 为真时才 `Result.retry()`，
 * 人工点的那次是重新排队，不受此限。
 */
@Composable
private fun FailedBlock(item: Item, onRetry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "这条没抓下来",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.error,
        )
        Text(
            text = item.errorMessage?.takeIf { it.isNotBlank() } ?: "未知原因",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val code = item.errorCode
        if (!code.isNullOrBlank()) {
            Text(
                text = "错误码：$code",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
            )
        }
        TextButton(onClick = onRetry) {
            Text(
                text = "重试",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
