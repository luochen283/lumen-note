package dev.lumen.note.feature.feeds

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.lumen.note.ShiguangApp
import dev.lumen.note.core.model.FeedEntry
import dev.lumen.note.core.model.FeedRepository
import dev.lumen.note.core.model.FeedSource
import dev.lumen.note.core.model.digestFeed
import dev.lumen.note.core.rss.FeedRefreshPipeline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 订阅页里一个信源 + 它的条目（position 升序，第 0 条 = 最新）。 */
data class SubscriptionSourceUi(
    val source: FeedSource,
    val entries: List<FeedEntry>,
) {
    private val digest: dev.lumen.note.core.model.FeedDigest get() = digestFeed(entries)
    val latest: FeedEntry? get() = digest.latest
    val older: List<FeedEntry> get() = digest.older
}

data class SubscriptionsUiState(
    val sources: List<SubscriptionSourceUi> = emptyList(),
    val loading: Boolean = true,
    val message: String? = null,
    val refreshing: Set<String> = emptySet(),
)

/**
 * 订阅页 ViewModel（P9）。
 *
 * 「收到 rss 连接即默认作为信源录入」后的落点：`observeSources()` + `observeAllEntries()` 两条流
 * combine 出一棵「信源 → 条目」的树。刷新按钮手动调 [FeedRefreshPipeline]（也由入队 Worker 自动跑）。
 */
class SubscriptionsViewModel(
    private val feeds: FeedRepository,
    private val pipeline: FeedRefreshPipeline,
) : ViewModel() {

    private val message = MutableStateFlow<String?>(null)
    private val refreshing = MutableStateFlow<Set<String>>(emptySet())

    val uiState: StateFlow<SubscriptionsUiState> = combine(
        feeds.observeSources(),
        feeds.observeAllEntries(),
        message,
        refreshing,
    ) { sources, entries, msg, refr ->
        val bySource = entries.groupBy { it.sourceId }
        SubscriptionsUiState(
            sources = sources.map { SubscriptionSourceUi(it, bySource[it.id].orEmpty()) },
            loading = false,
            message = msg,
            refreshing = refr,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SubscriptionsUiState(),
    )

    fun refresh(sourceId: String) {
        if (sourceId in refreshing.value) return
        viewModelScope.launch {
            refreshing.value = refreshing.value + sourceId
            val outcome = withContext(Dispatchers.IO) { pipeline.refresh(sourceId) }
            refreshing.value = refreshing.value - sourceId
            message.value = when (outcome) {
                is FeedRefreshPipeline.Outcome.Refreshed ->
                    "已刷新：${outcome.total} 条，新 ${outcome.added} 条" +
                        if (outcome.snapshotted) "（最新一条快照已存）" else ""
                is FeedRefreshPipeline.Outcome.Failed -> outcome.message
                FeedRefreshPipeline.Outcome.SourceGone -> "这个信源已经不在了"
            }
        }
    }

    fun consumeMessage() {
        message.value = null
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) as ShiguangApp
                SubscriptionsViewModel(
                    feeds = app.container.feedRepository,
                    pipeline = app.container.feedRefreshPipeline,
                )
            }
        }
    }
}
