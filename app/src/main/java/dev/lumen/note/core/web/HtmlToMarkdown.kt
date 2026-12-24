package dev.lumen.note.core.web

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/**
 * 正文 HTML → Markdown（1.1.0）。
 *
 * 快照从 HTML 改成 Markdown 后（用户：「快照改成 markdown 即可，因为本来你也抓不到什么图片东西，
 * 都是在用 js 渲染」），两条抓取路径共用这一份转换：
 * - 本地兜底路径：readability 抽出的 `contentHtml` 转 Markdown 落盘；
 * - Jina 路径：Jina 直接给 Markdown，不经过这里。
 *
 * 安全边界与 [SnapshotBuilder] 对齐，转换本身就是白名单：
 * - `script/style/iframe/form/object/embed/noscript/svg` 等整棵跳过，不进快照；
 * - 链接只保留 http/https/mailto/ftp（相对地址按 [baseUri] 补全），其余（`javascript:`、`data:`）
 *   只留文字。Markdown 里没有「属性」可挂事件，`on*` 天然消失；
 * - 图片不下载也不写外链，只保留 `alt` 文本——快照要离线可读，且不引第二套网络加载。
 *
 * 纯函数：只依赖传入字符串，不碰磁盘与网络，能直接在 JVM 单测里跑。
 */
object HtmlToMarkdown {

    private val WHITESPACE = Regex("[ \\t\\n\\r\\f\\u00A0]+")
    private val MULTI_BLANK = Regex("\\n{3,}")

    private val BLOCK_TAGS = setOf(
        "address", "article", "aside", "blockquote", "dd", "details", "div", "dl", "dt",
        "figcaption", "figure", "footer", "h1", "h2", "h3", "h4", "h5", "h6", "header",
        "hr", "li", "main", "ol", "p", "pre", "section", "summary", "table", "ul",
    )

    private val SKIP_TAGS = setOf(
        "audio", "base", "button", "canvas", "embed", "form", "head", "iframe", "input",
        "link", "meta", "noscript", "object", "script", "select", "style", "svg",
        "template", "textarea", "video",
    )

    fun convert(contentHtml: String, baseUri: String = ""): String {
        if (contentHtml.isBlank()) return ""
        val document = Jsoup.parse(contentHtml, baseUri)
        val body = document.body() ?: return ""
        val markdown = blocks(body)
        return MULTI_BLANK.replace(markdown, "\n\n").trim()
    }

    /** 容器内容：块级元素单独成段，行内元素拼成一段。 */
    private fun blocks(element: Element): String {
        val out = StringBuilder()
        val inline = StringBuilder()
        val flush = {
            val text = inline.toString().trim()
            if (text.isNotEmpty()) out.append(text).append("\n\n")
            inline.setLength(0)
        }
        for (node in element.childNodes()) {
            if (node is TextNode) {
                inline.append(collapse(node.text()))
            } else if (node is Element) {
                val tag = node.tagName().lowercase()
                if (tag in SKIP_TAGS) continue
                if (tag in BLOCK_TAGS) {
                    flush()
                    out.append(block(node, tag))
                } else {
                    inline.append(inlineOf(node, tag))
                }
            }
        }
        flush()
        return out.toString()
    }

    private fun block(element: Element, tag: String): String {
        if (tag == "hr") return "---\n\n"
        if (tag == "pre") {
            val code = element.wholeText().trim('\n')
            if (code.isBlank()) return ""
            val fence = if (code.contains("```")) "````" else "```"
            return "$fence\n$code\n$fence\n\n"
        }
        if (tag == "ul" || tag == "ol") return listBlock(element, ordered = tag == "ol")
        if (tag == "li") {
            val content = blocks(element).trim()
            return if (content.isEmpty()) "" else "- $content\n\n"
        }
        if (tag == "dt") {
            val content = inlineChildren(element).trim()
            return if (content.isEmpty()) "" else "**$content**\n\n"
        }
        if (tag == "table") return tableBlock(element)
        if (tag == "blockquote") {
            val inner = blocks(element).trim()
            if (inner.isEmpty()) return ""
            val quoted = inner.split("\n").joinToString("\n") { line ->
                if (line.isBlank()) ">" else "> $line"
            }
            return quoted + "\n\n"
        }
        if (tag.length == 2 && tag[0] == 'h' && tag[1] in '1'..'6') {
            val content = inlineChildren(element).trim()
            if (content.isEmpty()) return ""
            val level = tag[1] - '0'
            return "#".repeat(level) + " " + content + "\n\n"
        }
        val content = blocks(element).trim()
        return if (content.isEmpty()) "" else content + "\n\n"
    }

    private fun listBlock(element: Element, ordered: Boolean): String {
        val out = StringBuilder()
        var index = 1
        if (ordered) {
            val start = runCatching { element.attr("start").trim().toInt() }.getOrNull()
            if (start != null) index = start
        }
        for (child in element.children()) {
            val tag = child.tagName().lowercase()
            if (tag == "li") {
                val marker = if (ordered) "$index. " else "- "
                val content = blocks(child).trim()
                if (content.isNotEmpty()) {
                    val lines = content.split("\n")
                    out.append(marker).append(lines[0]).append("\n")
                    for (i in 1 until lines.size) {
                        out.append(if (lines[i].isBlank()) "\n" else "  " + lines[i] + "\n")
                    }
                }
                index += 1
            } else {
                val content = blocks(child).trim()
                if (content.isNotEmpty()) out.append(content).append("\n")
            }
        }
        out.append("\n")
        return out.toString()
    }

    private fun tableBlock(element: Element): String {
        val rows = element.select("tr")
        if (rows.isEmpty()) return blocks(element)
        val out = StringBuilder()
        var headerDone = false
        for (row in rows) {
            val cells = row.children().filter {
                val tag = it.tagName().lowercase()
                tag == "td" || tag == "th"
            }
            if (cells.isEmpty()) continue
            val texts = cells.map { cell ->
                inlineChildren(cell).trim().replace("|", "\\|").replace("\n", " ")
            }
            out.append("| ").append(texts.joinToString(" | ")).append(" |\n")
            if (!headerDone) {
                out.append("| ").append(cells.joinToString(" | ") { "---" }).append(" |\n")
                headerDone = true
            }
        }
        if (out.isEmpty()) return blocks(element)
        out.append("\n")
        return out.toString()
    }

    private fun inlineChildren(element: Element): String {
        val out = StringBuilder()
        for (node in element.childNodes()) {
            if (node is TextNode) {
                out.append(collapse(node.text()))
            } else if (node is Element) {
                val tag = node.tagName().lowercase()
                if (tag in SKIP_TAGS) continue
                out.append(inlineOf(node, tag))
            }
        }
        return out.toString()
    }

    private fun inlineOf(element: Element, tag: String): String {
        if (tag in SKIP_TAGS) return ""
        return when (tag) {
            "br" -> "\n"
            "img" -> element.attr("alt").trim()
            "a" -> linkOf(element)
            "code", "kbd", "samp", "tt" -> codeSpan(element.text())
            "strong", "b" -> emphasis("**", inlineChildren(element))
            "em", "i" -> emphasis("*", inlineChildren(element))
            "del", "s", "strike" -> emphasis("~~", inlineChildren(element))
            else -> inlineChildren(element)
        }
    }

    private fun linkOf(element: Element): String {
        val text = inlineChildren(element).trim().ifEmpty {
            val raw = element.attr("href").trim()
            raw.ifEmpty { "链接" }
        }
        val rawHref = element.attr("href").trim()
        if (rawHref.isEmpty()) return text
        val resolved = element.absUrl("href").ifBlank { rawHref }
        if (!isSafeLink(resolved)) return text
        return "[$text](${resolved.replace(")", "%29")})"
    }

    private fun isSafeLink(url: String): Boolean {
        val lower = url.lowercase()
        return lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("mailto:") ||
            lower.startsWith("ftp://")
    }

    private fun emphasis(marker: String, inner: String): String {
        val content = inner.trim()
        return if (content.isEmpty()) "" else marker + content + marker
    }

    private fun codeSpan(text: String): String {
        val clean = text.trim()
        if (clean.isEmpty()) return ""
        return if (clean.contains("`")) "`` $clean ``" else "`$clean`"
    }

    private fun collapse(text: String): String = WHITESPACE.replace(text, " ")
}
