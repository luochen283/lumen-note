package dev.lumen.note.core.capture

import android.content.ClipboardManager
import android.content.Context
import dev.lumen.note.core.model.BufferCaptureResult
import dev.lumen.note.core.model.BufferDetected
import dev.lumen.note.core.model.BufferKind
import dev.lumen.note.core.model.BufferKindHandler
import dev.lumen.note.core.model.BufferRepository
import dev.lumen.note.core.model.ModuleRegistry
import dev.lumen.note.core.model.SensitiveDetector

/**
 * 1.1.0：缓冲区类型注册表（[[D-005]] §16.1）。
 *
 * 用户拍板「做成注册制的，目前只收 Text 或者 web，你说的链接也其实可以放进去」。
 * 所以「什么内容能进缓冲区」不是写死的 if/else，而是 [BufferKindHandler] 的注册表：
 * 加类型 = 新写一个类 + 在 `AppContainer.bufferKinds` 加一行（与 `ContentModule` 同一套口径）。
 */

/** 网页/链接（包括订阅地址，它也是一条可存下的链接）。priority 0 = 先于文字被问。 */
class WebBufferKind : BufferKindHandler {
    override val id: String = "buffer-web"
    override val priority: Int = 0
    override val kind: BufferKind = BufferKind.WEB
    override val label: String = "网页"

    override fun detetect(raw: String, sourceApp: String?): BufferDetected? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        return when (val r = UrlDetector.detect(text, sourceApp)) {
            is UrlDetector.Result.AsLink -> BufferDetected(BufferKind.WEB, text, r.input.url)
            is UrlDetector.Result.AsFeed -> BufferDetected(BufferKind.WEB, text, r.input.url)
            else -> null
        }
    }
}

/**
 * 文字（含「文字 + 链接」的混合段落）：整段原文进缓冲区，不在这里拆。
 * 拆不拆是用户点「存下」之后 `CaptureService` 的事——缓冲区只负责「先接住、不丢」。
 */
class TextBufferKind : BufferKindHandler {
    override val id: String = "buffer-text"
    override val priority: Int = 10
    override val kind: BufferKind = BufferKind.TEXT
    override val label: String = "文字"

    override fun detetect(raw: String, sourceApp: String?): BufferDetected? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        return when (UrlDetector.detect(text, sourceApp)) {
            is UrlDetector.Result.AsText -> BufferDetected(BufferKind.TEXT, text, null)
            is UrlDetector.Result.AsSplit -> BufferDetected(BufferKind.TEXT, text, null)
            // 超长 / 非法链接 / 空 → 不收（注册表里没有能接的）
            else -> null
        }
    }
}

/** 剪贴板读取口。抽成接口是为了 Robolectric 里能用假实现走完整闸门，而不是靠系统剪贴板。 */
interface ClipboardReader {
    /** 当前剪贴板文字；没文字或读不到返回 null。 */
    fun readText(): String?
}

/**
 * 真机剪贴板读取口。
 *
 * **平台限制**（[[D-005]] §16.1）：Android 10+ 只有应用在前台/有焦点时才读得到剪贴板；
 * Android 12+ 读一次会弹系统提示。所以入口只在「回到应用/新意图」时读一次，
 * 不做每秒轮询——轮询既会刷屏提示，也浪费电。
 */
class AndroidClipboardReader(private val context: Context) : ClipboardReader {

    // 直接用平台 ClipboardManager，不碰 Compose 内部的 AndroidClipboardManager（internal 不可见）。
    private val manager: ClipboardManager? by lazy {
        runCatching { context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager }.getOrNull()
    }

    override fun readText(): String? = runCatching {
        val m = manager ?: return@runCatching null
        if (!m.hasPrimaryClip()) return@runCatching null
        val clip = m.primaryClip ?: return@runCatching null
        if (clip.itemCount == 0) return@runCatching null
        val text = clip.getItemAt(0).coerceToText(context)?.toString()
        text?.takeIf { it.isNotBlank() }
    }.getOrNull()
}

/**
 * 缓冲区闸门：「剪贴板 → 判敏感 → 注册表判类型 → 缓冲区」。
 *
 * 顺序是刻意的：
 * 1. **先判敏感**：疑似密码/密钥的内容连落库都不落（不是「存了但不展示」）；
 * 2. **再问注册表**：只收 Text / web（链接也行）；
 * 3. 去重与落库在 [BufferRepository.addClipboard]，同指纹见过就不再进。
 *
 * 这里**不写 items、不排抓取、不碰 LLM**——用户显式点「存下」才走正式采集。
 */
class ClipboardGrate(
    private val buffer: BufferRepository,
    private val kinds: ModuleRegistry<BufferKindHandler>,
    private val reader: ClipboardReader,
    private val now: () -> Long = System::currentTimeMillis,
) {

    /** 回到应用 / 收到新意图时调一次。 */
    suspend fun captureClipboard(sourceApp: String? = null): BufferCaptureResult =
        captureRaw(reader.readText(), sourceApp)

    /** 拆出来方便测试：不经过系统剪贴板，直接给原文。 */
    suspend fun captureRaw(raw: String?, sourceApp: String? = null): BufferCaptureResult {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return BufferCaptureResult.EMPTY
        if (SensitiveDetector.looksSensitive(text)) return BufferCaptureResult.SENSITIVE
        val detected = detetect(text, sourceApp) ?: return BufferCaptureResult.UNSUPORTED
        return buffer.addClipboard(detected, sourceApp, now())
    }

    private fun detetect(text: String, sourceApp: String?): BufferDetected? {
        for (handler in kinds.entries) {
            val found = handler.detetect(text, sourceApp)
            if (found != null) return found
        }
        return null
    }
}
