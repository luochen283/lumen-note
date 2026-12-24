package dev.lumen.note.ui.theme

import android.annotation.SuppressLint
import android.os.Build
import android.view.View
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.graphics.drawable.toDrawable

/**
 * P13：把「应用实际生效的深浅色」同步到窗口层（窗口底色 + 系统栏图标深浅）。
 *
 * 为什么只改 Compose 里的 `MaterialTheme` 不够：
 * - `enableEdgeToEdge()` 的默认 `SystemBarStyle.auto` 按**系统**深浅决定
 *   `isAppearanceLightStatusBars / isAppearanceLightNavigationBars`。设置里显式选
 *   浅/深（`ThemeMode.LIGHT/DARK`）时会与系统不一致：深色页面配深色图标（看不见），
 *   或浅色页面配白色图标。转屏/重建后 `onCreate` 再调一次 `enableEdgeToEdge()` 仍按系统。
 * - `themes.xml` 的 `windowBackground` 固定是浅色 `@color/paper`。深色主题下转屏/重建、
 *   窗口 resize 时，Compose 还没铺满的地方会露出浅色底——用户看到的「半边旧底色」。
 *
 * 这里在有效深浅变化时把窗口底色换成当前 `background`，并用
 * [WindowCompat.getInsetsController] 显式设置系统栏图标深浅；API 29+ 同时把
 * 导航栏对比度强制对齐到同一深浅，避免系统再叠一层与主题相反的 scrim；
 * Android 9 及以下只有**导航栏**在 `enableEdgeToEdge()` 默认下铺了半透明 scrim
 * （状态栏是透明的，不要动），按应用深浅重设它，否则图标会和 scrim 背景撞色。
 *
 * **边界**：这只影响已经创建的窗口。冷启动时系统在 `onCreate` 之前用主题资源画的
 * starting window 仍是 `themes.xml` 的浅色底；要消除它需要 `values-night` 或更早
 * 同步偏好（不在本次改动范围内）。
 */
@Composable
internal fun SyncWindowTheme(dark: Boolean, background: Color) {
    // LocalActivity 在预览/无 Activity 的宿主里可能为 null；拿不到窗口就什么也不做。
    val window = LocalActivity.current?.window
    val view = LocalView.current
    DisposableEffect(window, view, dark, background) {
        if (window != null) {
            applyWindowTheme(window, view, dark, background)
        }
        onDispose { }
    }
}

/**
 * 窗口层同步的纯 Android 部分：Compose 侧（[SyncWindowTheme]）与
 * `MainActivity.onCreate` 首帧前调用共用。独立出来也方便 Robolectric 直接断言窗口属性。
 */
internal fun applyWindowTheme(window: Window, view: View, dark: Boolean, background: Color) {
    applyWindowBackground(window, background)

    val controller = WindowCompat.getInsetsController(window, view)
    // 深色主题用浅色图标（isAppearanceLight* = false），浅色主题反之。
    controller.isAppearanceLightStatusBars = !dark
    controller.isAppearanceLightNavigationBars = !dark

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        // enableEdgeToEdge 默认给 auto 样式设置的是 true；显式深色时应与 SystemBarStyle.dark
        // 一致，不让系统再给透明的导航栏叠一层对比度 scrim。
        window.isNavigationBarContrastEnforced = !dark
    } else {
        // Android 9 及以下：enableEdgeToEdge 默认只给**导航栏**铺半透明 scrim（状态栏是
        // 透明的）。这里按**应用**深浅重设导航栏 scrim，否则显式主题与系统相反时图标会
        // 和 scrim 背景撞色。**不要改 statusBarColor**——它默认透明，改了会破坏 edge-to-edge。
        applyLegacyNavBarScrim(window, dark)
    }
}

/**
 * Android 9 及以下的导航栏 scrim。色值沿用 `enableEdgeToEdge()` 的默认
 * `DefaultLightScrim` / `DefaultDarkScrim`（库把它们标成 VisibleForTesting，故本地声明）。
 */
@Suppress("DEPRECATION")
@SuppressLint("Deprecated")
private fun applyLegacyNavBarScrim(window: Window, dark: Boolean) {
    window.navigationBarColor = if (dark) 0x801B1B1B.toInt() else 0xE6FFFFFF.toInt()
}

/** 只换窗口底色，不碰系统栏控制器；`onCreate` 首帧前可安全调用。 */
internal fun applyWindowBackground(window: Window, background: Color) {
    window.setBackgroundDrawable(background.toArgb().toDrawable())
}
