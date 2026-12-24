package dev.lumen.note.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import dev.lumen.note.core.data.ThemeMode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 拾光色板（莫兰迪，固定）。
 *
 * 所有颜色都是低饱和度的灰调，取自设计口径 §8.1。
 * 刻意不接 Material You 动态取色：用户要的是「固定的朴素气质」，
 * 动态色会让界面随壁纸漂移，与需求直接冲突。
 */
object ShiguangColors {
    val Paper = Color(0xFFF2EFEA)
    val Surface = Color(0xFFFAF8F4)
    val OnSurface = Color(0xFF33322F)
    val OnSurfaceVariant = Color(0xFF6B6862)
    val Sage = Color(0xFF7E9184)
    val Taupe = Color(0xFFA79C8E)
    val Mist = Color(0xFF8D9AA5)
    val Clay = Color(0xFFB07D76)
    val Outline = Color(0xFFC9C3B9)
    val OutlineVariant = Color(0xFFE0DBD2)

    /** 1.1.0：菜单小黑白板的板色与粉笔字色（浅/深主题共用：黑板就该是暗的、字就该是粉笔白）。 */
    val Blackbord = Color(0xFF2F3532)
    val Chalk = Color(0xFFEFE9DC)

    /** 盒子 8 色。分类新建时按序取，用完循环。 */
    val BoxPalette = listOf(
        Color(0xFF93A08F),
        Color(0xFFB79B8D),
        Color(0xFF9AA7B0),
        Color(0xFFC4B79A),
        Color(0xFFBFA0A3),
        Color(0xFF8E8F96),
        Color(0xFF97A99B),
        Color(0xFFB4A6A0),
    )
}

private val LightColors = lightColorScheme(
    primary = ShiguangColors.Sage,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDDE4DD),
    onPrimaryContainer = Color(0xFF2C3630),
    secondary = ShiguangColors.Taupe,
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEAE3D9),
    onSecondaryContainer = Color(0xFF3A342D),
    tertiary = ShiguangColors.Mist,
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFDDE2E7),
    onTertiaryContainer = Color(0xFF2E353B),
    error = ShiguangColors.Clay,
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF2E1DE),
    onErrorContainer = Color(0xFF432B27),
    background = ShiguangColors.Paper,
    onBackground = ShiguangColors.OnSurface,
    surface = ShiguangColors.Surface,
    onSurface = ShiguangColors.OnSurface,
    surfaceVariant = Color(0xFFEDE9E2),
    onSurfaceVariant = ShiguangColors.OnSurfaceVariant,
    outline = ShiguangColors.Outline,
    outlineVariant = ShiguangColors.OutlineVariant,
)

/**
 * 深色色板（[[D-005]] §8.1）。
 *
 * 不是浅色简单取反：莫兰迪的低饱和在深色底上会显得发灰发脏，所以每个色相都
 * 提亮、降饱和了一档，让「朴素」在深色下也成立。
 */
private val DarkColors = darkColorScheme(
    primary = Color(0xFFA3B5A6),
    onPrimary = Color(0xFF23302A),
    primaryContainer = Color(0xFF3B4A41),
    onPrimaryContainer = Color(0xFFD7E3DA),
    secondary = Color(0xFFB7AB9C),
    onSecondary = Color(0xFF322C25),
    secondaryContainer = Color(0xFF443C33),
    onSecondaryContainer = Color(0xFFE5DCD1),
    tertiary = Color(0xFF9FACB7),
    onTertiary = Color(0xFF262E34),
    tertiaryContainer = Color(0xFF3A434B),
    onTertiaryContainer = Color(0xFFDCE2E8),
    error = Color(0xFFC89A92),
    onError = Color(0xFF3A2320),
    errorContainer = Color(0xFF50322E),
    onErrorContainer = Color(0xFFF0DAD5),
    background = Color(0xFF1F1F1D),
    onBackground = Color(0xFFE6E2DA),
    surface = Color(0xFF2A2A27),
    onSurface = Color(0xFFE6E2DA),
    surfaceVariant = Color(0xFF353431),
    onSurfaceVariant = Color(0xFFB4AFA6),
    outline = Color(0xFF6E6A63),
    outlineVariant = Color(0xFF45433E),
)

/**
 * 字体：标题用打包的 LXGW WenKai（复古楷体，SIL OFL 1.1），正文用系统无衬线。
 *
 * 标题族来自 [ShiguangFonts.Display]：`res/font/lxgw_wenkai_tc_regular.ttf`
 * （授权全文随工程放在 `assets/fonts/ofl-lxgw-wenkai-tc.txt`）。此前标题用
 * FontFamily.Serif 走系统衬线，真机型上回落成系统无衬线甚至缺字，门牌黑板字尤其
 * 明显（用户真机反馈「字体没有正常显示，尤其是门的字体」），所以改为打包字。
 * 简体覆盖已核字体 cmap：GB2312 一级 3755 字、二级 3008 字全部有字形。
 *
 * 单字重文件（Regular，OS/2 weight=400）：九个标题样式全部用 FontWeight.Normal，
 * 不请求 Medium——字体族里只有一档，请求 Medium 会让排版器找不到字重或合成假粗体。
 * 用户要的是「先看到字体正常显示」，字重让位。正文与标签保留系统无衬线
 * FontFamily.SansSerif（不打包第二套字，控制体积）。
 */
private val TitleFont = ShiguangFonts.Display
private val Sans = FontFamily.SansSerif

/**
 * 完整字阶（1.1.0）。
 *
 * 1.0.0 只定义了 6 个用到的 style，其余全落在 Material3 默认值上——那些默认值既不是
 * 我们的标题字，也不是我们的字号。Markdown 渲染器把 `displayLarge` 用作 h1、
 * `displayMedium` 用作 h2、`headlineSmall` 用作 h5、`titleLarge` 用作 h6，
 * 于是「更大号的标题」全是系统无衬线（用户截图指出的那一条）。
 * 现在把 15 个 Material style 全部显式定义：标题一律用打包 LXGW WenKai 楷体（单字重，
 * 一律 Normal），正文与标签一律无衬线。
 */
private val ShiguangTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = TitleFont,
        fontWeight = FontWeight.Normal,
        fontSize = 36.sp,
        lineHeight = 50.sp,
        letterSpacing = 0.2.sp,
    ),
    displayMedium = TextStyle(
        fontFamily = TitleFont,
        fontWeight = FontWeight.Normal,
        fontSize = 32.sp,
        lineHeight = 46.sp,
        letterSpacing = 0.2.sp,
    ),
    displaySmall = TextStyle(
        fontFamily = TitleFont,
        fontWeight = FontWeight.Normal,
        fontSize = 28.sp,
        lineHeight = 42.sp,
        letterSpacing = 0.2.sp,
    ),
    headlineLarge = TextStyle(
        fontFamily = TitleFont,
        fontWeight = FontWeight.Normal,
        fontSize = 26.sp,
        lineHeight = 38.sp,
        letterSpacing = 0.2.sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = TitleFont,
        fontWeight = FontWeight.Normal,
        fontSize = 22.sp,
        lineHeight = 33.sp,
        letterSpacing = 0.2.sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = TitleFont,
        fontWeight = FontWeight.Normal,
        fontSize = 20.sp,
        lineHeight = 30.sp,
        letterSpacing = 0.2.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = TitleFont,
        fontWeight = FontWeight.Normal,
        fontSize = 19.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.2.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = TitleFont,
        fontWeight = FontWeight.Normal,
        fontSize = 17.sp,
        lineHeight = 26.sp,
        letterSpacing = 0.2.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = TitleFont,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.2.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = Sans,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.2.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = Sans,
        fontSize = 14.sp,
        lineHeight = 21.sp,
        letterSpacing = 0.2.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = Sans,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.2.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = Sans,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.2.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = Sans,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.2.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = Sans,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.2.sp,
    ),
)

/** 圆角 16dp、细边、无阴影（设计口径 §8.3）。 */
private val ShiguangShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

/**
 * P13：把设置里的 [ThemeMode] 与系统深浅折成最终 dark。抽成纯函数，方便单测。
 *
 * 只有 [ThemeMode.SYSTEM] 才看系统；显式 LIGHT/DARK 与系统无关。
 */
internal fun resolveDarkTheme(mode: ThemeMode, systemInDarkTheme: Boolean): Boolean =
    when (mode) {
        ThemeMode.SYSTEM -> systemInDarkTheme
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

/**
 * P13：当前有效深浅对应的页面底色。窗口底色（`SyncWindowTheme` / 首帧前）与 Compose 的
 * `colorScheme.background` 共用同一份来源，避免两套颜色各写一份后漂移。
 */
internal fun shiguangBackgroundColor(dark: Boolean): Color =
    if (dark) DarkColors.background else LightColors.background

/**
 * 主题入口（[[D-005]] §8.1）。
 *
 * [mode] 由设置页写入 DataStore，`MainActivity` 读出来后传进来：
 * 主题是「全局且需要立刻生效」的偏好，不适合在每屏各自读一次。
 *
 * **不跟随系统深色以外的任何动态条件**（时间、电量、壁纸）：用户要的是固定的朴素气质。
 * `SYSTEM` 只在系统层面切换深浅，颜色本身仍来自这里的固定色板。
 *
 * P13：窗口底色与系统栏图标深浅也在 [SyncWindowTheme] 里跟随**应用**实际深浅，
 * 而不是 `enableEdgeToEdge()` 默认跟随的系统深浅。
 */
@Composable
fun ShiguangTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    // 只有 SYSTEM 才读系统深浅的 CompositionLocal：显式 LIGHT/DARK 不应因系统切换而重组。
    val systemDark = if (mode == ThemeMode.SYSTEM) isSystemInDarkTheme() else false
    val dark = resolveDarkTheme(mode, systemDark)
    val colorScheme = if (dark) DarkColors else LightColors

    // P13：窗口底色 + 系统栏图标跟随应用主题；放这里而不是 MainActivity，
    // 是为了让「实际 dark」只有 ShiguangTheme 一处判定。
    SyncWindowTheme(dark = dark, background = colorScheme.background)

    MaterialTheme(
        colorScheme = colorScheme,
        typography = ShiguangTypography,
        shapes = ShiguangShapes,
        content = content,
    )
}
