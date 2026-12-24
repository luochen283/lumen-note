package dev.lumen.note.feature.feeds

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.lumen.note.core.design.TimeFormat
import dev.lumen.note.core.design.swipeRightTo
import dev.lumen.note.core.model.FeedEntry
import dev.lumen.note.core.model.FeedState

/** 订阅页里一个信源盒子的 testTag。 */
fun feedSourceTag(id: String): String = "feed-source-$id"

/** 订阅页里一条条目的 testTag。 */
fun feedEntryTag(id: String): String = "feed-entry-$id"

/**
 * 订阅页（P9，二级菜单「订阅」入口）。
 *
 * 用户原话：*「首先是把 rss 显示拆开，在二级菜单中单独列出部分，收到 rss 连接即默认作为信源录入，
 * 防止变成这种情况，并且推送最新，往期内容进行收折，以盒子形式推送快照」*。
 *
 * 现状：一个信源一个「盒子」（Surface 卡片）——盒子里**只展开最新一条**（position 0），
 * 往期 N 条默认折起来，点「往期 N 条」才展开；
 * 最新一条若有快照，就给「查看快照」入口（快照是 [FeedRefreshPipeline] 抓的卡片快照）。
 * **不再是** P7 那种把整张条目列表当正文塞进时光流的一条订阅条目。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubscriptionsScreen(
    onBack: () -> Unit,
    onOpenSnapshot: (String) -> Unit = {},
    viewModel: SubscriptionsViewModel = viewModel(factory = SubscriptionsViewModel.Factory),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var expanded by rememberSaveable { mutableStateOf(emptySet<String>()) }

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
                        text = "订阅",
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
        SubscriptionsBody(
            state = state,
            expanded = expanded,
            onToggleExpanded = { id ->
                expanded = if (id in expanded) expanded - id else expanded + id
            },
            onRefresh = viewModel::refresh,
            onOpenSnapshot = onOpenSnapshot,
            modifier = Modifier.padding(padding),
        )
    }
}

/** 可单测的主体：不依赖 ViewModel / Room。 */
@Composable
internal fun SubscriptionsBody(
    state: SubscriptionsUiState,
    expanded: Set<String>,
    onToggleExpanded: (String) -> Unit,
    onRefresh: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenSnapshot: (String) -> Unit = {},
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "summary") {
            Text(
                text = "信源 ${state.sources.size} 个。收到 RSS 链接会作为信源收在这里，不再进时光流。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!state.loading && state.sources.isEmpty()) {
            item(key = "empty") {
                Text(
                    text = "还没有订阅源。把 RSS 链接丢进时光流（或快速捕获），就会作为信源收在这里。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }
        }
        items(state.sources, key = { it.source.id }) { ui ->
            FeedSourceBox(
                ui = ui,
                expanded = ui.source.id in expanded,
                refreshing = ui.source.id in state.refreshing,
                onToggleExpanded = { onToggleExpanded(ui.source.id) },
                onRefresh = { onRefresh(ui.source.id) },
                onOpenSnapshot = onOpenSnapshot,
            )
        }
    }
}

@Composable
private fun FeedSourceBox(
    ui: SubscriptionSourceUi,
    expanded: Boolean,
    refreshing: Boolean,
    onToggleExpanded: () -> Unit,
    onRefresh: () -> Unit,
    onOpenSnapshot: (String) -> Unit,
) {
    val source = ui.source
    Surface(
        modifier = Modifier.fillMaxWidth().testTag(feedSourceTag(source.id)),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = source.title.ifBlank { source.siteName ?: source.url },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${ui.entries.size} 条",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = source.url,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (source.lastState == FeedState.FAILED) {
                Text(
                    text = "上次刷新失败：${source.lastError ?: "未知原因"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onRefresh, enabled = !refreshing) {
                    Text(
                        text = if (refreshing) "刷新中…" else "刷新",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            val latest = ui.latest
            if (latest == null) {
                Text(
                    text = "还没有条目。点「刷新」抓一次。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                FeedEntryCard(entry = latest, latest = true, onOpenSnapshot = onOpenSnapshot)
            }
            if (ui.older.isNotEmpty()) {
                TextButton(onClick = onToggleExpanded) {
                    Text(
                        text = if (expanded) "收起往期" else "往期 ${ui.older.size} 条",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (expanded) {
                    ui.older.forEach { entry ->
                        FeedEntryCard(entry = entry, latest = false, onOpenSnapshot = onOpenSnapshot)
                    }
                }
            }
        }
    }
}

@Composable
private fun FeedEntryCard(
    entry: FeedEntry,
    latest: Boolean,
    onOpenSnapshot: (String) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().testTag(feedEntryTag(entry.id)),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (latest) {
                Text(
                    text = "最新",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = entry.title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry.summary.isNotBlank()) {
                Text(
                    text = entry.summary,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = TimeFormat.clock(entry.publishedAt ?: entry.fetchedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!entry.snapshotFile.isNullOrBlank()) {
                    TextButton(onClick = { onOpenSnapshot(entry.id) }) {
                        Text(
                            text = "查看快照",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}
