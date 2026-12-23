package dev.lumen.note.core.web

import org.jsoup.Jsoup
import org.jsoup.safety.Safelist

/**
 * 快照 HTML 组装（[[D-005]] §5.4）。
 *
 * 只做一件事：把抽取出来的正文 HTML 洗成「可以离线打开、打不开东西」的一页。
 *
 * 三条必须守住的东西：
 *
 * 1. **原始 HTML 不落盘**。只存 readability 的正文 + 我们自己包的外壳。
 *    省空间是次要的，主要是不把对方站点整页的脚本、表单、内联样式带进本地文件。
 * 2. **清洗用白名单**。`Safelist.relaxed()` 只放行一批结构标签，
 *    `script`/`style`/`iframe`/`form`/`object`/`embed` 本来就不在名单里；
 *    这里再显式 `removeTags` 一次，是为了「将来有人往 relaxed 里加标签」时不至于悄悄放行。
 * 3. **`on*` 属性与 `javascript:` 链接**：白名单机制天然挡掉——只有名单里的属性会被保留，
 *    而 `a[href]` 的协议被限定为 http/https/mailto/ftp。这不是靠正则清洗，靠的是 jsoup 的判定。
 *
 * **`<img>` 保留 URL 但不下载**（[[D-005]] §7.1）：快照离线打开时图会显示为破图，
 * 这是刻意的取舍——下载远程图片必然要引图片加载库，而那是另一整类内存与安全问题。
 */
object SnapshotBuilder {

    /**
     * 清洗后的正文标签白名单。
     *
     * 在 `relaxed()` 基础上不减标签：relaxed 已经排除了脚本与表单类，
     * 减掉表格会让技术类文章的快照直接散架。
     */
    private fun safelist(): Safelist = Safelist.relaxed()
        .removeTags("script", "style", "iframe", "form", "object", "embed", "link", "meta", "base")
        // `relaxed()` 默认把相对链接改写为绝对（preserveRelativeLinks=false 是默认值），
        // 这里显式再声明一次：快照是离线打开的，相对链接在 file:// 下必然指向不存在的路径。
        .preserveRelativeLinks(false)

    /**
     * 生成完整快照 HTML。
     *
     * [baseUri] 传原页面地址：清洗时 jsoup 用它把相对链接补成绝对地址。
     * [title] 只用于 `<title>`，会被转义，不参与正文清洗。
     */
    fun build(title: String, contentHtml: String, baseUri: String): String {
        val safeBody = Jsoup.clean(contentHtml, baseUri, safelist())
        return wrap(title = title, body = safeBody)
    }

    /**
     * 包最小外壳：`<meta charset>` + 一页内联 CSS。
     *
     * 样式全部内联而不是外链：快照要能单文件拷来拷去、离线能读，
     * 任何外部引用（哪怕是本地相对路径）都会在换目录后失效。
     *
     * 纸色底 + 衬线标题 + 42em 最大宽度，与 App 内正文观感保持一致（[[D-005]] §8.1）。
     */
    private fun wrap(title: String, body: String): String {
        val safeTitle = escapeHtml(title.ifBlank { "快照" })
        return buildString(body.length + 1024) {
            append("<!DOCTYPE html>\n")
            append("<html lang=\"zh-CN\"><head>")
            append("<meta charset=\"utf-8\">")
            append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
            append("<title>").append(safeTitle).append("</title>")
            append("<style>").append(CSS).append("</style>")
            append("</head><body>")
            append("<article>")
            append(body)
            append("</article>")
            append("</body></html>")
        }
    }

    /**
     * 转义只处理会让 `<title>` 提前闭合的三个字符。
     *
     * 不引 HTML 转义库：这里唯一的注入面就是标题文本，而标题不来自我们的代码。
     */
    private fun escapeHtml(raw: String): String = buildString(raw.length) {
        raw.forEach { ch ->
            when (ch) {
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '&' -> append("&amp;")
                else -> append(ch)
            }
        }
    }

    private val CSS = """
        :root { color-scheme: light; }
        body { margin: 0; padding: 20px 18px 48px; background: #F2EFEA; color: #33322F;
               font-family: -apple-system, "Noto Sans CJK SC", "PingFang SC", sans-serif;
               line-height: 1.7; font-size: 16px; }
        article { max-width: 42em; margin: 0 auto; }
        h1, h2, h3, h4, h5, h6 { font-family: Georgia, "Noto Serif CJK SC", "Songti SC", serif;
               line-height: 1.35; margin: 1.6em 0 0.6em; }
        h1 { font-size: 1.6em; }
        h2 { font-size: 1.35em; }
        h3 { font-size: 1.15em; }
        p, li, blockquote, td, th { margin: 0 0 0.9em; }
        a { color: #7E9184; text-decoration: underline; }
        img { max-width: 100%; height: auto; }
        pre { overflow-x: auto; padding: 12px; background: #FAF8F4; border-radius: 8px; }
        code { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 0.92em; }
        blockquote { margin-left: 0; padding-left: 14px; border-left: 3px solid #C9C3B9; color: #6B675F; }
        table { border-collapse: collapse; width: 100%; }
        td, th { border: 1px solid #C9C3B9; padding: 6px 8px; }
        hr { border: none; border-top: 1px solid #C9C3B9; margin: 2em 0; }
    """.trimIndent()
}
