package dev.lumen.note.core.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import dev.lumen.note.ui.theme.ShiguangFonts

/**
 * Markdown 渲染胶水（[[D-005]] §8.6）。
 *
 * 为什么用 `com.mikepenz:multiplatform-markdown-renderer-m3` 而不是 Markwon：
 * Markwon 基于 `TextView` + `Spannable`，在 Compose 里要 `AndroidView` 包一层，
 * 颜色与字体得手工桥接成 Span，滚动与选中体验都差。这个库直接产出 Composable，
 * 能吃到 `MaterialTheme` 的字体与色板——这正是「莫兰迪配色 + 衬线标题」需要的。
 *
 * 依赖树里**没有** coil（已用 `:app:dependencies` 核对过），所以不存在
 * 「渲染一段 markdown 就偷偷下载远程图片」的风险；本项目不加载任何远程图片（§7.1）。
 */
object MarkdownLimits {
    /**
     * 渲染上限 200k 字符（[[D-005]] §7.1）。
     *
     * 超长文本一次塞进排版引擎会同时吃掉内存与布局时间；截断后必须**告诉用户被截断了**，
     * 静默截断会让人以为原文就这么多。
     */
    const val MAX_RENDER_CHARS = 200_000
}

@Composable
fun ShiguangMarkdown(markdown: String, modifier: Modifier = Modifier) {
    val tooLong = markdown.length > MarkdownLimits.MAX_RENDER_CHARS
    val content = if (tooLong) markdown.take(MarkdownLimits.MAX_RENDER_CHARS) else markdown

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Markdown(
            content = content,
            colors = markdownColor(),
            // 1.1.0：库默认把 h1/h2/h5/h6 映射到 MaterialTheme.typography 的
            // displayLarge/displayMedium/headlineSmall/titleLarge；主题没定义时这些是
            // Material3 的系统无衬线（截图里「更大号的字体没有适配」）。
            // 现在六个标题级别全部显式指定为打包的 LXGW WenKai 楷体（ShiguangFonts.Display）
            // 并收进正文比例，不再依赖主题恰好定义了哪些 style。
            typography = markdownTypography(
                h1 = markdownHeading(30, 44),
                h2 = markdownHeading(26, 38),
                h3 = markdownHeading(23, 34),
                h4 = markdownHeading(20, 30),
                h5 = markdownHeading(18, 27),
                h6 = markdownHeading(16, 24),
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        if (tooLong) {
            Text(
                text = "内容过长，已截断预览（共 ${markdown.length} 字）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Markdown 标题的统一字阶：打包 LXGW WenKai 楷体、正常字重、与正文成比例的六档。 */
@Composable
private fun markdownHeading(sizeSp: Int, lineHeightSp: Int): TextStyle =
    MaterialTheme.typography.displaySmall.copy(
        fontFamily = ShiguangFonts.Display,
        fontWeight = FontWeight.Normal,
        fontSize = sizeSp.sp,
        lineHeight = lineHeightSp.sp,
    )
