package dev.lumen.note.core.model

/**
 * 采集入口收到的原始输入（[[D-005]] §4.2）。
 *
 * 三个调用方（FAB / 系统分享 / 应用内粘贴）都先归一到这个类型，
 * 再由 `CaptureService.submit` 分派给模块。新增入口不得绕过它（不变量 2）。
 *
 * [sourceApp] 记录分享来源包名，便于事后分辨「这条是从哪个应用丢进来的」。
 */
sealed interface CaptureInput {

    val sourceApp: String?

    data class Text(
        val text: String,
        override val sourceApp: String? = null,
    ) : CaptureInput

    /**
     * [sharedText] 是分享文本里除第一个 URL 之外的其余内容。
     * 存下来是为了「不丢信息」：用户分享一段带链接的话，链接被存了，话也不该扔。
     */
    data class Link(
        val url: String,
        val sharedText: String? = null,
        override val sourceApp: String? = null,
    ) : CaptureInput

    /**
     * RSS / Atom 订阅地址（P7 新增的 RSS 模块的输入）。
     *
     * 单独一种输入而不是混在 [Link] 里：同一个 http URL，是「网页」还是「订阅源」
     * 决定了走哪个模块（网页走抓取正文，订阅走 RSS 解析）。
     */
    data class Feed(
        val url: String,
        override val sourceApp: String? = null,
    ) : CaptureInput
}

/**
 * 本次捕获的盒子落点覆盖（P9）。
 *
 * 用户反馈：*「我在某个盒子的分类下面创建了一条时光流或便签，但实际上会默认到未归类」*。
 * 停在某个盒子的筛选里新建时，界面传 `CaptureTarget(boxId)`；
 * 传 `null` 仍是老行为（用 DataStore 的默认盒子）。
 * 单独一个类而不是可空 String：`null` 还要表示「没有指定」，两者不能混。
 */
data class CaptureTarget(val categoryId: String?)
