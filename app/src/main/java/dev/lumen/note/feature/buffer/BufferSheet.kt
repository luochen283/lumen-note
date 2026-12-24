package dev.lumen.note.feature.buffer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.lumen.note.core.model.BufferEntry
import dev.lumen.note.core.model.BufferKind

const val BUFFER_SHEET_TAG = "buffer-sheet"

/** 面板最多占屏高的比例：留出一截让用户还看得见底下的时光流。 */
private const val BUFFER_SHEET_HEIGHT_FRACTION = 0.9f

/** 1.1.0：某条缓冲区卡片的「存下」按钮 testTag（按条目 id 唯一，测试不靠节点顺序猜）。 */
fun bufferPromoteTag(id: String): String = "buffer-promote-$id"

/** 1.1.0：某条缓冲区卡片的「丢掉」按钮 testTag。 */
fun bufferDismissTag(id: String): String = "buffer-dismiss-$id"

/**
 * 1.1.0：缓冲区面板（[[D-005]] §16.1）。
 *
 * 剪贴板里读到的内容先落进缓冲区，不直接进 `items`；用户在这里点「存下」才走
 * `CaptureService`（调用方 [dev.lumen.note.core.auth.CaptureCaller.BUFFER]）变成正式条目。
 * 面板只负责展示与转发动作，判断都在 ViewModel / 仓库里。
 *
 * 固定用 `fillMaxHeight(0.9f)` + 列表 `weight(1f)`：条目多时列表自己滚，底部
 * 「全部存下 / 全部清掉」按钮始终在屏幕内（与 QuickCaptureSheet 的溢出修复同一口径——
 * 不再让内容无限长高把按钮顶出去）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BufferSheet(
    entries: List<BufferEntry>,
    onDismiss: () -> Unit,
    onPromote: (String) -> Unit,
    onPromoteAll: () -> Unit,
    onDismissEntry: (String) -> Unit,
    onDismissAll: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(BUFFER_SHEET_HEIGHT_FRACTION)
                .imePadding()
                .padding(horizontal = 20.dp)
                .testTag(BUFFER_SHEET_TAG),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "缓冲区",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${entries.size} 条待处理",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = "剪贴板里回来的文字和链接先放在这里，不进资料库、不进导出，也不给模型。" +
                    "点「存下」才成为正式条目；疑似密码、密钥的内容不会自动收进来。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            if (entries.isEmpty()) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "缓冲区是空的",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "回到应用时只读一次剪贴板；目前自动收文字和链接。" +
                            "想立刻存东西，用右下角的「＋」或系统的分享入口。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(entries, key = { it.id }) { entry ->
                        BufferEntryCard(
                            entry = entry,
                            onPromote = { onPromote(entry.id) },
                            onDismiss = { onDismissEntry(entry.id) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismissAll) {
                        Text("全部清掉", style = MaterialTheme.typography.bodyMedium)
                    }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = onPromoteAll) {
                        Text("全部存下", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun BufferEntryCard(
    entry: BufferEntry,
    onPromote: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (entry.kind == BufferKind.WEB) "网页" else "文字",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                val app = entry.sourceApp
                if (!app.isNullOrBlank()) {
                    Text(
                        text = " · 来自 $app",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = entry.preview,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag(bufferDismissTag(entry.id)),
                ) {
                    Text("丢掉", style = MaterialTheme.typography.labelSmall)
                }
                TextButton(
                    onClick = onPromote,
                    modifier = Modifier.testTag(bufferPromoteTag(entry.id)),
                ) {
                    Text(
                        text = "存下",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}
