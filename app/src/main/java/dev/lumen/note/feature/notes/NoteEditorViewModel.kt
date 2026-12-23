package dev.lumen.note.feature.notes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.lumen.note.ShiguangApp
import dev.lumen.note.core.capture.CaptureService
import dev.lumen.note.core.capture.NoteModule
import dev.lumen.note.core.model.CaptureTarget
import dev.lumen.note.core.model.ItemRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 便签编辑器的状态。 */
data class NoteEditorUiState(
    val body: String = "",
    val preview: Boolean = false,
    val loading: Boolean = false,
    val isNew: Boolean = true,
    /** 已保存并可以返回时非空。 */
    val finishedItemId: String? = null,
    val message: String? = null,
)

/**
 * 便签编辑（[[D-005]] §8.4 屏幕 2）。
 *
 * 「退出自动存草稿」在这里的落地方式：**新便签离开时如果非空，就直接存成一条便签**。
 * 没有另建一套「草稿表」——草稿本身就是便签，多一层只会让「我写的东西在哪」变得难答。
 * 已知边界：进程被系统杀掉时来不及存，这一段确实会丢，注释里写清楚而不是假装没有。
 */
class NoteEditorViewModel(
    private val items: ItemRepository,
    private val capture: CaptureService,
    private val itemId: String?,
    /** P9：从盒子里新建便签时，这个新便签落进哪个盒子。null = 老行为（默认盒子）。 */
    private val categoryId: String? = null,
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val _state = MutableStateFlow(NoteEditorUiState(isNew = itemId == null))
    val state: StateFlow<NoteEditorUiState> = _state.asStateFlow()

    /** 已落库过就不再重复保存，避免返回时多插一条。 */
    private var savedOnce = false

    init {
        if (itemId != null) {
            _state.value = _state.value.copy(loading = true)
            viewModelScope.launch {
                val item = items.find(itemId)
                _state.value = if (item == null) {
                    _state.value.copy(loading = false, message = "这条已经不存在了")
                } else {
                    _state.value.copy(body = item.body, loading = false, isNew = false)
                }
            }
        }
    }

    fun updateBody(text: String) {
        // 编辑器本身不设长度上限（便签允许较长），真正的上限在入库前由设计口径 §7.1 约束。
        _state.value = _state.value.copy(body = text)
    }

    fun togglePreview() {
        _state.value = _state.value.copy(preview = !_state.value.preview)
    }

    fun consumeMessage() {
        _state.value = _state.value.copy(message = null)
    }

    /** 显式保存。空内容直接返回，不建空条目。 */
    fun save() {
        val body = _state.value.body
        if (body.isBlank()) {
            _state.value = _state.value.copy(finishedItemId = "")
            return
        }
        if (rejectIfTooLong(body)) return
        if (savedOnce) return
        savedOnce = true
        viewModelScope.launch {
            val id = itemId
            if (id == null) {
                when (val result = capture.submitNote(body, destination = newNoteTarget())) {
                    is CaptureService.Result.Saved ->
                        _state.value = _state.value.copy(finishedItemId = result.itemId)
                    is CaptureService.Result.Duplicate ->
                        _state.value = _state.value.copy(finishedItemId = result.itemId)
                    CaptureService.Result.Empty ->
                        _state.value = _state.value.copy(finishedItemId = "")
                    is CaptureService.Result.Failed -> {
                        savedOnce = false
                        _state.value = _state.value.copy(message = result.reason)
                    }
                }
            } else {
                val result = items.updateContent(id, NoteModule.titleOf(body), body, now())
                _state.value = if (result.isSuccess) {
                    _state.value.copy(finishedItemId = id)
                } else {
                    savedOnce = false
                    _state.value.copy(message = result.exceptionOrNull()?.message ?: "保存失败")
                }
            }
        }
    }

    /**
     * 返回时的兜底：内容与原文不同才写库。
     * 未改动就返回不该产生一次多余写（会把 `updatedAt` 推后，让「最近修改」失真）。
     */
    fun saveIfChanged() {
        val body = _state.value.body
        if (body.isBlank() || savedOnce) return
        if (rejectIfTooLong(body)) return
        savedOnce = true
        viewModelScope.launch {
            val id = itemId
            val saved = if (id == null) {
                capture.submitNote(body, destination = newNoteTarget()) is CaptureService.Result.Saved
            } else {
                val original = items.find(id)?.body
                // 没改动就不写：把 updatedAt 推后会让「最近修改」失真。
                if (original == null || original == body) {
                    true
                } else {
                    items.updateContent(id, NoteModule.titleOf(body), body, now()).isSuccess
                }
            }
            if (!saved) savedOnce = false
        }
    }

    /** P9：新建便签时把「我在哪个盒子里」带进 CaptureService。 */
    private fun newNoteTarget(): CaptureTarget? = categoryId?.let { CaptureTarget(it) }

    /**
     * 便签正文超过 [NoteModule.MAX_BODY_CHARS] 时拦下并提示，返回 true 表示已拦截。
     *
     * 新建走 `CaptureService.submitNote` → `NoteModule.create`，那里已经 `require` 过一次；
     * 这里覆盖的是**编辑已有便签**的路径：它直接调 `items.updateContent`，不经过模块。
     * 两处共用同一句提示，不各写一份文案。
     */
    private fun rejectIfTooLong(body: String): Boolean {
        if (body.length <= NoteModule.MAX_BODY_CHARS) return false
        _state.value = _state.value.copy(message = NoteModule.bodyTooLongMessage(body.length))
        return true
    }

    companion object {
        fun factory(itemId: String?, categoryId: String? = null): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) as ShiguangApp
                NoteEditorViewModel(
                    items = app.container.itemRepository,
                    capture = app.container.captureService,
                    itemId = itemId,
                    categoryId = categoryId,
                )
            }
        }
    }
}
