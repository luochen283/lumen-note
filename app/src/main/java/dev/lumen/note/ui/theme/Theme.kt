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
 * 字体：标题用衬线，正文用系统无衬线。
 *
 * FontFamily.Serif 在 Android 上映射到设备自带的 Noto Serif（中文为 Noto Serif CJK），
 * 不打包字体文件，缺字自动回落（否决打包整套中文宋体的理由见设计口径 §8.2）。
 * 注意：设计口径 §8.2 提到的拉丁字面 Literata（放 res/font）**没有落地**——没有字体文件，
 * 标题的拉丁字母同样走系统衬线。不要在文档里把它写成已有。P5 已定稿这一点。
 */
private val Serif = FontFamily.Serif
private val Sans = FontFamily.SansSerif

/**
 * 完整字阶（1.1.0）。
 *
 * 1.0.0 只定义了 6 个用到的 style，其余全落在 Material3 默认值上——那些默认值既不是
 * 我们的衬线标题，也不是我们的字号。Markdown 渲染器把 `displayLarge` 用作 h1、
 * `displayMedium` 用作 h2、`headlineSmall` 用作 h5、`titleLarge` 用作 h6，
 * 于是「更大号的标题」全是系统无衬线（用户截图指出的那一条）。
 * 现在把 15 个 Material style 全部显式定义：标题一律衬线、正文与标签一律无衬线。
 */
private val ShiguangTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = Serif,
        fontWeight = FontWeight.Normal,
        fontSize = 36.sp,
        lineHeight = 50.sp,
        letterSpacing = 0.2.sp,
    ),
    displayMedium = TextStyle(
        fontFamily = Serif,
        fontWeight = FontWeight.Normal,
        fontSize = 32.sp,
        lineHeight = 46.sp,
        letterSpacing = 0.2.sp,
    ),
    displaySmall = TextStyle(
        fontFamily = Serif,
        fontWeight = FontWeight.Normal,
        fontSize = 28.sp,
        lineHeight = 42.sp,
        letterSpacing = 0.2.sp,
    ),
    headlineLarge = TextStyle(
        fontFamily = Serif,
        fontWeight = FontWeight.Normal,
        fontSize = 26.sp,
        lineHeight = 38.sp,
        letterSpacing = 0.2.sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = Serif,
        fontWeight = FontWeight.Medium,
        fontSize = 22.sp,
        lineHeight = 33.sp,
        letterSpacing = 0.2.sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = Serif,
        fontWeight = FontWeight.Medium,
        fontSize = 20.sp,
        lineHeight = 30.sp,
        letterSpacing = 0.2.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = Serif,
        fontWeight = FontWeight.Medium,
        fontSize = 19.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.2.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = Serif,
        fontWeight = FontWeight.Medium,
        fontSize = 17.sp,
        lineHeight = 26.sp,
        letterSpacing = 0.2.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = Serif,
        fontWeight = FontWeight.Medium,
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
 * 主题入口（[[D-005]] §8.1）。
 *
 * [mode] 由设置页写入 DataStore，`MainActivity` 读出来后传进来：
 * 主题是「全局且需要立刻生效」的偏好，不适合在每屏各自读一次。
 *
 * **不跟随系统深色以外的任何动态条件**（时间、电量、壁纸）：用户要的是固定的朴素气质。
 * `SYSTEM` 只在系统层面切换深浅，颜色本身仍来自这里的固定色板。
 */
@Composable
fun ShiguangTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = ShiguangTypography,
        shapes = ShiguangShapes,
        content = content,
    )
}
