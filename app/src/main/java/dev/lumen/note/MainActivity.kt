package dev.lumen.note

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dev.lumen.note.core.auth.CaptureCaller
import dev.lumen.note.core.capture.CaptureService
import dev.lumen.note.core.data.ThemeMode
import dev.lumen.note.core.data.UserPrefs
import dev.lumen.note.ui.ShiguangNavHost
import dev.lumen.note.ui.theme.ShiguangTheme
import dev.lumen.note.ui.theme.applyWindowBackground
import dev.lumen.note.ui.theme.resolveDarkTheme
import dev.lumen.note.ui.theme.shiguangBackgroundColor
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * 唯一的 Activity（[[D-005]] §2）。
 *
 * 职责：挂 Compose 内容树，接系统分享（`ACTION_SEND` + `text/plain`）与划词菜单
 * （`ACTION_PROCESS_TEXT`，系统选中文字后「丢进拾光」），以及在回到前台时读一次剪贴板进缓冲区。
 *
 * 分享进来的内容**不单独开页面**：直接写库，然后用户看到的就是时光流里多了一条。
 * 给分享单独做一个确认页会打断「我正在别的应用里，只是顺手存一下」这个动作。
 *
 * 1.1.0 剪贴板读取的边界（[[D-005]] §16.1）：Android 10+ 只有前台有焦点时才读得到，
 * Android 12+ 每读一次系统会弹提示。所以**每次回到前台只读一次**——在 [onResume] 置位、
 * [onWindowFocusChanged] 拿到焦点时消费；不做轮询。读到的内容先进缓冲区（不直接入库），
 * 疑似敏感内容在闸门处丢弃。
 */
class MainActivity : ComponentActivity() {

    /** 本次前台会话是否还没读过剪贴板（[onResume] 置 true，读一次后置 false）。 */
    private var clipboardWanted = false

    /**
     * P13：本 Activity 实例最近一次生效的主题模式。转屏/重建时存进 savedInstanceState，
     * 下一次 `onCreate` 用它作为 DataStore 首帧的初值——否则会先按 SYSTEM 画错一帧再跳回来
     * （用户反馈的「疑似没转过来」）。DataStore 仍是唯一事实源，这里只缓存最近一次值。
     */
    private var lastThemeMode: ThemeMode = ThemeMode.SYSTEM

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // P13：转屏/进程重建时先恢复上次模式，避免 DataStore 首次发射前按 SYSTEM 画错主题；
        // 同时把新窗口的底色先换成对应主题，深色下转屏不至于先露出 themes.xml 的浅色底。
        lastThemeMode = ThemeMode.fromDb(savedInstanceState?.getString(STATE_LAST_THEME_MODE))
        applyInitialWindowBackground()

        setContent {
            // 主题在这里读一次，而不是让每屏各读一次：
            // 它是全局偏好，散落到各屏会导致「设置里切了深色，退回列表还是浅色」。
            //
            // 容器理论上一定已初始化（`Application.onCreate` 先行），但 Robolectric 的用例
            // 有时直接 new Activity 而不走 Application，所以这里仍然给一个空偏好的兜底分支。
            val prefsFlow = ShiguangApp.containerOrNull(application)?.prefsStore?.flow
                ?: flowOf(UserPrefs())
            val prefs by prefsFlow.collectAsStateWithLifecycle(
                initialValue = UserPrefs(themeMode = lastThemeMode),
            )
            // P13：把最新模式留在字段里供下一次转屏恢复；不改变 DataStore 的单一事实源。
            // 用 SideEffect 而不是往 flow 上套 onEach：后者每次重组都会生成新的 Flow 实例，
            // 可能让 collectAsStateWithLifecycle 重启收集（P13 正是在修重组/刷新问题）。
            SideEffect { lastThemeMode = prefs.themeMode }

            ShiguangTheme(mode = prefs.themeMode) {
                ShiguangNavHost()
            }
        }
        // 只有首次创建才处理：转屏重建时 savedInstanceState 非空，
        // 再处理一次会把同一条内容重复入库。
        if (savedInstanceState == null) handleIncomingIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_LAST_THEME_MODE, lastThemeMode.name)
    }

    /**
     * P13：首帧前先按「上次模式 + 当前系统深浅」摆好窗口底色。
     *
     * 只改窗口底色，不碰系统栏控制器：`WindowCompat.getInsetsController` 在 API 35 上
     * 依赖已经挂到窗口的 insets controller，`onCreate` 阶段过早调用有崩溃风险；系统栏
     * 图标由 Compose 里的 [dev.lumen.note.ui.theme.SyncWindowTheme] 等窗口就绪后再设。
     */
    private fun applyInitialWindowBackground() {
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val dark = resolveDarkTheme(lastThemeMode, systemDark)
        applyWindowBackground(window, shiguangBackgroundColor(dark))
    }

    /**
     * 应用已在前台时又收到一次分享，会走这里而不是 onCreate。
     * 需要 Manifest 里 `android:launchMode="singleTop"` 配合，否则系统会新建一个 Activity 实例。
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
        // 已经在前台收新意图时不会重走 onResume：这里补一次剪贴板读取（仅当已有焦点）。
        captureClipboardIfFocused()
    }

    override fun onResume() {
        super.onResume()
        // 每次回到前台只读一次剪贴板：平台读一次有一次的代价（Android 12+ 会弹提示）。
        clipboardWanted = true
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) captureClipboardIfFocused()
    }

    private fun captureClipboardIfFocused() {
        if (!clipboardWanted || !hasWindowFocus()) return
        clipboardWanted = false
        val container = ShiguangApp.containerOrNull(application) ?: return
        lifecycleScope.launch {
            val result = container.clipboardGrate.captureClipboard()
            // 只记结果，不记剪贴板内容（隐私约束 [[D-005]] §9）。
            Log.i(ShiguangApp.TAG, "剪贴板进缓冲区结果=$result")
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_SEND -> handleSharedText(intent)
            Intent.ACTION_PROCESS_TEXT -> handleSelectedText(intent)
        }
    }

    private fun handleSharedText(intent: Intent) {
        if (intent.type?.startsWith("text/") != true) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (text.isEmpty()) return

        val container = ShiguangApp.containerOrNull(application) ?: run {
            Log.w(ShiguangApp.TAG, "容器未初始化，分享内容丢弃")
            return
        }

        // referrer 在多数系统上能拿到来源包名，拿不到就是 null，不影响主流程。
        val sourceApp = sourceAppOf()

        lifecycleScope.launch {
            val result = container.captureService.submitText(text, sourceApp, caller = CaptureCaller.SHARE)
            Log.i(ShiguangApp.TAG, "分享入库结果=$result")
            if (result is CaptureService.Result.Failed) {
                // P2 还没有全局提示条；失败至少要在 logcat 里可查，不能被静默吞掉。
                Log.w(ShiguangApp.TAG, "分享入库失败：${result.reason}")
            }
        }
    }

    /**
     * 1.1.0：划词菜单「丢进拾光」。
     *
     * 与分享共用 [CaptureService] 的唯一写入口，只是调用方身份换成 [CaptureCaller.SELECTION]。
     * 这里不把文字写回选区（没有替换语义）：用户要的是「存一下」，不是「改一下原文」。
     */
    private fun handleSelectedText(intent: Intent) {
        val text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        val container = ShiguangApp.containerOrNull(application) ?: run {
            Log.w(ShiguangApp.TAG, "容器未初始化，划词内容丢弃")
            return
        }
        lifecycleScope.launch {
            val result = container.captureService.submitText(text, null, caller = CaptureCaller.SELECTION)
            Log.i(ShiguangApp.TAG, "划词入库结果=$result")
            if (result is CaptureService.Result.Failed) {
                Log.w(ShiguangApp.TAG, "划词入库失败：${result.reason}")
            }
        }
    }

    private fun sourceAppOf(): String? = runCatching { referrer?.host }.getOrNull()

    private companion object {
        /** P13：savedInstanceState 里保存「上次生效的主题模式」，只用于首帧初值。 */
        const val STATE_LAST_THEME_MODE = "shiguang.lastThemeMode"
    }
}
