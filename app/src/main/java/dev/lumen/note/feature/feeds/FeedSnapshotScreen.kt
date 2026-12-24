package dev.lumen.note.feature.feeds

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.lumen.note.ShiguangApp
import dev.lumen.note.core.data.SnapshotStore
import dev.lumen.note.core.design.swipeRightTo
import dev.lumen.note.core.model.FeedRepository
import dev.lumen.note.feature.detail.SnapshotUiState
import dev.lumen.note.feature.detail.SnapshotWebView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** P9：订阅条目快照页的 ViewModel（读 feed_entries 的 snapshotFile）。 */
class FeedSnapshotViewModel(
    private val snapshots: SnapshotStore,
    private val feeds: FeedRepository,
    private val entryId: String,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SnapshotUiState())
    val uiState: StateFlow<SnapshotUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        val entry = feeds.findEntry(entryId)
        if (entry == null) {
            _uiState.value = SnapshotUiState(loading = false, error = "这条已经不存在了")
            return
        }
        if (entry.snapshotFile.isNullOrBlank()) {
            _uiState.value = SnapshotUiState(loading = false, error = "这条还没有快照")
            return
        }
        val result = snapshots.read(entryId, entry.snapshotSha256)
        _uiState.value = result.fold(
            onSuccess = { SnapshotUiState(html = it, loading = false) },
            onFailure = { t ->
                val missing = t is java.io.FileNotFoundException
                SnapshotUiState(
                    loading = false,
                    error = if (missing) "快照文件已被清理" else "快照校验没通过，可能已损坏",
                )
            },
        )
    }

    companion object {
        fun factory(entryId: String): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) as ShiguangApp
                FeedSnapshotViewModel(
                    snapshots = app.container.snapshotStore,
                    feeds = app.container.feedRepository,
                    entryId = entryId,
                )
            }
        }
    }
}

/** 订阅条目的快照页（P9）。与 [dev.lumen.note.feature.detail.SnapshotScreen] 同一套 WebView 锁死配置。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedSnapshotScreen(
    entryId: String,
    onBack: () -> Unit,
    viewModel: FeedSnapshotViewModel = viewModel(factory = FeedSnapshotViewModel.factory(entryId)),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    Scaffold(
        modifier = Modifier.fillMaxSize().swipeRightTo(onBack),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "快照",
                        style = MaterialTheme.typography.titleMedium,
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
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            val html = state.html
            when {
                html != null -> SnapshotWebView(html)
                state.loading -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                else -> Text(
                    text = state.error ?: "读不出快照",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                )
            }
        }
    }
}
