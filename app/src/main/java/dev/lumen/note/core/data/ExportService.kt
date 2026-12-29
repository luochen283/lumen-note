package dev.lumen.note.core.data

/**
 * 一次导出的产物。
 *
 * 放界面需要的五项：文本、条数、是否被截断、总数。
 * 刻意不把 [ExportDocument] 暴露出去——它是内部结构，会跟着字段变化，而界面只关心这几项。
 * 让 `ExportService` 的公开签名里出现内部类型，编译期直接报
 * `'public' property exposes its 'internal' type`：这条边界是编译器强制的，不靠自觉。
 */
data class ExportResult(
    /** 完整的 JSON 文本，可直接写入 SAF 给出的 Uri。 */
    val json: String,
    val itemCount: Int,
    val categoryCount: Int,
    /**
     * 条目超过 [ExportService.EXPORT_ITEM_LIMIT]，只导出了前面的部分。
     *
     * 必须让用户看到：一份「少了 3000 条」的备份如果显示「导出成功」，
     * 用户会以为已经备全，等真需要恢复时才发现——那时已经没法补了。
     */
    val truncated: Boolean,
    /**
     * 库里**总共**多少条（不只是导出的那部分）。
     *
     * 「截断不再静默」的第二种做法：保留 5000 上限，但把「共 N 条，只导出前 5000」
     * 说清楚（用 [db.itemDao().countAll()] 取）。不截断时 == [itemCount]。
     */
    val totalItemCount: Int = itemCount,
) {
    /** 给界面直接用的一句截断提示；没截断时为 null。 */
    val truncationNote: String?
        get() = if (truncated) "共 $totalItemCount 条，只导出前 $itemCount 条" else null
}

/**
 * 一次导出的内部快照（payload + 截断信息）。
 *
 * 抽出来是为了让「读库」与「编码」各自能测，而不用为编码断言去建一个 Room。
 */
internal data class ExportSnapshot(
    val payload: ExportPayload,
    val truncated: Boolean,
    val totalItemCount: Int,
)

/**
 * 导出装配（[[D-005]] §7.2，2.0 · B1 升级到 v2）。
 *
 * 只做一件事：把三张表读出来拼成 [ExportPayload]，再交给 [ExportJson] 编成 v2 文档。
 * 这样拆是为了让「读库」与「编码」各自能测，而不用为编码断言去建一个 Room。
 *
 * 为什么不走 `ItemRepository.observeRecent()`：它有 `LIMIT 300` 且只给未删除条目——
 * 用它做导出会**静默地只备份前 300 条**，用户以为备份完了，实际少了一大半。
 * 所以这里用专门的 DAO 查询，并且用「多取一条」来检测截断（见 [buildSnapshot]）。
 *
 * 全部方法是 `suspend` 且阻塞在调用方线程上：调用方负责放到 `Dispatchers.IO`，
 * 与 `SnapshotStore` 的约定一致。
 */
class ExportService(private val db: ShiguangDatabase) {

    /**
     * 读全量快照、组装并编码。这是界面唯一需要调的方法。
     *
     * 编码放在这里而不是让界面自己调 [ExportJson]：那样界面就要拿到 [ExportDocument]，
     * 而它是 internal——公开它等于把内部字段名变成对外契约。
     */
    suspend fun exportJson(exportedAt: Long): ExportResult {
        val snapshot = buildSnapshot()
        val document = ExportJson.buildDocument(exportedAt, snapshot.payload)
        return ExportResult(
            json = ExportJson.encodeDocument(document),
            itemCount = snapshot.payload.items.size,
            categoryCount = snapshot.payload.categories.size,
            truncated = snapshot.truncated,
            totalItemCount = snapshot.totalItemCount,
        )
    }

    /**
     * 读全量快照并组装。
     *
     * 多取一条（`limit + 1`）来判断是否被截断，而不是先 `COUNT(*)` 再查：
     * 两次查询之间可能刚好插了一条，两个数字就对不上，而多取一条的判据永远自洽。
     *
     * 截断时再 `countAll()` 一次拿总数：只有这样界面才能说出「共 N 条，只导出前 5000」，
     * 而不是含糊的「已达上限」。
     */
    internal suspend fun buildSnapshot(): ExportSnapshot {
        val rows = db.itemDao().allForExport(EXPORT_ITEM_LIMIT + 1)
        val truncated = rows.size > EXPORT_ITEM_LIMIT
        val payload = ExportPayload(
            categories = db.categoryDao().all().map(CategoryEntity::toExportCategory),
            items = rows.take(EXPORT_ITEM_LIMIT).map(ItemEntity::toExportItem),
            classifierRules = db.classifierRuleDao().all().map(ClassifierRuleEntity::toExportRule),
        )
        return ExportSnapshot(
            payload = payload,
            truncated = truncated,
            totalItemCount = if (truncated) db.itemDao().countAll() else payload.items.size,
        )
    }

    companion object {
        /**
         * 单次导出上限。
         *
         * 不是「够用就好」的估计，是内存闸：5000 条 × 平均 2 KB 正文 ≈ 10 MB，
         * 编码成 JSON 时还要再占一份（`prettyPrint` 会更多），低端机上已经接近危险线。
         * 真到了这个量级，正确的做法是流式分片导出，而不是把上限调大。
         */
        const val EXPORT_ITEM_LIMIT = 5000
    }
}
