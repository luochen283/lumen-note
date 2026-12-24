package dev.lumen.note.feature.categories

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.lumen.note.core.design.BoxChipUi
import dev.lumen.note.core.design.BoxColorStrip
import dev.lumen.note.core.design.boxColorOf
import dev.lumen.note.core.design.swipeRightTo

/**
 * 盒子页（[[D-005]] §8.4 屏幕 5）。
 *
 * 用列表而不是网格：每个盒子要同时显示「名字 + 条数 + 三个操作」，网格里塞不下；
 * 用户在这里的动作是「管理」（改名、换色、删），不是「浏览」，信息密度比视觉整齐重要。
 *
 * 删除**不弹二次确认**，但提示语写清后果（条目回到未分类）。理由：盒子只是容器，
 * 误删的代价是「重建一个再拖回去」；每次删都弹窗会把「清理盒子」变成负担。
 * 而且真删错了也不丢东西：未分类里那几条还在。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoxesScreen(
    onBack: () -> Unit,
    viewModel: BoxesViewModel = viewModel(factory = BoxesViewModel.Factory),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var creating by remember { mutableStateOf(false) }
    /** 正在改名的盒子。null 表示对话框关闭。 */
    var renaming by remember { mutableStateOf<BoxChipUi?>(null) }
    /** 正在换色的盒子。null 表示面板关闭。 */
    var recoloring by remember { mutableStateOf<BoxChipUi?>(null) }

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
                        text = "盒子",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                },
                navigationIcon = {
                    TextButton(onClick = onBack) {
                        Text("返回", style = MaterialTheme.typography.bodyMedium)
                    }
                },
                actions = {
                    TextButton(onClick = { creating = true }) {
                        Text("新建", style = MaterialTheme.typography.bodyMedium)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "summary") {
                val trashPart = if (state.trash > 0) " · 回收站 ${state.trash} 条" else ""
                Text(
                    text = "一共 ${state.aliveTotal} 条 · 未分类 ${state.uncategorized} 条$trashPart",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }

            if (!state.loading && state.boxes.isEmpty()) {
                item(key = "empty") {
                    Text(
                        text = "还没有盒子。新建一个，再把条目拖进去或用「移入盒子」。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            }

            items(state.boxes, key = { it.id }) { box ->
                BoxManageRow(
                    box = box,
                    onRename = { renaming = box },
                    onRecolor = { recoloring = box },
                    onDelete = { viewModel.delete(box.id, box.name) },
                )
            }
        }
    }

    if (creating) {
        NameDialog(
            title = "新建盒子",
            initial = "",
            confirmText = "建好",
            onDismiss = { creating = false },
            onConfirm = { name ->
                viewModel.create(name)
                creating = false
            },
        )
    }

    val renameTarget = renaming
    if (renameTarget != null) {
        NameDialog(
            title = "改名",
            initial = renameTarget.name,
            confirmText = "改好",
            onDismiss = { renaming = null },
            onConfirm = { name ->
                viewModel.rename(renameTarget.id, name)
                renaming = null
            },
        )
    }

    val recolorTarget = recoloring
    if (recolorTarget != null) {
        ColorDialog(
            current = recolorTarget.colorKey,
            onDismiss = { recoloring = null },
            onPick = { key ->
                viewModel.recolor(recolorTarget.id, key)
                recoloring = null
            },
        )
    }
}

@Composable
private fun BoxManageRow(
    box: BoxChipUi,
    onRename: () -> Unit,
    onRecolor: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(boxColorOf(box.colorKey), CircleShape),
                )
                Text(
                    text = box.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${box.count} 条",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onRename) {
                    Text("改名", style = MaterialTheme.typography.labelSmall)
                }
                TextButton(onClick = onRecolor) {
                    Text("换色", style = MaterialTheme.typography.labelSmall)
                }
                TextButton(onClick = onDelete) {
                    Text(
                        text = "删除",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun NameDialog(
    title: String,
    initial: String,
    confirmText: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    // 不用 rememberSaveable：对话框随状态销毁，转屏时重建出空输入
    // 比「保留半句名字」更安全（用户会看清自己要重打一遍）。
    var text by remember { mutableStateOf(initial) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    placeholder = { Text("盒子名，最多 30 个字") },
                    textStyle = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = "重名的盒子会被拒绝。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(text) },
                enabled = text.isNotBlank(),
            ) { Text(confirmText) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun ColorDialog(
    current: String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("换个颜色", style = MaterialTheme.typography.titleMedium) },
        text = {
            // P6 修的真机缺陷：这里原本是一行不滚动的 `Row`。8 个色块 28dp + 7 个间隔 10dp
            // 共 294dp，而 AlertDialog 的 text 槽在多数机型上只有 ~280dp 宽——
            // 最后两个颜色被裁在屏幕外，且**没法滑过去**（Row 不滚）。
            // 换成分离出来的 BoxColorStrip（横向滚动 + 每块 testTag），
            // 行为由 P6UiTest 的「色块可以横向滑动」钉住，不再靠肉眼。
            BoxColorStrip(current = current, onPick = onPick)
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
