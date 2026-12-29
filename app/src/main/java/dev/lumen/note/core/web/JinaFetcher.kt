package dev.lumen.note.core.web

import dev.lumen.note.core.data.SnapshotLimits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Jina Reader 的解析结果（1.1.0）。
 *
 * 取 HTML 交给 readability 再转 Markdown 这条路对靠 JS 渲染的站点常常抽不出正文；
 * 用户拍板「默认使用 jina，如果不行就走本地爬虫。快照改成 markdown 即可」。
 */
data class JinaArticle(
    val title: String?,
    val sourceUrl: String?,
    val publishedTime: String?,
    val markdown: String,
)

/**
 * 解析 Jina Reader 的纯文本响应。
 *
 * 响应形如：
 * ```
 * Title: 标题
 * URL Source: https://…
 * Published Time: …
 *
 * Markdown Content:
 * 正文 markdown
 * ```
 * 它是纯函数：不联网、不碰磁盘，方便单测；格式不对/正文为空返回 null（上层走本地兜底）。
 * 没有 `Markdown Content:` 标记时把整段非空文本当正文——Jina 偶尔只回正文，
 * 不能因为少了头就判失败。
 */
fun parseJina(raw: String): JinaArticle? {
    val text = raw.replace("\r\n", "\n").replace('\r', '\n')
    if (text.isBlank()) return null
    val marker = "Markdown Content:"
    val markerAt = text.indexOf(marker)
    val head: String
    val body: String
    if (markerAt >= 0) {
        head = text.substring(0, markerAt)
        body = text.substring(markerAt + marker.length).trim('\n', ' ', '\t')
    } else {
        head = ""
        body = text.trim()
    }
    if (body.isBlank()) return null

    var title: String? = null
    var sourceUrl: String? = null
    var publishedTime: String? = null
    for (line in head.split("\n")) {
        val clean = line.trim()
        when {
            clean.startsWith("Title:") -> title = clean.removePrefix("Title:").trim().takeIf { it.isNotEmpty() }
            clean.startsWith("URL Source:") ->
                sourceUrl = clean.removePrefix("URL Source:").trim().takeIf { it.isNotEmpty() }
            clean.startsWith("Published Time:") ->
                publishedTime = clean.removePrefix("Published Time:").trim().takeIf { it.isNotEmpty() }
        }
    }
    return JinaArticle(title = title, sourceUrl = sourceUrl, publishedTime = publishedTime, markdown = body)
}

/**
 * Jina Reader 取页（1.1.0，网页快照的首选抓取路径）。
 *
 * 只负责一次 GET 和解析响应；降级到本地 [PageFetcher] 的决策在 [FetchPipeline] 里——
 * 把「先 Jina 后本地」写在管线里，才能把每一跳的成败都记进 `capture_attempts`。
 *
 * 响应同样流式读并卡上限（默认 [maxBodyBytes]，P17 起由 [limits] 的 `maxBytes` 覆盖）：
 * Jina 的 Markdown 也是「外部给的文本」，
 * 一次 `string()` 读完再判大小等于放弃内存上限。
 * [baseUrl] 与 [apiKey] 给测试/将来配置留口；生产默认 `https://r.jina.ai/`、无 key。
 */
class JinaFetcher(
    private val client: OkHttpClient = defaultClient(),
    private val maxBodyBytes: Long = MAX_BODY_BYTES,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val apiKey: String? = null,
    /**
     * P17：每次抓取现读的设置限额（与 [PageFetcher.limits] 同一个 `suspend () -> SnapshotLimits` 形状）。
     * 每次 [fetch] 都重新调用；null = 没注入（旧测试 / 旧调用方）→ 退回 [maxBodyBytes]。
     * 取值：`limits?.invoke()?.maxBytes ?: maxBodyBytes`。
     */
    private val limits: (suspend () -> SnapshotLimits)? = null,
) {

    sealed interface Outcome {
        data class Success(
            val finalUrl: String,
            val title: String?,
            val markdown: String,
            val bytes: Long,
            val httpStatus: Int,
        ) : Outcome

        data class Failure(
            val code: FetchErrorCode,
            val httpStatus: Int? = null,
            val detail: String? = null,
        ) : Outcome
    }

    suspend fun fetch(url: String): Outcome = withContext(Dispatchers.IO) {
        // P17：每次抓取现读设置限额；没注入 limits 时退回构造参数 maxBodyBytes（旧 4 MiB 常量）。
        val maxBytes = limits?.invoke()?.maxBytes ?: maxBodyBytes
        if (!isHttp(url)) return@withContext Outcome.Failure(FetchErrorCode.BAD_SCHEME)
        val usingProxy = NetFailures.usesProxy(
            override = client.proxy,
            selector = client.proxySelector,
            url = url,
        )
        val request = try {
            val builder = Request.Builder()
                .url(baseUrl.trimEnd('/') + "/" + url)
                .header("User-Agent", PageFetcher.USER_AGENT)
                .header("Accept", "text/plain, text/markdown;q=0.9, */*;q=0.1")
                .header("X-Return-Format", "markdown")
            val key = apiKey
            if (!key.isNullOrBlank()) builder.header("Authorization", "Bearer $key")
            builder.build()
        } catch (_: IllegalArgumentException) {
            return@withContext Outcome.Failure(FetchErrorCode.INVALID_URL)
        }

        try {
            client.newCall(request).execute().use { response ->
                val status = response.code
                if (!response.isSuccessful) {
                    val code = if (status == 401 || status == 403 || status == 429) {
                        FetchErrorCode.HTTP_FORBIDDEN
                    } else {
                        FetchErrorCode.HTTP_ERROR
                    }
                    return@withContext Outcome.Failure(code, httpStatus = status, detail = "HTTP $status")
                }
                val body = response.body
                    ?: return@withContext Outcome.Failure(FetchErrorCode.EMPTY_DOCUMENT, httpStatus = status)
                val bytes = readCapped(body, maxBytes)
                    ?: return@withContext Outcome.Failure(
                        FetchErrorCode.TOO_LARGE,
                        httpStatus = status,
                        detail = "超过 $maxBytes 字节",
                    )
                if (bytes.isEmpty()) {
                    return@withContext Outcome.Failure(
                        FetchErrorCode.EMPTY_DOCUMENT,
                        httpStatus = status,
                        detail = "响应体为空",
                    )
                }
                val parsed = parseJina(String(bytes, StandardCharsets.UTF_8))
                    ?: return@withContext Outcome.Failure(
                        FetchErrorCode.EXTRACT_FAILED,
                        httpStatus = status,
                        detail = "Jina 未返回正文",
                    )
                Outcome.Success(
                    finalUrl = parsed.sourceUrl ?: url,
                    title = parsed.title,
                    markdown = parsed.markdown,
                    bytes = bytes.size.toLong(),
                    httpStatus = status,
                )
            }
        } catch (e: InterruptedIOException) {
            Outcome.Failure(FetchErrorCode.TIMEOUT, detail = e.message)
        } catch (e: IOException) {
            Outcome.Failure(NetFailures.classify(e, usingProxy), detail = e.javaClass.simpleName + ": " + e.message)
        }
    }

    private fun isHttp(url: String): Boolean {
        val lower = url.lowercase()
        return lower.startsWith("http://") || lower.startsWith("https://")
    }

    private fun readCapped(body: ResponseBody, maxBytes: Long): ByteArray? {
        val declared = body.contentLength()
        if (declared > maxBytes) return null
        val out = ByteArrayOutputStream(if (declared > 0) declared.toInt().coerceAtMost(64 * 1024) else 16 * 1024)
        val buffer = ByteArray(BUFFER_SIZE)
        body.byteStream().use { input ->
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (out.size().toLong() + n > maxBytes) return null
                out.write(buffer, 0, n)
            }
        }
        return out.toByteArray()
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://r.jina.ai/"

        /** 与本地抓取同一个单文件上限：快照是外部文本，不额外放宽。 */
        const val MAX_BODY_BYTES: Long = 4L * 1024 * 1024

        private const val BUFFER_SIZE = 8 * 1024

        /**
         * Jina 走的是外部服务，读超时比直连页面留得宽一些（对方要先自己取页并渲染）。
         * 关掉 OkHttp 自带重试：失败马上回落本地抓取，不让用户等两轮。
         */
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(false)
            .build()
    }
}
