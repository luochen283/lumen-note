package dev.lumen.note.core.web

import dev.lumen.note.core.data.SnapshotLimits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ProtocolException
import java.util.concurrent.TimeUnit

/**
 * 取页（[[D-005]] §5.2）。只做「拿到一个 jsoup Document」，不抽正文、不落盘。
 *
 * 三条硬约束，每条都对应一个错误码：
 *
 * 1. **流式读 + 上限**（默认 4 MiB；P17 起由注入的 [limits] 的 `maxBytes` 覆盖）。不能用
 *    `response.body.string()`：那会先把整包读进内存再判断大小，
 *    一个 500 MB 的响应足以把进程打死。这里边读边累加，超了立刻断开。
 * 2. **重定向 ≤ 5 跳**。OkHttp 自己的上限是 20，不能靠它；用拦截器数 `priorResponse` 链长度，
 *    超了抛 `ProtocolException`，再翻成 `TOO_MANY_REDIRECTS`。为什么要在意：
 *    被重定向到自己的站点会把一次点击变成 20 次请求，用户看到的是「一直在转圈」。
 * 3. **只认 http/https，只认 HTML**：协议检查在发请求前，Content-Type 检查在拿到响应头之后。
 *    两件事都放在这里，是因为它们回答的是同一个问题：「这条请求还值不值得继续读」。
 *
 * **本类不重试**：重试策略属于 Worker（指数退避 30s 起、最多 3 次，`[[D-005]] §4.3`）。
 * 放在这里会让「抓取一次」与「抓取三次」的日志混在一起，排查时数不清到底发了几次请求。
 */
class PageFetcher(
    private val client: OkHttpClient = defaultClient(),
    private val maxBodyBytes: Long = MAX_BODY_BYTES,
    /**
     * 是否放行明文 http。**只给单元测试用**，容器里永远用默认的 false。
     *
     * 为什么需要这个接缝：`MockWebServer` 只提供 http，而生产包
     * `usesCleartextTraffic="false"`（[[D-005]] §7.4）必须拦掉明文。
     * 若不开口子，八类响应的测试矩阵一条都跑不起来；若把生产也改成放行，
     * 就是把「长期存在本地的快照」的传输安全整体降级。
     * 所以：生产拦、测试放，且**明文拦截本身有独立用例覆盖**，不靠测试路径来验。
     */
    private val cleartextAllowed: Boolean = false,
    /**
     * P17：每次抓取现读的设置限额。注入的 `suspend () -> SnapshotLimits` 与 `FetchPipeline.limits`
     * 同一个形状（`AppContainer` 从 prefs 取）；每次 [fetch] 都重新调用，用户改完设置下一条就生效。
     * null = 没注入（旧测试 / 旧调用方）→ 退回构造参数 [maxBodyBytes]（4 MiB 的旧常量）。
     * 取值：`limits?.invoke()?.maxBytes ?: maxBodyBytes`。
     */
    private val limits: (suspend () -> SnapshotLimits)? = null,
) {

    sealed interface Outcome {

        /** 拿到可解析的 HTML。[finalUrl] 是跟完重定向之后的地址，抓取记录里要用它。 */
        data class Success(
            val finalUrl: String,
            val document: Document,
            val bytes: Long,
            val httpStatus: Int,
        ) : Outcome

        /**
         * 失败。[httpStatus] 可能为 null（连接没建立、DNS 失败）。
         * [detail] 只进诊断日志，**不进**用户可见文案（[[D-005]] §5.6）。
         */
        data class Failure(
            val code: FetchErrorCode,
            val httpStatus: Int? = null,
            val detail: String? = null,
        ) : Outcome
    }

    suspend fun fetch(url: String): Outcome = withContext(Dispatchers.IO) {
        // P17：每次抓取现读设置限额；没注入 limits 时退回构造参数 maxBodyBytes（旧测试的 4 MiB 常量）。
        val maxBytes = limits?.invoke()?.maxBytes ?: maxBodyBytes
        if (!startsWithHttp(url)) {
            return@withContext Outcome.Failure(FetchErrorCode.BAD_SCHEME)
        }
        // 明文 http 在系统层就被 usesCleartextTraffic=false 掐断，
        // 这里提前拦下来给出可解释的失败，而不是让它变成一句笼统的「抓取失败」。
        // [cleartextAllowed] 只在单元测试里为真（MockWebServer 只提供 http），
        // 生产容器永远用默认值 false。
        if (!cleartextAllowed && url.lowercase().startsWith("http://")) {
            return@withContext Outcome.Failure(FetchErrorCode.CLEARTEXT_BLOCKED)
        }
        // 这次请求会不会经过代理。判错不会崩，但会把「代理没通」说成「没网」，
        // 而这两种情况的下一步动作完全不同（一个查规则，一个连 Wi-Fi）。
        val usingProxy = NetFailures.usesProxy(
            override = client.proxy,
            selector = client.proxySelector,
            url = url,
        )

        val request = try {
            Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                // 只要 HTML：多数站点会按 Accept 返回不同的东西，明确要 html 少踩一次「返回 JSON」的坑。
                // P8：RSS/Atom 是 XML，Accept 也要点名要它们。
                .header(
                    "Accept",
                    "text/html,application/xhtml+xml,application/rss+xml,application/atom+xml," +
                        "application/xml;q=0.9,text/xml;q=0.8,*/*;q=0.1",
                )
                .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.5")
                .build()
        } catch (_: IllegalArgumentException) {
            // HttpUrl 解析失败（含非 ASCII 未编码、非法端口）。
            return@withContext Outcome.Failure(FetchErrorCode.INVALID_URL)
        }

        try {
            client.newCall(request).execute().use { response ->
                val status = response.code
                if (!response.isSuccessful) {
                    // 3xx 已被 OkHttp 跟完；走到这里说明是 4xx/5xx。
                    //
                    // 401/403/429 单独成码（P6）：真机上「抓取报错」有相当一部分是这个，
                    // 而「网站返回了一个错误」这句话无法区分「要登录」与「被反爬拦了」。
                    // 三者归一个码是刻意的——用户能采取的动作是同一个：换个链接，或先登录再试。
                    val code = if (status == 401 || status == 403 || status == 429) {
                        FetchErrorCode.HTTP_FORBIDDEN
                    } else {
                        FetchErrorCode.HTTP_ERROR
                    }
                    return@withContext Outcome.Failure(
                        code,
                        httpStatus = status,
                        detail = "HTTP $status",
                    )
                }

                val body = response.body ?: return@withContext Outcome.Failure(
                    FetchErrorCode.EMPTY_DOCUMENT,
                    httpStatus = status,
                    detail = "响应体为空",
                )

                val mediaType = body.contentType()
                val htmlType = isHtml(mediaType)
                // P8：RSS/Atom 订阅源返回的是 XML（text/xml、application/rss+xml、application/atom+xml…）。
                // P7 只放行 text/html，真机上 meowvps 的 rss.xml（text/xml）直接被判 UNSUPPORTED_TYPE
                //（「这个地址不是网页（不是 HTML）」）→ 订阅源永远抓不到。XML 现按文档放行。
                val xmlType = !htmlType && isXml(mediaType)
                if (!htmlType && !xmlType) {
                    return@withContext Outcome.Failure(
                        FetchErrorCode.UNSUPPORTED_TYPE,
                        httpStatus = status,
                        detail = mediaType?.toString() ?: "无 Content-Type",
                    )
                }

                val read = readCapped(body, maxBytes)
                if (read == null) {
                    return@withContext Outcome.Failure(
                        FetchErrorCode.TOO_LARGE,
                        httpStatus = status,
                        detail = "超过 $maxBytes 字节",
                    )
                }

                // charset 交给 jsoup 从 <meta charset> 里嗅探：content-type 里写的编码
                // 与实际不符的站点非常多，jsoup 的嗅探规则（BOM → meta → 父文档）更可靠。
                // 传 null 表示「你自己判断」，不要在这里硬编码 UTF-8。
                //
                // P8：XML 必须用 jsoup 的 XML 解析器。HTML 解析器把 <link> 当空元素：
                // RSS 的 <link>https://…</link> 会被吞掉，解析出来 link 全是空。
                val document = Jsoup.parse(
                    ByteArrayInputStream(read),
                    null,
                    response.request.url.toString(),
                    if (xmlType) Parser.xmlParser() else Parser.htmlParser(),
                )
                // XML 文档没有 <body>：body() 为 null 是正常的；判「解析后空了」看有没有子元素。
                val empty = if (xmlType) document.children().isEmpty() else document.body() == null
                if (empty) {
                    return@withContext Outcome.Failure(
                        FetchErrorCode.EMPTY_DOCUMENT,
                        httpStatus = status,
                        detail = "解析后没有 body",
                    )
                }
                Outcome.Success(
                    finalUrl = response.request.url.toString(),
                    document = document,
                    bytes = read.size.toLong(),
                    httpStatus = status,
                )
            }
        } catch (e: ProtocolException) {
            // OkHttp 因重定向过多抛的就是它；其余 ProtocolException 归到同一码也说得通。
            Outcome.Failure(FetchErrorCode.TOO_MANY_REDIRECTS, detail = e.message)
        } catch (e: InterruptedIOException) {
            // SocketTimeoutException 是它的子类：连接/读超时都落这里。
            Outcome.Failure(FetchErrorCode.TIMEOUT, detail = e.message)
        } catch (e: IOException) {
            // 其余 IO 异常交给 [NetFailures] 细分（P6）：真机上最常见的三类是
            // 代理没通、TLS 被中间人拆了、真的没网。原来一律 UNKNOWN，
            // 用户拿到的只有「抓取失败了」，而这三种的下一步动作完全不同。
            Outcome.Failure(
                NetFailures.classify(e, usingProxy),
                detail = e.javaClass.simpleName + ": " + e.message,
            )
        }
    }

    /**
     * 边读边计数，超上限返回 null。
     *
     * 缓冲区按 8 KiB 一档增长而不是一次 `ByteArray(size)`：后者在 `contentLength` 撒谎
     * （声明 3 KB 实际给 4 GB）时会直接 OOM——那种响应正是这套上限要防的东西。
     */
    private fun readCapped(body: okhttp3.ResponseBody, maxBytes: Long): ByteArray? {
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
        /** 响应体上限 4 MiB（[[D-005]] §5.2）。超过即失败，不截断后当成功。 */
        const val MAX_BODY_BYTES: Long = 4L * 1024 * 1024

        /** 重定向硬上限 5 跳。 */
        const val MAX_REDIRECTS = 5

        private const val BUFFER_SIZE = 8 * 1024

        /**
         * 请求 UA（P6 改）。
         *
         * **初稿写的是 `Shiguang/0.1 (+local reader)`，理由是不伪装浏览器**——
         * 「伪装只会在对方按浏览器下发 JS 页面时拿到抓不了的内容」。那个理由本身成立，
         * 但它只覆盖了一半：把自己标成陌生客户端的另一半代价是**被直接挡在门外**。
         * 用户这次报的「爬虫获取报错」，实测最常见的就是 403 与「取到一页提示语」。
         *
         * 改成主流桌面 Chrome 的 UA，权衡如下：
         * - 拿到的是网站默认给浏览器的那份 HTML。静态渲染的站点这份最完整，
         *   而现在的主流站点（SSR / Next.js 一类）首屏正文本来就在 HTML 里；
         * - 只靠 JS 渲染的站点仍会抽不出正文，但那条路是 [FetchErrorCode.EXTRACT_FAILED]
         *   或 `EMPTY_DOCUMENT`，有明确出口，不会静默存下一条空条目；
         * - 我们**不做** cookie 会话、不执行 JS，所以这不是「假装成完整浏览器」，
         *   只是不把自己标成爬虫——两者在反爬判定上的结果差别很大。
         *
         * 版本号刻意写一组固定的真实版本：带随机版本更像伪造，
         * 而「一组长期不变的 UA」在服务器日志里也更容易被我们自己认出来。
         */
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        fun defaultClient(): OkHttpClient = client()

        /**
         * 可定制超时的客户端。
         *
         * 为什么把超时做成参数：生产档是 10s/15s/20s，而「超时」这条分支必须被测到——
         * 测试若用生产超时，光等一次就要 15 秒。做成参数后测试用 300ms 验同一条分支，
         * 断言的代码路径完全一样。
         *
         * 重定向闸门在这里统一挂上，不交给调用方：漏挂一次，那条路径就会跟满 OkHttp 的
         * 20 跳上限，而「≤5 跳」是写进设计口径的硬约束。
         */
        fun client(
            connectTimeoutMs: Long = 10_000,
            readTimeoutMs: Long = 15_000,
            callTimeoutMs: Long = 20_000,
        ): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            // 关掉连接失败重试：它会在超时时再多发一次请求，与 Worker 的退避重叠加。
            .retryOnConnectionFailure(false)
            .addInterceptor(MaxRedirectInterceptor(MAX_REDIRECTS))
            .build()

        private fun startsWithHttp(url: String): Boolean {
            val lower = url.lowercase()
            return lower.startsWith("http://") || lower.startsWith("https://")
        }

        /**
         * HTML：text/html 与 application/xhtml+xml 放行；**缺省 Content-Type 也放行**。
         *
         * 缺省放行的理由：一部分老站点与网关根本不发这个头，直接拒绝会让用户看到
         * 「这个地址不是网页」而明明能打开。放行之后由 jsoup 解析失败来兜底。
         */
        private fun isHtml(mediaType: MediaType?): Boolean {
            if (mediaType == null) return true
            val type = mediaType.type.lowercase()
            val subtype = mediaType.subtype.lowercase()
            return type == "text" && subtype == "html" ||
                type == "application" && subtype == "xhtml+xml"
        }

        /**
         * P8：XML 文档（RSS / Atom 订阅源）：text/xml、application/xml、application/rss+xml、
         * application/atom+xml … 判据是 subtype 为 `xml` 或 `+xml` 结尾（xhtml+xml 已先被
         * [isHtml] 认走）。
         */
        private fun isXml(mediaType: MediaType?): Boolean {
            if (mediaType == null) return false
            val subtype = mediaType.subtype.lowercase()
            return subtype == "xml" || subtype.endsWith("+xml")
        }
    }
}

/**
 * 重定向跳数闸门。
 *
 * OkHttp 不暴露「最大重定向次数」配置项（内部常量 20），所以从响应链反查：
 * `priorResponse` 是一条链，数它有多长就知道跟了几跳。超了就抛，让上层翻成
 * `TOO_MANY_REDIRECTS`——比让它跟满 20 跳更符合「一次点击不该变成 20 次请求」。
 */
private class MaxRedirectInterceptor(private val max: Int) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        var hops = 0
        var prior = response.priorResponse
        while (prior != null) {
            hops += 1
            prior = prior.priorResponse
        }
        if (hops > max) {
            response.close()
            throw ProtocolException("重定向 $hops 跳，超过上限 $max")
        }
        return response
    }
}
