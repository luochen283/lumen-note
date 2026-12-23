package dev.lumen.note.core.capture

import dev.lumen.note.core.model.CaptureInput
import java.net.URI

/**
 * 输入判定（[[D-005]] §4.2）。
 *
 * 只做一件事：把「用户丢进来的一段文本」判断成便签 / 链接 / 订阅源 / 文字便签+链接两份。
 * 判定规则刻意保守：
 *
 * - **只认显式 `http://` / `https://` 前缀**。裸域名（`example.com`）当便签。
 *   理由：中文语境里「v1.2 发布了」这种句子一旦被误判成链接，用户丢掉的是正文，
 *   比「多个链接没被识别」严重得多。宁可漏判，不要错判。
 * - 分享文本里含 URL 时取**第一个**；**P7 起，URL 之外的文字单独成一条文字便签**
 *   （`AsSplit`）——用户的反馈是「一个 url 文档里后者把前者替换」，要的是
 *   「文字便签 + URL 条目」**两件**，不是把文字塞进 URL 条目的摘要里。
 * - 只看「像不像订阅地址」决定走 RSS 模块（`AsFeed`）：`.rss`/`.atom`/`.xml` 结尾，
 *   或路径里有 `/feed`、`/rss`、`/atom`。宁可保守，别把普通网页当订阅源。
 * - 长度硬上限：URL ≤ 2048，整体文本 ≤ 64k 字符。超限**拒绝并说明原因**，
 *   不截断——截断一个 URL 会得到一个能打开但打错页的地址，比明确失败更糟。
 */
object UrlDetector {

    const val MAX_URL_LENGTH = 2048
    const val MAX_TEXT_LENGTH = 64 * 1024

    /**
     * 从文本里找出 URL。
     *
     * 字符类只放 RFC 3986 允许的字符，**刻意不放中文**：这样「看这个 https://a.com/x，很好」
     * 里的中文逗号天然成为终止符，不需要额外维护一条「中文标点」的黑名单。
     */
    private val URL_IN_TEXT = Regex(
        """https?://[A-Za-z0-9\-._~:/?#\[\]@!${'$'}&'()*+,;=%]+""",
        RegexOption.IGNORE_CASE,
    )

    /** URL 末尾常被句读「粘」上的字符。匹配到后要割掉，否则得到 `.../a.` 这种脏地址。 */
    private val TRAILING_JUNK = charArrayOf(
        '.', ',', ';', ':', '!', '?', ')', ']', '}', '\'', '"', '`',
        '。', '，', '；', '：', '！', '？', '、', '）', '】', '》', '」', '』',
    )

    sealed interface Result {
        /** 什么都没有（空白输入）。 */
        data object Empty : Result

        /** 判定为便签。 */
        data class AsText(val input: CaptureInput.Text) : Result

        /** 判定为链接。 */
        data class AsLink(val input: CaptureInput.Link) : Result

        /** 判定为 RSS/Atom 订阅地址（P7）。 */
        data class AsFeed(val input: CaptureInput.Feed) : Result

        /**
         * 含 URL 的文本：**拆成两份**（P7）。
         *
         * [text] 是去掉那段 URL 之后剩下的文字（文字便签）；[target] 是 URL 条目本身
         * （`CaptureInput.Link`，或像订阅地址时的 `CaptureInput.Feed`）。
         */
        data class AsSplit(val text: CaptureInput.Text, val target: CaptureInput) : Result

        /** 拒绝，[reason] 是给用户看的一句话。 */
        data class Rejected(val reason: String) : Result
    }

    fun detect(raw: String, sourceApp: String? = null): Result {
        val text = raw.trim()
        if (text.isEmpty()) return Result.Empty
        if (text.length > MAX_TEXT_LENGTH) {
            return Result.Rejected("内容 ${text.length} 字，超过 $MAX_TEXT_LENGTH 字上限")
        }

        val match = URL_IN_TEXT.find(text) ?: return Result.AsText(CaptureInput.Text(text, sourceApp))
        val url = match.value.trimEnd(*TRAILING_JUNK)

        if (url.length < MIN_URL_LENGTH) {
            // 例如只写了 `https://`，割完句读就没了。当便签处理比报错更合理。
            return Result.AsText(CaptureInput.Text(text, sourceApp))
        }
        if (url.length > MAX_URL_LENGTH) {
            return Result.Rejected("链接 ${url.length} 字符，超过 $MAX_URL_LENGTH 字符上限")
        }
        if (!Urls.isHttp(url)) {
            return Result.Rejected("只支持 http / https 链接")
        }

        // 剩余文本 = 原文挖掉这段 URL。用 URL 实际消费的长度算尾巴，
        // 否则被割掉的句读会被当成「用户写的正文」重复计入。
        val consumedEnd = match.range.first + url.length
        val rest = (text.substring(0, match.range.first) + text.substring(consumedEnd)).trim()

        val feed = Urls.looksLikeFeed(url)
        // 「剩下的是不是文字」只看有没有字母/数字：只剩括号、逗号这类词的（"(https://…)"）
        // 不算文字便签，否则会多出一条只有「()」的便签。
        if (!rest.any { it.isLetterOrDigit() }) {
            return if (feed) {
                Result.AsFeed(CaptureInput.Feed(url = url, sourceApp = sourceApp))
            } else {
                Result.AsLink(CaptureInput.Link(url = url, sharedText = null, sourceApp = sourceApp))
            }
        }

        // P7：有字的不用 sharedText 塞进 URL 条目了，而是拆出独立的文字便签。
        val target: CaptureInput =
            if (feed) CaptureInput.Feed(url = url, sourceApp = sourceApp)
            else CaptureInput.Link(url = url, sharedText = null, sourceApp = sourceApp)
        return Result.AsSplit(text = CaptureInput.Text(rest, sourceApp), target = target)
    }

    private const val MIN_URL_LENGTH = 12 // `https://a.io` 的长度
}

/** URL 小工具。集中放在一处，避免各模块各写一套解析。 */
object Urls {

    fun isHttp(url: String): Boolean {
        val lower = url.lowercase()
        return (lower.startsWith("http://") || lower.startsWith("https://")) && hostOf(url) != null
    }

    /**
     * 取 host 并去掉 `www.`。解析失败返回 null——调用方据此回落，而不是拿到一个空串继续。
     * 不用 `java.net.URL`：它对占位符、`+`、非编码中文都更严格，会把正常链接判成非法。
     */
    fun hostOf(url: String): String? {
        val host = try {
            URI(url).host
        } catch (_: Exception) {
            null
        }
        if (host.isNullOrBlank()) return null
        return host.removePrefix("www.").lowercase().ifBlank { null }
    }

    /** 列表里显示的站点名：host 去掉 `www.`，没有则回落原始字符串。 */
    fun siteNameOf(url: String): String = hostOf(url) ?: url

    /**
     * 像不像 RSS/Atom 订阅地址（P7）。
     *
     * 只认路径形态：`/feed`、`/rss`、`/atom` 这些段，或 `.rss` / `.atom` / `.xml` 结尾。
     * **不看域名、不发请求**：这是一个纯函数，判错了用户还能在详情页看到原文链接。
     */
    fun looksLikeFeed(url: String): Boolean {
        val path = try {
            URI(url).path.orEmpty()
        } catch (_: Exception) {
            return false
        }
        val lower = path.lowercase().trimEnd('/')
        if (lower.endsWith(".rss") || lower.endsWith(".atom") || lower.endsWith(".xml")) return true
        val segments = lower.split('/').filter { it.isNotBlank() }
        return segments.any { it == "feed" || it == "rss" || it == "atom" }
    }
}
