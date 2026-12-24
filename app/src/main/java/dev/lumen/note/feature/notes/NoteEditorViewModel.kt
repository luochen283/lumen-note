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
import dev.lumen.note.core.model.DraftRepository
import dev.lumen.note.core.model.ItemRepository
import dev.lumen.note.core.model.NEW_DRAFT_KEY
import dev.lumen.note.core.model.NoteDraft
import dev.lumen.note.core.model.draftKeyFor
import dev.lumen.note.core.model.pickEditorBody
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
 * 1.1.0 起有两层保存：
 * 1. **草稿层**（[DraftRepository]）：正文每变一次就写一行 `note_drafts`，
 *    进程被杀 / 没电 / 手滑退出后再打开能恢复；正式保存成功后删掉草稿。
 * 2. **正式层**：点「存下」或返回时的 `saveIfChanged()` 把内容写进 `items`。
 *
 * 为什么另建草稿表：新建便签还没有 itemId，边写边存会造出半成品条目；
 * 编辑已有便签时边写边存会把 `updatedAt` 推后。草稿是独立一行，不进时光流、不进导出、不进 LLM。
 * **不吹零丢失**：草稿写入是异步的，最后一次按键若在进程被杀前还没落盘，仍会丢——
 * 窗口从「整个编辑过程」缩到「最后一次写入的一瞬」。
 */
class NoteEditorViewModel(
    private val items: ItemRepository,
    private val capture: CaptureService,
    private val drafts: DraftRepository,
    private val itemId: String?,
    /** P9：从盒子里新建便签时，这个新便签落进哪个盒子。null = 老行为（默认盒子）。 */
    private val categoryId: String? = null,
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val _state = MutableStateFlow(NoteEditorUiState(isNew = itemId == null))
    val state: StateFlow<NoteEditorUiState> = _state.asStateFlow()

    /** 已落库过就不再重复保存，避免返回时多插一条。 */
    private var savedOnce = false

    /** 草稿写入与清理串行化：否则「保存成功后删草稿」可能被一条迟到的更新写回来。 */
    private val draftLock = Mutex()

    init {
        viewModelScope.launch {
            if (itemId != null) {
                _state.value = _state.value.copy(loading = true)
                val item = items.find(itemId)
                if (item == null) {
                    _state.value = _state.value.copy(loading = false, message = "这条已经不存在了")
                } else {
                    val draft = drafts.find(draftKeyFor(itemId))
                    val picked = pickEditorBody(itemId, item.body, item.updatedAt, draft)
                    _state.value = _state.value.copy(
                        body = picked.body.orEmpty(),
                        loading = false,
                        isNew = false,
                        message = if (picked.restored) RESTORED_MESSAGE else null,
                    )
                }
            } else {
                // 新便签：空白编辑器恢复上一次没写完的草稿。
                val draft = drafts.find(NEW_DRAFT_KEY)
                if (draft != null && draft.body.isNotBlank() && _state.value.body.isEmpty()) {
                    _state.value = _state.value.copy(body = draft.body, message = RESTORED_MESSAGE)
                }
            }
        }
    }

    fun updateBody(text: String) {
        // 编辑器本身不设长度上限（便签允许较长），真正的上限在入库前由设计口径 §7.1 约束。
        _state.value = _state.value.copy(body = text)
        persistDraft(text)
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
            savedOnce = true
            viewModelScope.launch {
                clearDraft()
                _state.value = _state.value.copy(finishedItemId = "")
            }
            return
        }
        if (rejectIfTooLong(body)) return
        if (savedOnce) return
        savedOnce = true
        viewModelScope.launch {
            val id = itemId
            if (id == null) {
                when (val result = capture.submitNote(body, destination = newNoteTarget())) {
                    is CaptureService.Result.Saved -> finishSaved(result.itemId)
                    is CaptureService.Result.Duplicate -> finishSaved(result.itemId)
                    CaptureService.Result.Empty -> {
                        clearDraft()
                        _state.value = _state.value.copy(finishedItemId = "")
                    }
                    is CaptureService.Result.Failed -> {
                        savedOnce = false
                        _state.value = _state.value.copy(message = result.reason)
                    }
                }
            } else {
                val result = items.updateContent(id, NoteModule.titleOf(body), body, now())
                if (result.isSuccess) {
                    finishSaved(id)
                } else {
                    savedOnce = false
                    _state.value = _state.value.copy(message = result.exceptionOrNull()?.message ?: "保存失败")
                }
            }
        }
    }

    /**
     * 返回时的兜底：内容与原文不同才写库。
     * 未改动就返回不该产生一次多余写（会把 `updatedAt` 推后，让「最近修改」失真）。
     * 1.1.0：即使不写库，也要清掉已无意义的草稿（内容已与正式内容一致）。
     */
    fun saveIfChanged() {
        val body = _state.value.body
        if (savedOnce) return
        if (body.isBlank()) {
            viewModelScope.launch { clearDraft() }
            return
        }
        if (rejectIfTooLong(body)) return
        savedOnce = true
        viewModelScope.launch {
            val id = itemId
            if (id == null) {
                when (val result = capture.submitNote(body, destination = newNoteTarget())) {
                    is CaptureService.Result.Saved -> finishSaved(result.itemId)
                    is CaptureService.Result.Duplicate -> finishSaved(result.itemId)
                    CaptureService.Result.Empty -> clearDraft()
                    is CaptureService.Result.Failed -> {
                        savedOnce = false
                        _state.value = _state.value.copy(message = result.reason)
                    }
                }
            } else {
                val item = items.find(id)
                val original = item?.body
                val saved = if (original == null) {
                    // 条目已不存在：没有可保存的地方，返回即可。
                    true
                } else if (original == body) {
                    // 没改动就不写：把 updatedAt 推后会让「最近修改」失真。
                    true
                } else {
                    items.updateContent(id, NoteModule.titleOf(body), body, now()).isSuccess
                }
                if (saved) {
                    clearDraft()
                } else {
                    savedOnce = false
                }
            }
        }
    }

    private suspend fun finishSaved(savedItemId: String) {
        clearDraft()
        _state.value = _state.value.copy(finishedItemId = savedItemId)
    }

    /** 每次正文变化都写草稿；空白正文 = 没有草稿（删行）。 */
    private fun persistDraft(text: String) {
        val key = draftKeyFor(itemId)
        val at = now()
        viewModelScope.launch {
            draftLock.withLock {
                if (text.isBlank()) {
                    drafts.delete(key)
                } else {
                    drafts.save(NoteDraft(key = key, body = text, categoryId = categoryId, updatedAt = at))
                }
            }
        }
    }

    private suspend fun clearDraft() {
        val key = draftKeyFor(itemId)
        draftLock.withLock { drafts.delete(key) }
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
        const val RESTORED_MESSAGE = "已恢复上次没写完的草稿"

        fun factory(itemId: String?, categoryId: String? = null): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) as ShiguangApp
                NoteEditorViewModel(
                    items = app.container.itemRepository,
                    capture = app.container.captureService,
                    drafts = app.container.draftRepository,
                    itemId = itemId,
                    categoryId = categoryId,
                )
            }
        }
    }
}
