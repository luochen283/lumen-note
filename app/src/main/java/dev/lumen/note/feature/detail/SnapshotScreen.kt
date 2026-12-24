package dev.lumen.note.feature.detail

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.lumen.note.ShiguangApp
import dev.lumen.note.core.data.SnapshotFormat
import dev.lumen.note.core.data.SnapshotStore
import dev.lumen.note.core.design.ShiguangMarkdown
import dev.lumen.note.core.design.swipeRightTo
import dev.lumen.note.core.model.ItemRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 快照查看（[[D-005]] §5.5）。
 *
 * 这里唯一值得反复确认的事是 **WebView 被关得够死**：
 * 快照是我们自己清洗过的静态 HTML，不需要 JS、不需要网络、不需要读写本地文件。
 * 三者全关之后，即使清洗漏掉了一个属性，它也拿不到文件、发不出请求。
 *
 * 为什么单独一个页面而不是详情页里的折叠块：快照常常很长，塞进详情页会让
 * 「看正文」和「看原文」两个动作互相打断；单独一页还能直接返回，不丢滚动位置。
 */
data class SnapshotUiState(
    /** 旧格式（1.0.0 的 `.html`）走锁定 WebView。 */
    val html: String? = null,
    /** 1.1.0 新格式（`.md`，Jina 或本地 HTML 转出的 Markdown）走 `ShiguangMarkdown`。 */
    val markdown: String? = null,
    val loading: Boolean = true,
    /** 快照读不出来时给用户的一句话（文件被清理 / 校验失败）。 */
    val error: String? = null,
)

class SnapshotViewModel(
    private val snapshotStore: SnapshotStore,
    private val items: ItemRepository,
    private val itemId: String,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SnapshotUiState())
    val uiState: StateFlow<SnapshotUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch { load() }
    }

    /**
     * 读快照并校验 sha256。
     *
     * 校验失败**不当成功**（[[D-005]] §7.2）：静默返回坏内容比报错更糟，
     * 因为界面会把它当成正常页面展示，用户以为「原文就长这样」。
     *
     * 快照文件可能已被配额 LRU 清掉而 DB 行还在——那时 [SnapshotStore.read] 报 FileNotFound，
     * 这里翻成「快照已清理，可重新抓取」，而不是一句笼统的加载失败。
     */
    private suspend fun load() {
        val item = items.find(itemId)
        if (item == null) {
            _uiState.value = SnapshotUiState(loading = false, error = "这条已经被删除了")
            return
        }
        if (item.snapshotFile.isNullOrBlank()) {
            _uiState.value = SnapshotUiState(loading = false, error = "这条还没有快照")
            return
        }
        // 1.1.0：格式由 items.snapshotFile 决定（.md → Markdown / .html → 旧 WebView），
        // 不在 DB 里加格式列——快照文件名本来就是格式的权威来源。
        val format = SnapshotStore.formatOf(item.snapshotFile) ?: SnapshotFormat.HTML
        val result = snapshotStore.read(itemId, item.snapshotSha256, item.snapshotFile)
        _uiState.value = result.fold(
            onSuccess = {
                if (format == SnapshotFormat.MARKDOWN) {
                    SnapshotUiState(markdown = it, loading = false)
                } else {
                    SnapshotUiState(html = it, loading = false)
                }
            },
            onFailure = { t ->
                val missing = t is java.io.FileNotFoundException
                SnapshotUiState(
                    loading = false,
                    error = if (missing) "快照文件已被清理，可以回详情页重新抓取" else "快照校验没通过，可能已损坏",
                )
            },
        )
    }

    companion object {
        fun factory(itemId: String): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) as ShiguangApp
                SnapshotViewModel(
                    snapshotStore = app.container.snapshotStore,
                    items = app.container.itemRepository,
                    itemId = itemId,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnapshotScreen(
    itemId: String,
    onBack: () -> Unit,
    viewModel: SnapshotViewModel = androidx.lifecycle.viewmodel.compose.viewModel(
        factory = SnapshotViewModel.factory(itemId),
    ),
) {
    // `collectAsStateWithLifecycle` 是 StateFlow 的**扩展属性**，不是带参函数。
    // 写成 `collectAsStateWithLifecycle(flow)` 时它解析不到，`state` 会被推成 `Any`，
    // 于是后面 `state.html` / `state.loading` 全部连着报 Unresolved reference——
    // 一行写错、五行报错，这是 Kotlin 里最常见的一种「错误位置骗人」。
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    // 1.1.0：左→右滑 = 返回。
    Box(modifier = Modifier.fillMaxSize().swipeRightTo(onBack)) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = if (state.markdown != null) "快照 · Markdown" else "快照",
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
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                )
            },
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                val html = state.html
                val markdown = state.markdown
                when {
                    // 1.1.0 新快照：Markdown 渲染（与便签/正文同一套主题字阶，可滚动）。
                    markdown != null -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                    ) {
                        ShiguangMarkdown(markdown = markdown)
                    }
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
}

/**
 * 保存 factory 里创建的那个 WebView。
 *
 * 为什么用一个可变持有者而不是 `remember { mutableStateOf<WebView?>(null) }`：
 * factory 在**组合过程中**执行，在那里写 MutableState 会触发一次「组合期改状态」，
 * Compose 会警告并可能多重组一轮。普通字段没有这个副作用。
 */
private class WebViewHolder {
    var view: WebView? = null
}

/**
 * 关得最死的 WebView 配置（[[D-005]] §5.5）。
 *
 * 逐条对应一个「万一清洗漏了」的兜底：
 * - `javaScriptEnabled = false`：快照是静态文本，没有脚本的执行需求；
 * - `allowFileAccess` / `allowContentAccess = false`：拿不到本地文件与 ContentProvider；
 * - `blockNetworkLoads = true`：即使漏了一个 `<img src=http://…>` 也发不出去；
 * - `domStorageEnabled = false`：不落地任何存储。
 *
 * 另加一个只放行首屏的 `WebViewClient`：点快照里的链接不跳转、不开外部浏览器。
 * 理由是这份文件的意义在于「当时那一页长什么样」，跳走了就回不到那个时间点；
 * 而 `blockNetworkLoads` 之下跳转也只会得到一个空白页，看起来像坏了。
 *
 * `onDispose` 里必须 `stopLoading()` + `destroy()`：WebView 持有原生资源，
 * 只让 Compose 丢掉引用不会释放它（[[D-005]] §7.1「资源泄漏」那一行）。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun SnapshotWebView(html: String) {
    val holder = remember { WebViewHolder() }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = false
                settings.domStorageEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): Boolean = true
                }
                loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                holder.view = this
            }
        },
    )

    // factory 里创建的那个实例在重组时不会重建；销毁要挂在 effect 上，
    // 否则离开页面时 WebView 的原生对象一直活着。
    //
    // 三步都不能省：
    // - `stopLoading()`：还在解析的页面会继续跑它自己的任务；
    // - 先从父 View 移除：直接 destroy 一个仍挂在视图树上的 WebView，
    //   在部分机型上会在下一次布局时抛 IllegalStateException；
    // - `destroy()`：真正释放原生资源。只把引用置空是没用的。
    DisposableEffect(Unit) {
        onDispose {
            holder.view?.let { webView ->
                webView.stopLoading()
                (webView.parent as? ViewGroup)?.removeView(webView)
                webView.destroy()
            }
            holder.view = null
        }
    }
}
