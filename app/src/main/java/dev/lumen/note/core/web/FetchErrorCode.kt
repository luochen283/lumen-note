package dev.lumen.note.core.web

/**
 * 抓取错误码（[[D-005]] §5.6）。
 *
 * [name] 直接落 `items.errorCode` 与 `capture_attempts.message`，所以**不许改名**：
 * 改名等于让历史库里出现两套码，而详情页只会认一套。要加码就往后加。
 *
 * [userMessage] 是给用户看的一句话：不暴露异常堆栈，也不写 URL 的 query
 * （含 token 的链接会顺着错误提示泄露出去，[[D-005]] §9 隐私约束）。
 *
 * **P6 追加了四个码**（`HTTP_FORBIDDEN` / `TLS_ERROR` / `PROXY_ERROR` / [NETWORK_UNAVAILABLE]）：
 * 真机反馈「爬虫获取报错」，而原来的十二个码里没有一个能说明「是代理挡了」还是
 * 「网站拒绝了这个 UA」。全归到 [UNKNOWN] 时用户只能看到「抓取失败了」，
 * 找不出该改网络还是该换链接——错误码的价值就是把这两件事分开。
 */
enum class FetchErrorCode(
    val userMessage: String,
    /**
     * 这个码值不值得重试（[[D-005]] §5.2「重试」那一行）。
     *
     * 只对「下次可能不一样」的失败为真：超时、连接被掐、未知 IO、网络/代理暂时不可用。
     * 4xx / 页面太大 / 不是 HTML / 抽不出正文 / TLS 握手失败——这几类重试一次结果也一样，
     * 再试三次只是把用户的电量和时间花在同一个坑里。
     * 5xx 是例外：服务端一时抽风很常见，所以由 [isRetryable] 按状态码补判。
     */
    val retryable: Boolean = false,
) {
    BAD_SCHEME("只支持 http / https 链接"),
    /**
     * 明文 http。
     *
     * `AndroidManifest` 里 `usesCleartextTraffic="false"`（[[D-005]] §7.4），
     * 所以 http 链接在系统层就被掐断，OkHttp 抛的是 `UnknownServiceException`，
     * 直接归到 [UNKNOWN] 的话用户只会看到「抓取失败了」，完全不知道是协议问题。
     * 单独给一个码，是为了让「存下来了但打不开」有个可解释的出口。
     *
     * 不改成放行明文：放行等于把所有页面的传输安全降级，而抓取的内容是长期留在本地的。
     */
    CLEARTEXT_BLOCKED("这个链接是 http 明文，暂不支持；可以换成 https 再存"),
    INVALID_URL("这个链接的格式不对"),
    TIMEOUT("打开这个页面超时了", retryable = true),
    TOO_MANY_REDIRECTS("这个链接跳转太多次，停不下来"),
    TOO_LARGE("页面太大了，超过了 4 MB"),
    UNSUPPORTED_TYPE("这个地址不是网页（不是 HTML）"),
    HTTP_ERROR("网站返回了一个错误"),
    EMPTY_DOCUMENT("页面是空的，没取到内容"),
    EXTRACT_FAILED("取到了页面，但读不出正文"),
    DISK_FULL("手机存储空间不够了"),
    QUOTA_EXCEEDED("快照占用的空间到上限了"),
    UNKNOWN("抓取失败了，具体原因见诊断日志", retryable = true),

    // ------------------------------------------------ P6 追加

    /**
     * 401 / 403 / 429。
     *
     * 与 [HTTP_ERROR] 分开的理由：用户看到「网站返回了一个错误」时无从下手，
     * 而 403 的成因几乎是固定的三种——要登录、被反爬拦了、短时间请求太多。
     * 这三件事的下一步动作都不在应用里，所以文案直接说出来，不做技术性解释。
     */
    HTTP_FORBIDDEN("网站拒绝了这个请求：可能要登录，或者被它的反爬拦了"),
    /**
     * TLS 握手失败（`SSLException` 家族）。
     *
     * 真机上最常见的原因不是「网站证书坏了」，而是**中间人**：
     * 代理工具的 HTTPS 解密（Clash 的 MITM）、抓包工具、公司网关的自签证书。
     * 这类失败重试一次结果完全一样，所以不可重试；文案给出的是唯一有效的动作。
     */
    TLS_ERROR("和网站的安全连接没建立起来；如果开着代理或抓包工具的 HTTPS 解密，先关掉再试"),
    /**
     * 走了代理但没走通（规则拦了域名、端口没人听、节点挂了）。
     *
     * 可重试：代理常是「刚启动还没就绪」或「切节点中」，隔 30 秒再试一次是有意义的。
     */
    PROXY_ERROR("代理没能把这次请求送出去；检查代理规则，或者换个节点", retryable = true),
    /**
     * 直连也连不上（没网、飞行模式、DNS 挂了）。
     *
     * 与 [PROXY_ERROR] 的分界由「本次请求是否经过代理」决定，见 `NetFailures`。
     * 可重试：地铁里断一下网、Wi-Fi 切换，30 秒后确实可能就好了。
     */
    NETWORK_UNAVAILABLE("现在连不上网；检查一下网络或代理是不是正常", retryable = true),
    ;

    /** 5xx 单独判定：它由 [HTTP_ERROR] 承载，但比 4xx 更值得再试一次。 */
    fun isRetryable(httpStatus: Int?): Boolean =
        retryable || (this == HTTP_ERROR && (httpStatus ?: 0) >= 500)

    companion object {
        /**
         * 从库里读回码。未知值回落 [UNKNOWN] 而不是抛异常：
         * 错误码是「解释失败」的，它自己再崩一次没有意义。
         */
        fun fromDb(raw: String?): FetchErrorCode =
            entries.firstOrNull { it.name == raw } ?: UNKNOWN
    }
}
