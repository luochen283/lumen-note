package dev.lumen.note.feature.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.lumen.note.ShiguangApp
import dev.lumen.note.core.model.CaptureAttempt
import dev.lumen.note.core.model.CaptureLogRepository
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemGroupRepository
import dev.lumen.note.core.model.ItemRepository
import dev.lumen.note.core.task.IngestionRouter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 详情页状态。
 *
 * [item] 为 null 有两种可能：还在加载（[loading] 为真）或条目已不存在（[gone] 为真）。
 * 摊平成两个布尔量而不是包 sealed class：界面上它只影响三行分支，
 * 包一层 sealed 反而要让每个 when 都写全。
 */
data class ItemDetailUiState(
    val item: Item? = null,
    /** 抓取记录，**新的在前**（DAO 按 `startedAt DESC` 取）。失败时它就是「为什么没抓下来」的现场。 */
    val attempts: List<CaptureAttempt> = emptyList(),
    /** P9：关联文档（另一头的条目）。 */
    val related: List<Item> = emptyList(),
    val loading: Boolean = true,
    val gone: Boolean = false,
    val message: String? = null,
)

/**
 * 条目详情（[[D-005]] §8.4 屏幕 3）。
 *
 * 用 `observe(id)` 而不是 `find(id)`：P4 抓到网页后会把 `captureState` 与正文回填，
 * 那时用户正开着详情页，界面应当自己从「待抓取」变成正文，而不是要他退出重进。
 */
class ItemDetailViewModel(
    private val items: ItemRepository,
    private val itemId: String,
    /** 重试抓取要重新入队（2.0 · B4 起走 tasks 队列），所以详情页也需要它。 */
    private val ingestionRouter: IngestionRouter,
    /** 抓取记录直接读 `capture_attempts`（[[D-005]] §8.4 / §9）。 */
    private val logs: CaptureLogRepository,
    /** P10：详情页的「关联文档」一节（同组的其他成员）。 */
    private val groups: ItemGroupRepository,
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val message = MutableStateFlow<String?>(null)

    val uiState: StateFlow<ItemDetailUiState> = combine(
        items.observe(itemId),
        logs.observeByItem(itemId),
        groups.observeRelatedItems(itemId),
        message,
    ) { item, attempts, related, msg ->
        ItemDetailUiState(
            item = item,
            attempts = attempts,
            related = related,
            loading = false,
            gone = item == null,
            message = msg,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ItemDetailUiState(),
    )

    /** 软删除进回收站。成功后由界面负责返回上一页。 */
    fun delete(onDeleted: () -> Unit) {
        viewModelScope.launch {
            val result = items.softDelete(itemId, now())
            if (result.isSuccess) onDeleted()
            else message.value = result.exceptionOrNull()?.message ?: "删除失败"
        }
    }

    /**
     * 重试抓取（[[D-005]] §8.4 屏幕 3「失败时的「重试」」）。
     *
     * 两步顺序固定：先把条目推回 `PENDING`，再入队。反过来的话，Worker 可能在
     * `markPending` 之前就跑起来，`pendingForFetch` 查不到它，而 WorkManager 又认为
     * 已经排过了——那条链接就卡在「失败」上，直到下次冷启动的补排。
     *
     * 入队失败**不回滚** `PENDING`：下次冷启动的 `reschedulePending` 会捡起来。
     * 回滚反而会把它变回 `FAILED`，用户点了重试却什么都没发生。
     *
     * 2.0 · B4（第③步）：入队口换成 [IngestionRouter]（写一行 tasks + 唤醒 TaskWorker），
     * 同一个 itemId+profile 的旧任务若是 DONE / DEAD 会被 `TaskQueue.enqueue` 复位回 PENDING。
     */
    fun retry() {
        viewModelScope.launch {
            val item = items.find(itemId)
            if (item == null) {
                message.value = "这条已经不在了"
                return@launch
            }
            val url = item.url
            if (url.isNullOrBlank()) {
                message.value = "这条没有链接，没法重新抓取"
                return@launch
            }
            items.markPending(itemId, now()).fold(
                onSuccess = {
                    message.value = "已重新排队，抓到后会自己更新"
                    ingestionRouter.enqueueWeb(itemId, item.traceId)
                },
                onFailure = { message.value = it.message ?: "重试失败" },
            )
        }
    }

    fun consumeMessage() {
        message.value = null
    }

    companion object {
        fun factory(itemId: String): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) as ShiguangApp
                ItemDetailViewModel(
                    items = app.container.itemRepository,
                    itemId = itemId,
                    ingestionRouter = app.container.ingestionRouter,
                    logs = app.container.captureLogRepository,
                    groups = app.container.itemGroupRepository,
                )
            }
        }
    }
}
