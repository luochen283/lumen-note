package dev.lumen.note.feature.categories

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.lumen.note.ShiguangApp
import dev.lumen.note.core.design.BoxChipUi
import dev.lumen.note.core.model.CategoryRepository
import dev.lumen.note.core.model.ItemRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 盒子页状态（[[D-005]] §8.4 屏幕 5）。 */
data class BoxesUiState(
    val boxes: List<BoxChipUi> = emptyList(),
    val uncategorized: Int = 0,
    val trash: Int = 0,
    val loading: Boolean = true,
    val message: String? = null,
) {
    /** 「未删除」总数。回收站里的不算——它不该出现在「我一共存了多少」里。 */
    val aliveTotal: Int get() = boxes.sumOf { it.count } + uncategorized
}

/**
 * 盒子管理（新建 / 改名 / 改色 / 删除）。
 *
 * 四个动作全部走 `CategoryRepository`，界面不直接写库。返回 `Result` 而不是抛异常：
 * 「名字重复」「超过 30 字」是用户输入的常态，不是程序缺陷，必须变成一句提示。
 *
 * **删除的提示语是刻意写长的**：「已删除」三个字会让用户担心「里面的东西呢」。
 * 说清「条目已回到未分类」，他就不用去回收站找（[[D-005]] §3.2）。
 */
class BoxesViewModel(
    private val categories: CategoryRepository,
    private val items: ItemRepository,
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val message = MutableStateFlow<String?>(null)

    val uiState: StateFlow<BoxesUiState> = combine(
        categories.observeAll(),
        items.observeCounts(),
        message,
    ) { cats, counts, msg ->
        BoxesUiState(
            boxes = cats.map { cat ->
                BoxChipUi(
                    id = cat.id,
                    name = cat.name,
                    colorKey = cat.colorKey,
                    count = counts.byCategory[cat.id] ?: 0,
                )
            },
            uncategorized = counts.uncategorized,
            trash = counts.trash,
            loading = false,
            message = msg,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = BoxesUiState(),
    )

    fun create(name: String) {
        viewModelScope.launch {
            val result = categories.create(name, colorKey = null, now = now())
            message.value = result.fold(
                onSuccess = { "已建好「${it.name}」" },
                onFailure = { it.message ?: "新建失败" },
            )
        }
    }

    fun rename(id: String, name: String) {
        viewModelScope.launch {
            categories.rename(id, name)
                .onSuccess { message.value = "已改名" }
                .onFailure { message.value = it.message ?: "改名失败" }
        }
    }

    fun recolor(id: String, colorKey: String) {
        viewModelScope.launch {
            categories.recolor(id, colorKey)
                .onSuccess { message.value = "已换色" }
                .onFailure { message.value = it.message ?: "换色失败" }
        }
    }

    fun delete(id: String, name: String) {
        viewModelScope.launch {
            categories.delete(id)
                .onSuccess { message.value = "已删除「$name」，里面的条目回到了未分类" }
                .onFailure { message.value = it.message ?: "删除失败" }
        }
    }

    fun consumeMessage() {
        message.value = null
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) as ShiguangApp
                BoxesViewModel(
                    categories = app.container.categoryRepository,
                    items = app.container.itemRepository,
                )
            }
        }
    }
}
