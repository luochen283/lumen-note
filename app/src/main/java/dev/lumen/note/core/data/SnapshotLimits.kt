package dev.lumen.note.core.data

/** 1 MB 的字节数：1024 × 1024，与设置页原本的 `MB` 常量同口径（不是 1000 × 1000）。 */
const val MB: Long = 1024L * 1024L

/**
 * 快照限额（P7：设置里可配，默认 4 MiB 单文件 / 200 MiB 总量）。
 *
 * [maxBytes] 是**单个快照**的字节上限（原来写死 `SnapshotStore.MAX_SNAPSHOT_BYTES`）；
 * [quotaBytes] 是**全部快照**的总额（原来写死 `SnapshotStore.QUOTA_BYTES`）。
 * 用户的话：*「200 兆或者 4 兆，不是二选一，你可以在设置里面配置嘛，默认的话就是 4m」*——
 * 两个都做成偏好，默认值保持原样（4 MiB / 200 MiB）。
 *
 * P17：硬边界与「quota ≥ max × 4」只在 [validateLimits] 里判；**构造器不做任何 require**——
 * `FetchPipelineTest` 还会用 `SnapshotLimits(maxBytes = 100, ...)` 这种小值来验限额生效链。
 */
data class SnapshotLimits(
    val maxBytes: Long = SnapshotStore.MAX_SNAPSHOT_BYTES,
    val quotaBytes: Long = SnapshotStore.QUOTA_BYTES,
    /** 单张快照的硬下限（1 MB）。只作 [validateLimits] 的判据，不参与抓取判断。 */
    val minBytes: Long = 1L * MB,
) {
    companion object {
        /** 单张快照：1–64 MB。 */
        const val MIN_MAX_BYTES: Long = 1L * MB
        const val MAX_MAX_BYTES: Long = 64L * MB

        /** 总配额：16–4096 MB，且必须 ≥ 单张上限 × 4。 */
        const val MIN_QUOTA_BYTES: Long = 16L * MB
        const val MAX_QUOTA_BYTES: Long = 4096L * MB
        const val QUOTA_MULTIPLE: Long = 4L
    }
}

/** [parseLimitInput] 的结果：要么是换算好的字节数，要么是一句中文的拒绝原因。 */
sealed interface LimitInputResult {
    data class Valid(val bytes: Long) : LimitInputResult
    data class Invalid(val reason: String) : LimitInputResult
}

/** 只收 ASCII 数字、无前导 0（0 本身除外）、最多 5 位。 */
private val LIMIT_INPUT_PATTERN = Regex("^(0|[1-9][0-9]{0,4})$")

/**
 * 把一个「MB 数字输入」解析成字节数（P17 B2）。
 *
 * **不自动 trim**：计划正文写「先 trim」，但同一段的判据写「`" 12 "` 要被拒」——两者矛盾，
 * 以判据为准：不 trim，含空白（包括首尾空白）的输入原样判 Invalid（原因里写明「不能包含空格」）。
 *
 * 先正则过滤，再 `toLong()`，再 ×[MB]。全程不 `toDouble()`：4.5 / 1e9 这类输入过不了正则，
 * 不会悄悄变成数；全角数字、逗号、正负号同样过不了 ASCII 正则。0 过得了正则但限额不能是 0，
 * 单独拒绝。硬上下界不在这里判（它分不清「单张」与「总配额」两种边界）——交给 [validateLimits]。
 */
fun parseLimitInput(raw: String): LimitInputResult {
    if (!LIMIT_INPUT_PATTERN.matches(raw)) {
        return LimitInputResult.Invalid(limitInputReason(raw))
    }
    val mb = raw.toLong()
    if (mb == 0L) return LimitInputResult.Invalid("限额必须大于 0")
    return LimitInputResult.Valid(mb * MB)
}

private fun limitInputReason(raw: String): String = when {
    raw.isEmpty() -> "请输入数字（单位 MB）"
    raw.any { it.isWhitespace() } -> "不能包含空格"
    raw.any { it in '０'..'９' } || raw.any { it.isDigit() && it !in '0'..'9' } -> "请用半角阿拉伯数字"
    '.' in raw -> "不支持小数，请填整数（单位 MB）"
    ('e' in raw || 'E' in raw) && raw.any { it.isDigit() } -> "不支持科学计数法，请填整数（单位 MB）"
    ',' in raw || '，' in raw -> "不支持千分位，请填整数（单位 MB）"
    '+' in raw || '-' in raw -> "不支持正负号，请填整数（单位 MB）"
    else -> "只能填 1–5 位整数（单位 MB）"
}

/**
 * 校验一对已经换算成字节的限额（P17 B2）。
 *
 * @return null = 合法；否则是一句可直接给用户看的中文原因。越界就拒绝，**不静默夹紧**。
 *   顺序：单张上下界 → 总配额上下界 → 「总配额 ≥ 单张 × 4」。
 */
fun validateLimits(maxBytes: Long, quotaBytes: Long): String? {
    if (maxBytes < SnapshotLimits.MIN_MAX_BYTES) return "单张上限不能小于 1 MB"
    if (maxBytes > SnapshotLimits.MAX_MAX_BYTES) return "单张上限不能大于 64 MB"
    if (quotaBytes < SnapshotLimits.MIN_QUOTA_BYTES) return "总配额不能小于 16 MB"
    if (quotaBytes > SnapshotLimits.MAX_QUOTA_BYTES) return "总配额不能大于 4096 MB"
    if (quotaBytes < maxBytes * SnapshotLimits.QUOTA_MULTIPLE) {
        val leastQuotaMb = maxBytes * SnapshotLimits.QUOTA_MULTIPLE / MB
        return "总配额至少要是单张上限的 4 倍：单张 ${maxBytes / MB} MB 时至少需要 $leastQuotaMb MB"
    }
    return null
}

/** [validateLimits] 的便捷重载。 */
fun validateLimits(limits: SnapshotLimits): String? = validateLimits(limits.maxBytes, limits.quotaBytes)
