package dev.lumen.note.feature.recycle

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.lumen.note.ShiguangApp
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 回收站状态（[[D-005]] §8.4 屏幕 6 的回收站入口）。 */
data class RecycleBinUiState(
    val items: List<Item> = emptyList(),
    val loading: Boolean = true,
    val message: String? = null,
)

/**
 * 回收站（`deletedAt` 非空的条目）。
 *
 * 三件事全部走 `ItemRepository`，界面不直接写库：
 * - 恢复：`deletedAt` 清空，条目回到它原来的盒子（`categoryId` 一直留着）；
 * - 彻底删除：删行 + 删快照文件；
 * - 清空：一次删干净，返回条数。
 *
 * **只有彻底删除才动快照文件**。软删除只改一列，文件留着——否则「恢复」回来
 * 也只剩正文、没有快照，而用户往往正是为了那份快照才恢复的。
 */
class RecycleBinViewModel(
    private val items: ItemRepository,
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val message = MutableStateFlow<String?>(null)

    val uiState: StateFlow<RecycleBinUiState> = combine(
        items.observeRecycleBin(),
        message,
    ) { list, msg ->
        RecycleBinUiState(items = list, loading = false, message = msg)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = RecycleBinUiState(),
    )

    fun restore(id: String) {
        viewModelScope.launch {
            items.restore(id, now())
                .onSuccess { message.value = "已恢复，回到时光流" }
                .onFailure { message.value = it.message ?: "恢复失败" }
        }
    }

    /**
     * 彻底删除。
     *
     * 文案里带标题：用户在回收站里点「彻底删除」时，最想确认的是「删的是不是这一条」。
     * 只说「已删除」的话，他要么再翻一遍列表，要么担心删错了。
     */
    fun deleteForever(id: String, title: String) {
        viewModelScope.launch {
            items.hardDelete(id)
                .onSuccess { message.value = "已彻底删除「$title」" }
                .onFailure { message.value = it.message ?: "删除失败" }
        }
    }

    fun purgeAll() {
        viewModelScope.launch {
            items.purgeRecycleBin().fold(
                onSuccess = { count ->
                    message.value = if (count > 0) "已清空回收站（$count 条）" else "回收站本来就是空的"
                },
                onFailure = { message.value = it.message ?: "清空失败" },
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
                RecycleBinViewModel(items = app.container.itemRepository)
            }
        }
    }
}
