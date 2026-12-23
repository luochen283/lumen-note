package dev.lumen.note.core.rss

import dev.lumen.note.core.web.Extracted
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser

/** RSS / Atom 的一条（P7；P9 加 publishedAt 与解析结果的 [ParsedFeed]）。 */
data class RssEntry(
    val title: String,
    val link: String,
    val summary: String,
    val publishedAt: Long? = null,
)

/** 一份订阅源解析后的形状（P9）：信源标题 + 按原文顺序的条目（第 0 条 = 最新）。 */
data class ParsedFeed(
    val title: String,
    val entries: List<RssEntry>,
)

/**
 * RSS / Atom 解析（P7，纯函数）。
 *
 * 为什么手写而不是引第三方解析库：订阅源格式就两种（RSS 2.0 的 `<item>`、Atom 的 `<entry>`），
 * 真正要读的只有 title / link / summary 三个字段。引一个库会多一条依赖、多一个漏洞面，
 * 而 `org.jsoup` 已经在依赖里（Extractor 在用）。
 *
 * **只解析，不联网**：能不能抓到此地由 `PageFetcher` 决定；这个文件是纯函数，JVM 单测直接跑。
 */
object RssParser {

    /** 看一份 document 像不像订阅源（根是 `<rss>` / `<feed>`，或有 `<channel>`）。 */
    fun looksLikeFeed(document: Document): Boolean =
        document.selectFirst("rss, feed, channel") != null

    /**
     * P9：把一份 document 解析成「信源标题 + 条目列表」。
     *
     * 不像订阅源返回 null——调用方据此回落到普通正文抽取。
     * 条目顺序保持 feed 原文顺序（多数 feed 新→旧；「最新」= 第 0 条）——
     * 不按时间重排：很多 feed 不写日期，重排会把没有日期的条目全丢到最后。
     */
    fun parseFeed(document: Document): ParsedFeed? {
        if (!looksLikeFeed(document)) return null

        val nodes: List<Element> = document.select("item").ifEmpty { document.select("entry") }
        if (nodes.isEmpty()) return null

        val entries = nodes.map { node ->
            RssEntry(
                title = text(node, "title").ifBlank { "（无标题）" },
                link = linkOf(node),
                summary = text(node, "description", "summary", "content"),
                publishedAt = parseDate(text(node, "pubdate", "published", "updated", "date")),
            )
        }
        return ParsedFeed(title = feedTitle(document), entries = entries)
    }

    /**
     * 把一份抓下来的文档解析成 [Extracted]（与正文抽取产出同一个形状，好接进 FetchPipeline）。
     *
     * 不像订阅源返回 null——调用方据此回落到普通正文抽取。
     * P9：底层改成 [parseFeed]（同一份解析只写一遍），返回值保持不变（旧调用点与测试兼容）。
     */
    fun extract(document: Document): Extracted? {
        val parsed = parseFeed(document) ?: return null
        val entries = parsed.entries
        val feedTitle = parsed.title

        val body = renderBody(feedTitle, entries)
        val contentHtml = renderHtml(feedTitle, entries)

        return Extracted(
            title = feedTitle.ifBlank { entries.first().title },
            body = body,
            excerpt = entries.first().summary.takeIf { it.isNotBlank() },
            siteName = hostOfLink(entries.first().link),
            publishedAt = null,
            contentHtml = contentHtml,
            degraded = false,
        )
    }

    /** feed 的日期格式有 RFC 1123（RSS）与 ISO-8601（Atom）两种，解析失败就当没有。 */
    private fun parseDate(raw: String): Long? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        runCatching {
            return java.time.ZonedDateTime.parse(text, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
                .toInstant().toEpochMilli()
        }
        runCatching {
            return java.time.OffsetDateTime.parse(text, java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                .toInstant().toEpochMilli()
        }
        return null
    }

    /** 纯文本正文：标题一行，每条一段。详情页直接 Markdown 渲染这段。 */
    fun renderBody(feedTitle: String, entries: List<RssEntry>): String = buildString {
        if (feedTitle.isNotBlank()) append(feedTitle).append("\n\n")
        entries.forEachIndexed { i, e ->
            append("${i + 1}. ${e.title}\n")
            if (e.link.isNotBlank()) append(e.link).append("\n")
            if (e.summary.isNotBlank()) append(e.summary).append("\n")
            append("\n")
        }
    }

    private fun renderHtml(feedTitle: String, entries: List<RssEntry>): String = buildString {
        if (feedTitle.isNotBlank()) append("<h1>").append(esc(feedTitle)).append("</h1>")
        entries.forEach { e ->
            append("<h2>").append(esc(e.title)).append("</h2>")
            if (e.summary.isNotBlank()) append("<p>").append(esc(e.summary)).append("</p>")
            if (e.link.isNotBlank()) {
                append("<p><a href=\"").append(esc(e.link)).append("\">")
                    .append(esc(e.link)).append("</a></p>")
            }
        }
    }

    private fun feedTitle(document: Document): String =
        text(document.selectFirst("channel") ?: document, "title")

    private fun text(node: Element, vararg tags: String): String =
        tags.firstNotNullOfOrNull { tag ->
            node.selectFirst(tag)?.text()?.trim()?.takeIf { it.isNotBlank() }
        }.orEmpty()

    /** Atom 的 `<link href="..."/>` 没有 text；RSS 的 `<link>` 是文本。两种都认。 */
    private fun linkOf(node: Element): String {
        val link = node.selectFirst("link") ?: return ""
        val href = link.attr("href")
        return (if (href.isNotBlank()) href else link.text()).trim()
    }

    private fun hostOfLink(link: String): String? = try {
        java.net.URI(link).host
    } catch (_: Exception) {
        null
    }

    private fun esc(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    /** 测试与调试用：把 XML 文本直接当文档解析。 */
    fun parseXml(xml: String): Document = Jsoup.parse(xml, "", Parser.xmlParser())
}
