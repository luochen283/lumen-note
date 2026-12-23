package dev.lumen.note.core.model

/**
 * 一次成功抓取要写回 `items` 的全部字段（[[D-005]] §5.4）。
 *
 * 打成一个包而不是给 `applyCaptureSuccess` 传八个参数：调用方是 Worker，
 * 参数一多就容易在调用点错位（把 `excerpt` 传到 `siteName` 的位置），
 * 而编译器对同类型参数的位置错误一句话都不会说。
 *
 * [expectedUpdatedAt] 不在这里——它属于「这次写库的前提条件」，不是抓取结果本身。
 */
data class CaptureReport(
    val title: String,
    /** 正文纯文本，已截断到 [MAX_BODY_CHARS]。详情页按 markdown 渲染它。 */
    val body: String,
    val excerpt: String?,
    val siteName: String?,
    val publishedAt: Long?,
    /** 快照文件名（不含目录）。 */
    val snapshotFile: String,
    val snapshotSha256: String,
    val capturedAt: Long,
) {
    companion object {
        /**
         * 正文入库上限 1 MiB 字符（[[D-005]] §7.1）。
         *
         * 用「字符」而不是「字节」：`Text` 列在 SQLite 里存的是 UTF-8 字节，
         * 1 MiB 字符的中文约 3 MiB 字节，仍在单条 SQLite 记录的可承受范围内，
         * 而按字符截断不会把一个多字节字符切成两半。
         */
        const val MAX_BODY_CHARS = 1 shl 20

        /** 摘要上限 200 字：列表里放不下更多，详情页也会截断。 */
        const val MAX_EXCERPT_CHARS = 200
    }
}

/**
 * 一次抓取写库的结果（[[D-005]] §7.3「迟到的旧结果不得覆盖新结果」）。
 *
 * 为什么不用 `Result<Unit>`：这里「成功」有两种完全不同的含义，
 * 用 `Result` 会把它们压平成同一个 `success`，而调用方（Worker 写 attempt 行）
 * 需要区分——「只认领了快照」要在 `capture_attempts` 里记一条不同的说明，
 * 否则下次排查会以为正文也该被更新。
 */
sealed interface CaptureWrite {

    /** 全量写回：标题、正文、摘要、快照全部落库。 */
    data object Written : CaptureWrite

    /**
     * 降级写回：用户在这次抓取期间改过这条，所以只认领快照与 `capturedAt`，
     * `title` / `body` 保持用户写的版本。
     *
     * 这不是失败——快照是有效的，详情页照样能看；只是不覆盖人的输入。
     */
    data object FieldsOnly : CaptureWrite

    /** 条目已不存在（被抓取期间硬删了）。快照文件由调用方清理。 */
    data object ItemGone : CaptureWrite
}
