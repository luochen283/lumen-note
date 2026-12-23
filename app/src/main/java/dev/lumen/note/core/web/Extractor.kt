package dev.lumen.note.core.web

import dev.lumen.note.core.capture.Urls
import net.dankito.readability4j.Readability4J
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * 一次抽取的产物（[[D-005]] §5.3）。
 *
 * [contentHtml] 是**未清洗**的正文 HTML，交给 [SnapshotBuilder] 用 `Safelist` 洗；
 * [body] 是纯文本，进 `items.body` 供详情页渲染。两者都留着是因为
 * 「详情页要读得舒服」与「快照要看得像原文」是两件事，不能共用同一个字符串。
 *
 * [degraded] 为真表示 readability 抽失败了，这里是 jsoup 兜底的结果：
 * 标题与正文可能夹带导航、页脚。抓取仍算 `OK`，但 `capture_attempts` 会记一条
 * `EXTRACT / DEGRADED`，这样「某站点总抓出一堆菜单」能被查出来。
 */
data class Extracted(
    val title: String,
    val body: String,
    val excerpt: String?,
    val siteName: String?,
    val publishedAt: Long?,
    val contentHtml: String,
    val degraded: Boolean,
)

/**
 * 正文抽取（[[D-005]] §5.3）。
 *
 * 主路径是 readability4j（Mozilla Readability 的直译）。它抛异常或抽不出正文时**降级**，
 * 而不是直接判失败：`<title>` + 正文前 2000 字虽然脏，但比「这个页面抓不了」有用。
 *
 * 为什么标题/摘要/站点名的兜底顺序是固定的：
 * 用户最先看到的是标题，`og:title` 是站点自己声明的「分享时该显示什么」，
 * 比 readability 从正文里猜出来的更准；而 `og:description` 同理。
 * 只有站点没声明时才轮到抽取库的结果，最后才是截正文——那个顺序反过来会让
 * 大量页面标题变成「首页 - 某某网」。
 */
object Extractor {

    /** 降级时正文取的字符数。够看清讲什么，又不至于把整页菜单存进来。 */
    private const val DEGRADED_BODY_CHARS = 2000

    /** 摘要兜底时从正文取的字符数。 */
    private const val EXCERPT_FALLBACK_CHARS = 160

    fun extract(url: String, document: Document): Extracted {
        val ogTitle = metaContent(document, "og:title")
        val ogDescription = metaContent(document, "og:description")
        val ogSiteName = metaContent(document, "og:site_name")
        val metaDescription = metaContent(document, "description")
        val ogPublished = metaContent(document, "article:published_time")

        // **必须传克隆体**（[[D-006]] K18，探针实测）：readability4j 的 `parse()` 会原地修改
        // 传入的 Document——同一份文档解析两次，`textContent` 从 31 变 34、`body` 的 HTML
        // 从 67 变 86。不克隆的话，下面降级分支拿到的已是被它删改过的文档，
        // 「兜底时用原始 body」这句话就不成立了。
        val article = runCatching { Readability4J(url, document.clone()).parse() }.getOrNull()

        // 标题要在判降级之前算出来：降级判据要拿它做「去掉标题后还剩什么」的减法。
        // 四级兜底走完仍可能为 null，给一个明确兜底而不是 !!：
        // 标题为空只会让列表显示「（无标题）」，不值得为它抛异常让整次抓取失败。
        val title = firstNonBlank(
            ogTitle,
            article?.title,
            document.title(),
            Urls.siteNameOf(url),
        ) ?: NO_TITLE

        val readableHtml = article?.articleContent?.outerHtml()
        val readableText = article?.textContent

        // 降级判据：**去掉标题后还剩不剩内容**，而不是「内容是不是空串」。
        // 探针实测：readability 抽不出正文时不会返回空，而是把 `<title>` 当正文返回
        // （只有一张图片、或只有脚本的页面，`textContent` 长度恰好等于标题长度）。
        // 按「是否为空」判，这类页面会被当成抽取成功——快照里只剩一行标题，正文全丢，
        // 而 DEGRADED 永远不出现。这正是那条用例第一次跑红的真实原因。
        val degraded = readableHtml.isNullOrBlank() ||
            readableText.isNullOrBlank() ||
            stripTitle(readableText, title, article?.title, document.title()).isBlank()

        val contentHtml: String
        val bodyText: String
        if (degraded) {
            // 兜底：整个 body 的 HTML 交给清洗器，它会去掉脚本与表单；
            // 正文文本同样取 body 的 text，截断到 2000 字。
            contentHtml = document.body()?.html().orEmpty()
            bodyText = document.body()?.text().orEmpty().take(DEGRADED_BODY_CHARS)
        } else {
            contentHtml = readableHtml!!
            bodyText = readableText!!
        }

        val excerpt = firstNonBlank(
            ogDescription,
            metaDescription,
            // 降级时不用 readability 的摘要：它是从「只认出了标题」的那份结果里来的，
            // 拿它当摘要等于把标题抄一遍。
            if (degraded) null else article?.excerpt,
            bodyText.take(EXCERPT_FALLBACK_CHARS),
        )?.trim()

        val siteName = firstNonBlank(ogSiteName, Urls.siteNameOf(url))

        val publishedAt = firstNonNull(
            parseDate(ogPublished),
            parseDate(document.selectFirst("time[datetime]")?.attr("datetime")),
            parseJsonLdDate(document),
        )

        return Extracted(
            title = title.take(MAX_TITLE_CHARS),
            body = bodyText.take(MAX_BODY_CHARS),
            excerpt = excerpt?.take(MAX_EXCERPT_CHARS),
            siteName = siteName,
            publishedAt = publishedAt,
            contentHtml = contentHtml,
            degraded = degraded,
        )
    }

    /** 四级兜底全空时的标题。与 `Item.displayTitle` 的「（无标题）」保持同一口径。 */
    private const val NO_TITLE = "（无标题）"

    /** 标题上限 300 字：再长的「标题」基本是整段正文被错误地当成标题了。 */
    private const val MAX_TITLE_CHARS = 300

    /** 与 `CaptureReport.MAX_BODY_CHARS` 对齐，避免抽取出一个超长字符串再被截一次。 */
    private const val MAX_BODY_CHARS = 1 shl 20

    private const val MAX_EXCERPT_CHARS = 200

    /** 取 `meta` 的 content。`name` 与 `property` 都试：不同站点写法不同，规范只约束了 og 用 property。 */
    private fun metaContent(document: Document, key: String): String? {
        val byProperty = document.selectFirst("meta[property=$key]")?.attr("content")
        val byName = document.selectFirst("meta[name=$key]")?.attr("content")
        return firstNonBlank(byProperty, byName)
    }

    /**
     * JSON-LD 里的 `datePublished`。
     *
     * 不用 JSON 解析器而用正则：这里只需要从 `<script type="application/ld+json">` 里
     * 捞一个日期字符串，为它引一个 JSON 库（或反射解析）不划算；
     * 而这段文本只用来生成一个可能为 null 的时间戳，捞错了顶多是「发布于」显示错。
     */
    private fun parseJsonLdDate(document: Document): Long? {
        document.select("script[type=application/ld+json]").forEach { script: Element ->
            val raw = script.data()
            val match = JSON_LD_DATE.find(raw) ?: return@forEach
            val parsed = parseDate(match.groupValues[1])
            if (parsed != null) return parsed
        }
        return null
    }

    private val JSON_LD_DATE = Regex("\"datePublished\"\\s*:\\s*\"([^\"]+)\"")

    /**
     * 日期解析（[[D-005]] §5.3 第 4 条：**都不可靠时留空，不猜**）。
     *
     * 只认这几种明确格式，其余一律 null。宁可在详情页少显示一行「发布于」，
     * 也不要把一个猜出来的时间戳写进库——它会被当成事实展示。
     */
    private fun parseDate(raw: String?): Long? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        // 去掉毫秒与末尾 Z 的变体由 DateTimeFormatter 自己处理。
        runCatching { return OffsetDateTime.parse(text).toInstant().toEpochMilli() }
        runCatching { return Instant.parse(text).toEpochMilli() }
        runCatching {
            return LocalDateTime.parse(text, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                .toInstant(ZoneOffset.UTC).toEpochMilli()
        }
        runCatching {
            return LocalDate.parse(text).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        }
        return null
    }

    private fun firstNonBlank(vararg values: String?): String? =
        values.firstOrNull { !it.isNullOrBlank() }?.trim()

    private fun firstNonNull(vararg values: Long?): Long? =
        values.firstOrNull { it != null }

    /**
     * 从抽取到的正文里去掉标题，返回「还剩哪些实义字符」。
     *
     * 为什么需要它（[[D-006]] K18，探针实测）：readability4j 抽不出正文时**不返回空**，
     * 而是把 `<title>` 当正文返回——只有一张图片、或只有 `<script>` 的页面，
     * `textContent` 的长度恰好等于标题长度。所以「内容非空」证明不了抽取成功，
     * 必须看「去掉标题之后还剩不剩东西」。
     *
     * 只做整串替换，不做分词：`textContent` 里的标题就是原样连在一起的一段，中间不插标点。
     * 多个候选标题从长到短替换，避免短标题把长标题的一部分先切掉。
     *
     * 最后只留下字母与数字：只剩「。」「·」「—」的正文等于没正文，
     * 而 `isLetterOrDigit` 对中日韩字符为真，中文正文不会被误判成空。
     */
    private fun stripTitle(text: String?, vararg titles: String?): String {
        // 显式取非空值，而不是靠 `isNullOrBlank` 的契约做智能转换：
        // 编译器在推断被 lambda 捕获的 `var` 时不会用契约结论，`var rest = text`
        // 会被推成 `String?`，后面每处调用都要再加一次 !!。
        val source = text?.takeIf { it.isNotBlank() } ?: return ""
        var rest = source
        titles
            .filterNotNull()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedByDescending { it.length }
            .forEach { rest = rest.replace(it, "") }
        return rest.filter { it.isLetterOrDigit() }
    }
}
