package dev.lumen.note

import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dev.lumen.note.core.auth.CaptureCaller
import dev.lumen.note.core.capture.CaptureService
import dev.lumen.note.core.data.UserPrefs
import dev.lumen.note.ui.ShiguangNavHost
import dev.lumen.note.ui.theme.ShiguangTheme
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * 唯一的 Activity（[[D-005]] §2）。
 *
 * 两件事：挂 Compose 内容树，以及接系统分享（`ACTION_SEND` + `text/plain`）。
 *
 * 分享进来的内容**不单独开页面**：直接写库，然后用户看到的就是时光流里多了一条。
 * 给分享单独做一个确认页会打断「我正在别的应用里，只是顺手存一下」这个动作。
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            // 主题在这里读一次，而不是让每屏各读一次：
            // 它是全局偏好，散落到各屏会导致「设置里切了深色，退回列表还是浅色」。
            //
            // 容器理论上一定已初始化（`Application.onCreate` 先行），但 Robolectric 的用例
            // 有时直接 new Activity 而不走 Application，所以这里仍然给一个空偏好的兜底分支。
            val prefsFlow = ShiguangApp.containerOrNull(application)?.prefsStore?.flow
                ?: flowOf(UserPrefs())
            val prefs by prefsFlow.collectAsStateWithLifecycle(initialValue = UserPrefs())

            ShiguangTheme(mode = prefs.themeMode) {
                ShiguangNavHost()
            }
        }
        // 只有首次创建才处理：转屏重建时 savedInstanceState 非空，
        // 再处理一次会把同一条内容重复入库。
        if (savedInstanceState == null) handleShareIntent(intent)
    }

    /**
     * 应用已在前台时又收到一次分享，会走这里而不是 onCreate。
     * 需要 Manifest 里 `android:launchMode="singleTop"` 配合，否则系统会新建一个 Activity 实例。
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        if (intent.type?.startsWith("text/") != true) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (text.isEmpty()) return

        val container = ShiguangApp.containerOrNull(application) ?: run {
            Log.w(ShiguangApp.TAG, "容器未初始化，分享内容丢弃")
            return
        }

        // referrer 在多数系统上能拿到来源包名，拿不到就是 null，不影响主流程。
        val sourceApp = runCatching { referrer?.host }.getOrNull()

        lifecycleScope.launch {
            val result = container.captureService.submitText(text, sourceApp, caller = CaptureCaller.SHARE)
            Log.i(ShiguangApp.TAG, "分享入库结果=$result")
            if (result is CaptureService.Result.Failed) {
                // P2 还没有全局提示条；失败至少要在 logcat 里可查，不能被静默吞掉。
                Log.w(ShiguangApp.TAG, "分享入库失败：${result.reason}")
            }
        }
    }
}
