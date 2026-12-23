package dev.lumen.note.core.web

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * 把网络异常翻成用户能读的错误码（[[D-005]] §5.6）。
 *
 * **为什么单独抽成纯函数**：真机上「抓取报错」九成来自网络环境，而不是我们的解析逻辑。
 * 而这类失败在 JVM 里不用真 socket 也能测——异常类型是确定的，判定就应该是确定的。
 * 抽出来之后 `P6LayerTest` 不用 MockWebServer 也能把每一条映射钉住。
 *
 * 三条真实世界里最常见的成因（也正是用户这次报的「爬虫报错」）：
 *
 * 1. **代理没连上 / 规则拦了域名**（Clash 一类的本地代理）。表现为 `UnknownHostException`
 *    （fake-ip 还没就绪）或 `ConnectException`（端口没人听）。这两种如果笼统归到
 *    `UNKNOWN`，用户只看到「抓取失败了」，一辈子不会想到是代理。
 * 2. **HTTPS 解密（MITM）**。表现为 `SSLException` 家族
 *    （`SSLHandshakeException`、`SSLPeerUnverifiedException`）。代理工具的证书不被信任，
 *    握手直接失败，而这不是「网站挂了」。
 * 3. **真的没网 / 已切飞行**。`NoRouteToHostException`，以及没有代理时的 `ConnectException`。
 *
 * [usingProxy] 由调用方按「这次请求走不走代理」传入：同一个 `ConnectException`，
 * 走了代理就该说「代理拒绝了」，没走代理就该说「网络不可用」。
 */
object NetFailures {

    /**
     * @param usingProxy 本次请求是否经过代理（`OkHttpClient.proxy != null`，或系统代理
     *   选择器给出了非直连的代理）。
     */
    fun classify(error: Throwable, usingProxy: Boolean): FetchErrorCode = when (error) {
        // 必须先判 SSL：SSLHandshakeException 是 IOException 的后代，顺序反了它就永远轮不到。
        is SSLException -> FetchErrorCode.TLS_ERROR
        is SocketTimeoutException -> FetchErrorCode.TIMEOUT
        is UnknownHostException ->
            if (usingProxy) FetchErrorCode.PROXY_ERROR else FetchErrorCode.NETWORK_UNAVAILABLE
        is ConnectException ->
            if (usingProxy) FetchErrorCode.PROXY_ERROR else FetchErrorCode.NETWORK_UNAVAILABLE
        is NoRouteToHostException -> FetchErrorCode.NETWORK_UNAVAILABLE
        // 其余 IOException 一律「未知」但**可重试**：可能是瞬时的连接被掐。
        // 具体类名由调用方塞进 detail，只进诊断日志、不进用户文案。
        else -> FetchErrorCode.UNKNOWN
    }

    /**
     * 这次请求会不会走代理。
     *
     * 两种来源都要看，只判一种会漏掉一半场景：
     * - `client.proxy` 是我们自己显式设的代理；
     * - `proxySelector` 是系统的：Wi-Fi 的 HTTP 代理、企业网关、部分代理应用的
     *   「系统代理」模式都从这里进来。OkHttp 在 `proxy == null` 时就用它。
     *
     * **Clash 的「VPN / tun 模式」在这里看不见**——那种模式下没有任何代理对象，
     * 流量在 IP 层被接管。所以它造成的域名解析失败会落到 `NETWORK_UNAVAILABLE`，
     * 文案里同时提「网络或代理」，不让用户被一个二选一的判断困住。
     */
    fun usesProxy(override: Proxy?, selector: ProxySelector?, url: String): Boolean {
        if (override != null && override.type() != Proxy.Type.DIRECT) return true
        val chosen = runCatching { selector?.select(URI(url)) }.getOrNull().orEmpty()
        return chosen.any { it != null && it.type() != Proxy.Type.DIRECT }
    }
}
