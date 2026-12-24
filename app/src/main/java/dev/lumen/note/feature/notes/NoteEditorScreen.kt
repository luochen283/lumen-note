package dev.lumen.note.feature.notes

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.lumen.note.core.design.ShiguangMarkdown
import dev.lumen.note.core.design.swipeRightTo

/**
 * 便签编辑（[[D-005]] §8.4 屏幕 2）。
 *
 * 两个模式：
 * - 编辑：裸 `BasicTextField`，不带 Material 输入框的描边与内边距，多行写起来才像纸；
 * - 预览：同一段 markdown 交给 [ShiguangMarkdown] 渲染。
 *
 * **返回即保存**：视图退出前调 `saveIfChanged()`，这样「写了但忘记点存下」不会丢内容。
 * 进程被系统杀掉时仍然会丢，这是没有独立草稿表的固有代价，已在 ViewModel 注释里写明。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteEditorScreen(
    itemId: String?,
    onDone: () -> Unit,
    /** P9：从某个盒子筛选里点「写便签」新建时带过来 —— 新便签要落进这个盒子。 */
    categoryId: String? = null,
    viewModel: NoteEditorViewModel = viewModel(factory = NoteEditorViewModel.factory(itemId, categoryId)),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        val msg = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeMessage()
    }

    // finishedItemId 非空即「已经落库」，统一由这里退出。空串表示「空内容、无需保存」。
    LaunchedEffect(state.finishedItemId) {
        if (state.finishedItemId != null) onDone()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize().swipeRightTo {
            viewModel.saveIfChanged()
            onDone()
        },
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (state.isNew) "新便签" else "编辑便签",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                },
                navigationIcon = {
                    TextButton(
                        onClick = {
                            viewModel.saveIfChanged()
                            onDone()
                        },
                    ) { Text("返回", style = MaterialTheme.typography.bodyMedium) }
                },
                actions = {
                    TextButton(onClick = viewModel::togglePreview) {
                        Text(
                            text = if (state.preview) "编辑" else "预览",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    TextButton(onClick = viewModel::save) {
                        Text("存下", style = MaterialTheme.typography.bodyMedium)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (state.preview) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                ) {
                    if (state.body.isBlank()) {
                        Text(
                            text = "还没有内容",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        ShiguangMarkdown(markdown = state.body)
                    }
                }
            } else {
                BasicTextField(
                    value = state.body,
                    onValueChange = viewModel::updateBody,
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { inner ->
                        if (state.body.isEmpty()) {
                            Text(
                                text = "写点什么。支持 markdown：标题、粗体、列表、引用、代码块。",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        inner()
                    },
                )
            }
        }
    }
}
