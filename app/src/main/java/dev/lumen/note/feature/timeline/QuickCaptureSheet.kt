package dev.lumen.note.feature.timeline

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** 1.1.0：快速捕获输入框的 testTag（回归用例要往长文本里打字验高度上限）。 */
const val QUICK_CAPTURE_INPUT_TAG = "quick-capture-input"

/**
 * 快速捕获 sheet（[[D-005]] §8.4 屏幕 1 的 FAB）。
 *
 * 只有一个输入框，不提供「选类型」开关：类型由 UrlDetector 自动判定。
 * 让用户手动选类型，等于让用户为我们的判定规则负责——而他此刻只想把东西丢进来。
 *
 * 1.1.0 修「长文本把按钮顶出屏幕、存不下」：输入框**有上限**（[CAPTURE_INPUT_MIN]/[CAPTURE_INPUT_MAX]），
 * 超过后框内滚动而不是无限长高；底部再吃 [imePadding] 让软键盘顶起时按钮仍可点。
 * 这里不选用固定高度容器包住整张 sheet：系统字号放大时固定高度会把内容裁掉。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickCaptureSheet(
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // rememberSaveable：用户输入到一半转屏，内容不该丢。
    var text by rememberSaveable { mutableStateOf("") }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "丢进拾光",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(QUICK_CAPTURE_INPUT_TAG)
                    // 关键：有上下限，超长输入在框内滚动（原实现只有 min，文本越长 sheet 越高，
                    // 把「取消 / 存下」顶出屏幕——用户截图里就是存不下）。
                    .heightIn(min = CAPTURE_INPUT_MIN, max = CAPTURE_INPUT_MAX),
                placeholder = {
                    Text(
                        text = "一段文字，或一个 http(s) 链接",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                textStyle = MaterialTheme.typography.bodyLarge,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) { Text("取消") }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        onSubmit(text)
                        text = ""
                    },
                    enabled = text.isNotBlank(),
                ) { Text("存下") }
            }
        }
    }
}

/** 输入框的最小可见高度（约 4 行）与最大高度（约 7 行，超过后框内滚动）。 */
private val CAPTURE_INPUT_MIN = 120.dp
private val CAPTURE_INPUT_MAX = 200.dp
