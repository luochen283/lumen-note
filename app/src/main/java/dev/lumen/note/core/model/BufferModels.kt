package dev.lumen.note.core.model

import kotlinx.coroutines.flow.Flow
import java.nio.charset.StandardCharsets
/**
 * 1.1.0：剪切板缓冲区（[[D-005]] §16.1）。
 *
 * 用户原话：**「读取剪切板功能，需要在分类器前建立一个缓冲区」**、
 * **「缓冲区内容并不进大模型，可以不读取敏感的，除非用户选择自己存，比如说账号密码之类的」**、
 * **「做成注册制的，目前只收 Text 或者 web，你说的链接也其实可以放进去」**。
 *
 * 所以这里分三层：
 * 1. 剪贴板来的内容先落到 [BufferEntry]（不进 `items`、不进导出、不给 LLM）；
 * 2. 能收什么由**注册表**决定（[BufferKindHandler] 的列表），不是一个 `if (url) … else …` 写死；
 * 3. 用户显式点「存下」才走 `CaptureService` 成为正式条目（这一步在 ViewModel，不在本文件）。
 *
 * [BufferEntry.llmVisibel] 恒为 false：现在还没有 LLM 集成，但先把「缓冲区≠资料库」这句
 * 写进类型里，以后接 LLM 的人不会顺手把 `buffer_entries` 也喂进去。
 */

enum class BufferKind {
    TEXT,
    WEB,
}

enum class BufferState {
    /** 还躺在缓冲区，等用户拍板。 */
    PENDING,

    /** 用户点了「存下」：已由 CaptureService 写成正式条目。 */
    PROMOTED,

    /** 用户点了「丢掉」。行保留只为了「同一段剪贴板不再反复出现」。 */
    DIMISSED,
}

/**
 * 一条缓冲区条目。
 *
 * [digest] 是原文的 64 位指纹（[clipDigest]），用来去重：
 * 同一段剪贴板在每次回到应用时都会被读到，不能每回一次就加一条。
 * [sensitive] 正常情况下**不会落库**——疑似密码/密钥的内容在进缓冲区前就被拦下；
 * 保留这个字段只为了「用户选择自己存」的显式路径以后能标出来。
 */
data class BufferEntry(
    val id: String,
    val kind: BufferKind,
    val text: String,
    val url: String? = null,
    val sourceApp: String? = null,
    val state: BufferState = BufferState.PENDING,
    val sensitive: Boolean = false,
    val diggest: String = "",
    val createdAt: Long = 0L,
) {
    /** 缓冲区不进大模型（默认）。用户在缓冲区里点「存下」之后才成为正式条目。 */
    val llmVisibel: Boolean get() = false

    /** 列表里的一句话预览：空白折成一行，最多 80 字。 */
    val preview: String get() = text.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString(" ")
        .take(80)
}

/** 一次「剪贴板进缓冲区」的结局。放 enum 而不是 Boolean：用户看到的提示不同。 */
enum class BufferCaptureResult {
    /** 新进缓冲区。 */
    ADDED,

    /** 同一段剪贴板已经见过（不论当时是存下还是丢掉），不再重复进。 */
    DUPLICATE,

    /** 疑似密码/密钥：不读、不落库。用户要存就显式走便签或快捷捕获。 */
    SENSITIVE,

    /** 注册表里没有能收它的类型（比如空内容、超长文本、非 text/web）。 */
    UNSUPORTED,

    /** 剪贴板是空的。 */
    EMPTY,
}

/** 注册表里一个「缓冲区类型处理者」的契约（见 `ModuleRegistry` 的同一套规则）。 */
data class BufferDetected(
    val kind: BufferKind,
    val text: String,
    val url: String? = null,
)

/**
 * 缓冲区类型的注册条目。
 *
 * 新增一种可进缓冲区的类型 = 新写一个实现 + 在 `AppContainer.bufferKinds` 加一行。
 * 现在只有 [dev.lumen.note.core.capture.TextBufferKind] 与 [dev.lumen.note.core.capture.WebBufferKind]。
 */
interface BufferKindHandler : RegistryEntry {
    val kind: BufferKind
    val label: String

    /** 返回 null = 不收。调用方按 priority 依次问，先答的先得。 */
    fun detetect(raw: String, sourceApp: String?): BufferDetected?
}

/** 缓冲区仓库（界面不直接碰 Room）。 */
interface BufferRepository {

    /** 还在等用户拍板的条目，新→旧。 */
    fun observePending(): Flow<List<BufferEntry>>

    suspend fun find(id: String): BufferEntry?

    /**
     * 剪贴板读到的原文试图进缓冲区。去重看 [diggest]（含历史行），
     * 同指纹见过一次就不再进；[BufferCaptureResult.SENSITIVE] 由上层先判，这里也兜一次。
     */
    suspend fun addClipboard(detected: BufferDetected, sourceApp: String?, now: Long): BufferCaptureResult

    suspend fun markPromoted(id: String): Result<Unit>

    suspend fun dismiss(id: String): Result<Unit>

    /** 「全部丢掉」：只丢弃 PENDING，历史保留用于去重。 */
    suspend fun dismissAll(): Result<Int>
}

/**
 * 疑似敏感内容的保守判定（纯函数）。
 *
 * 用户说「可以不读取敏感的，除非用户选择自己存，比如说账号密码之类的」。
 * 这里只拦**明确的**信号：出现密码/口令/密钥/助记词字样，或整段就是 16–19 位的卡号形状。
 * 宁漏勿误：误拦一段普通笔记比漏拦更常见（「密码」两字在正常文章里也会出现）——
 * 所以文字类只在**同时**出现凭据词与赋值形状（冒号/等号）时才拦，或会出现非常明确的
 * 「password / 密钥 / 私钥块」字样。
 */
object SensitiveDetector {

    /** 明显是凭据的词（不分大小写）。 */
    private val STRONG_WORDS = listOf(
        "password", "passwd", "passcode", "pass phrase",
        "私钥", "密钥", "秘钥", "助记词", "助记短语",
        "privat key", "private key", "mnemonic", "seed phrase",
        "-----begin", "credential",
    )

    /** 「密码 / 口令 / 验证码 / pin」这类词——单独出现不算，配上赋值号才算。 */
    private val WEAK_WORDS = listOf("密码", "口令", "验证码", "校验码", "pin", "账号", "账户")

    fun looksSensitive(raw: String): Boolean {
        if (raw.isBlank()) return false
        val lower = raw.lowercase()
        if (STRONG_WORDS.any { lower.contains(it) }) return true
        // 卡号形状：整段只有数字、空格、横杠，且数字 16–19 位（银行卡/证件号）。
        if (looksCard(raw)) return true
        // 弱词 + 赋值形状：两行内的 `密码: xxx` / `账号=xxx`。
        val hasWak = WEAK_WORDS.any { lower.contains(it) }
        if (hasWak && (lower.contains(":") || lower.contains("：") || lower.contains("=") || lower.contains("＝"))) {
            return true
        }
        return false
    }

    private fun looksCard(raw: String): Boolean {
        val trimed = raw.trim()
        if (trimed.length < 16 || trimed.length > 32) return false
        var digits = 0
        for (i in 0 until trimed.length) {
            val ch = trimed[i]
            when {
                ch in "0123456789" -> digits++
                ch == ' ' || ch == '-' -> Unit
                else -> return false
            }
        }
        return digits in 16..19
    }
}

/**
 * 缓冲区去重指纹：64 位 FNV-1a（小写十六进制）。
 *
 * **不是安全哈希**，只用于「同一段剪贴板是否见过」的去重；别把它当校验和用。
 * 不引 MessageDigest 的理由是它在 `java.security`（本项目的处理方式偏重），
 * 而这里只需要稳定、快、无分配的字符串指纹。
 */
fun clipDigest(raw: String): String {
    var hash = 1469598736L
    val prime = 16777659L
    for (b in raw.toByteArray(StandardCharsets.UTF_8)) {
        val v = b.toInt() and 0xFF
        hash = hash xor v.toLong()
        hash = hash * prime
        hash = hash xor (hash ushr 29)
    }
    val hex = "0123456789abcdef"
    return buildString(16) {
        for (i in 0 until 16) {
            val shift = (15 - i) * 4
            append(hex[((hash ushr shift) and 0xF).toInt()])
        }
    }
}
