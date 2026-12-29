package dev.lumen.note.core.capture

import dev.lumen.note.core.auth.CaptureAuth
import dev.lumen.note.core.auth.CaptureCaller
import dev.lumen.note.core.model.CaptureContext
import dev.lumen.note.core.model.CaptureInput
import dev.lumen.note.core.model.CaptureTarget
import dev.lumen.note.core.model.ContentModule
import dev.lumen.note.core.model.FeedRepository
import dev.lumen.note.core.model.Ids
import dev.lumen.note.core.model.ItemGroupRepository
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.core.model.ItemRepository
import dev.lumen.note.core.model.ModuleRegistry
import dev.lumen.note.core.schedule.CaptureScheduler
import dev.lumen.note.core.schedule.CaptureStatistics

/**
 * 唯一写入口（[[D-005]] §4.1 / 不变量 2）。
 *
 * 三个调用方（FAB、系统分享、应用内粘贴）都必须走这里。原因不是「规范好看」，
 * 而是这四条逻辑一旦各写一份，很快就会不一致：
 * 生成 traceId、判定输入类型、链接去重、决定写哪个模块。
 *
 * 本类**不做**以下事，各有归属：
 * - 不解析原文 → [UrlDetector]；
 * - 不碰界面状态 → ViewModel；
 * - 不抓网页 → 2.0 的 `TaskWorker` + `TaskQueue`（本类只写 `PENDING` 占位行）；
 * - 不排后台任务 → 调度面 [CaptureScheduler]（P7 从 `onLinkSaved` 回调提成接口）；
 * - 不记账 → 统计面 [CaptureStatistics]（P7）。
 *
 * **P7 拆两件**：含 URL 的输入不再把文字塞进 URL 条目的 `sharedText`（那是一个条目），
 * 而是走 [UrlDetector.Result.AsSplit] 拆成「文字便签 + URL 条目」两条独立条目。
 * 两条共用一个 traceId（同一次捕获），`Result.Saved.itemId` 是 URL 条目、
 * `noteId` 是文字便签；只有纯文字 / 纯链接时 `noteId` 为 null（老行为不变）。
 */
class CaptureService(
    private val modules: ModuleRegistry<ContentModule>,
    private val items: ItemRepository,
    /** 默认盒子。由调用方从 DataStore 读，为 null 表示未分类。 */
    private val defaultCategoryId: suspend () -> String? = { null },
    private val now: () -> Long = System::currentTimeMillis,
    /** 调度面（P7）。null = 不排任何后台活（只想测写入的用例）。 */
    private val scheduler: CaptureScheduler? = null,
    /** 统计面（P7）。null = 不记账。 */
    private val statistics: CaptureStatistics? = null,
    /**
     * 生命周期门（P7）：只有 `ModuleHost` 里 ACTIVE 的模块才会被分派。
     * 默认全开（纯逻辑用例不造 ModuleHost）。
     */
    private val isModuleActive: (String) -> Boolean = { true },
    /**
     * P9：订阅信源仓库。RssModule 不再写 items，Feed 的去重也从这里查
     * （`items.findByUrl` 里没有信源）。null = 没有订阅功能（老用例）。
     */
    private val feeds: FeedRepository? = null,
    /**
     * P10：拆分后把「文字便签 ↔ URL 条目」并进同一个关联组。null = 不建组。
     *
     * 为什么是 `join` 而不是 `link`：边会成环（`a-b`、`b-c`、`c-a`，[[D-006]] K53）；
     * 组是集合，结构上无环。
     */
    private val groups: ItemGroupRepository? = null,
) {

    sealed interface Result {
        /**
         * 新建成功。[noteId] 非空 = 这次含 URL 的输入另拆出了一条文字便签（P7）。
         * [feed] = 这次保存的是一个订阅信源（P9：id 是 sourceId，不是 itemId）。
         */
        data class Saved(
            val itemId: String,
            val noteId: String? = null,
            val feed: Boolean = false,
        ) : Result

        /** 链接已存在，没新建。[noteId] 非空 = 文字便签仍是新建的（P7）。 */
        data class Duplicate(
            val itemId: String,
            val noteId: String? = null,
            val feed: Boolean = false,
        ) : Result

        /** 输入为空。 */
        data object Empty : Result

        /** 被拒绝或失败，[reason] 已是可以直接展示的一句话。 */
        data class Failed(val reason: String) : Result
    }

    /**
     * 从原始文本提交。这是 UI 唯一需要调的方法。
     *
     * 判定失败（超长、非 http）时不抛异常，返回 [Result.Failed]——
     * 用户输入非法是正常路径，不是程序缺陷。
     *
     * [destination]（P9）：用户正停在某个盒子里新建 → 显式落进那个盒子，不再「默认到未分类」。
     * null = 老行为（用 DataStore 里的默认盒子）。
     */
    suspend fun submitText(
        raw: String,
        sourceApp: String? = null,
        caller: CaptureCaller = CaptureCaller.UI,
        destination: CaptureTarget? = null,
    ): Result {
        if (!CaptureAuth.isAllowed(caller)) return failed("这个入口没有写入许可")
        val result = when (val detected = UrlDetector.detect(raw, sourceApp)) {
            UrlDetector.Result.Empty -> Result.Empty
            is UrlDetector.Result.Rejected -> Result.Failed(detected.reason)
            is UrlDetector.Result.AsText -> submit(detected.input, destination)
            is UrlDetector.Result.AsLink -> submit(detected.input, destination)
            is UrlDetector.Result.AsFeed -> submit(detected.input, destination)
            is UrlDetector.Result.AsSplit -> submitSplit(detected.text, detected.target, destination)
        }
        record(result, splitNote = result is Result.Saved && result.noteId != null)
        return result
    }

    /**
     * 显式按「便签」提交，**跳过 [UrlDetector]**。
     *
     * 供便签编辑器使用：用户点的是「写便签」，哪怕正文第一行是链接，也不该被改成网页条目。
     * 仍然走本类而不是直接调仓库，是为了保住不变量 2——traceId、去重、模块分派只有一处实现。
     */
    suspend fun submitNote(
        text: String,
        sourceApp: String? = null,
        caller: CaptureCaller = CaptureCaller.EDITOR,
        destination: CaptureTarget? = null,
    ): Result {
        if (!CaptureAuth.isAllowed(caller)) return failed("这个入口没有写入许可")
        if (text.isBlank()) return Result.Empty
        val result = submit(CaptureInput.Text(text, sourceApp), destination)
        record(result)
        return result
    }

    /**
     * 提交已判定好的输入。
     *
     * 去重只对链接做：同一条 URL 反复收藏没有意义，但同一段文字反复记（比如每天写同一句
     * 待办）是人的正常行为，不该拦。
     */
    suspend fun submit(input: CaptureInput, destination: CaptureTarget? = null): Result {
        if (input is CaptureInput.Link) {
            val existing = items.findByUrl(input.url)
            if (existing != null) return Result.Duplicate(existing.id)
        }
        if (input is CaptureInput.Feed) {
            // P9：信源在 feed_sources 里，不在 items 里 → 去重走 feeds。
            val existing = feeds?.findSourceByUrl(input.url)
            if (existing != null) return Result.Duplicate(existing.id, feed = true)
        }

        val module = modules.firstMatch { isModuleActive(it.id) && it.canHandle(input) }
            ?: return Result.Failed("没有模块能处理这种内容")

        val traceId = Ids.newTraceId()
        val at = now()
        // 必须先在协程体内取值：匿名对象的属性初始化处不是挂起点，
        // 直接在那里调 suspend 函数会报 NON_LOCAL_SUSPENSION_POINT。
        val categoryId = categoryIdOf(destination)
        val ctx = contextOf(at, traceId, categoryId)

        return try {
            val itemId = module.create(input, ctx)
            // 先落库，再排抓取：链接进库是本分，抓正文是增强。
            // 顺序反过来的话，抓取失败会让「这条链接到底存下来没有」变成一个说不清的问题。
            schedule(itemId, kindOf(input), traceId)
            Result.Saved(itemId, feed = input is CaptureInput.Feed)
        } catch (t: Throwable) {
            // 模块实现里抛出的异常（磁盘满、主键冲突）不该冒到 UI 变成崩溃。
            // 具体原因进日志，用户看到一句人话。
            logFailure(traceId, module.id, input, t)
            Result.Failed(t.message?.takeIf { it.isNotBlank() } ?: "保存失败，请重试")
        }
    }

    /** 显式 destination 优先（停在盒子里新建）；否则回落到 DataStore 的默认盒子。 */
    private suspend fun categoryIdOf(destination: CaptureTarget?): String? =
        if (destination != null) destination.categoryId else defaultCategoryId()

    /**
     * 含 URL 文本的「拆两件」（P7）。
     *
     * 先把**文字便签**写进去（它才是用户丢进来的那段话），再写 URL 条目并排抓取。
     * 链接已经存过时**不丢文字**：仍写文字便签，返回 `Duplicate(existing.id, noteId)`
     * ——P7 之前这里会整个返回 Duplicate，用户写的字就没了。
     *
     * P9/P10：拆开的两条并进同一个关联组 —— 用户说的「这一种是自动关联文档」。
     * 并组失败不炸捕获：两条已经存下了，组是一次增强。
     */
    private suspend fun submitSplit(
        text: CaptureInput.Text,
        target: CaptureInput,
        destination: CaptureTarget? = null,
    ): Result {
        val traceId = Ids.newTraceId()
        val at = now()
        val categoryId = categoryIdOf(destination)
        val ctx = contextOf(at, traceId, categoryId)

        val noteModule = modules.firstMatch { isModuleActive(it.id) && it.canHandle(text) }
            ?: return Result.Failed("没有模块能处理文字便签")
        val noteId = try {
            noteModule.create(text, ctx)
        } catch (t: Throwable) {
            logFailure(traceId, noteModule.id, text, t)
            return Result.Failed(t.message?.takeIf { it.isNotBlank() } ?: "文字便签保存失败")
        }

        val existing = when (target) {
            is CaptureInput.Link -> items.findByUrl(target.url)?.id
            is CaptureInput.Feed -> feeds?.findSourceByUrl(target.url)?.id
            else -> null
        }
        if (existing != null) return Result.Duplicate(existing, noteId, feed = target is CaptureInput.Feed)

        val targetModule = modules.firstMatch { isModuleActive(it.id) && it.canHandle(target) }
            ?: return Result.Failed("没有模块能处理这种链接")
        return try {
            val linkId = targetModule.create(target, ctx)
            schedule(linkId, kindOf(target), traceId)
            val joined = groups?.join(listOf(noteId, linkId), at)
            if (joined?.isFailure == true) {
                android.util.Log.w(
                    "Shiguang/Capture",
                    "自动并组失败 trace=$traceId note=$noteId link=$linkId",
                    joined.exceptionOrNull(),
                )
            }
            Result.Saved(linkId, noteId, feed = target is CaptureInput.Feed)
        } catch (t: Throwable) {
            logFailure(traceId, targetModule.id, target, t)
            Result.Failed(t.message?.takeIf { it.isNotBlank() } ?: "保存失败，请重试")
        }
    }

    private fun contextOf(at: Long, traceId: String, categoryId: String?): CaptureContext =
        object : CaptureContext {
            override val now: Long = at
            override val traceId: String = traceId
            override val categoryId: String? = categoryId
            override fun newItemId(): String = Ids.newItemId()
        }

    private fun kindOf(input: CaptureInput): ItemKind = when (input) {
        is CaptureInput.Text -> ItemKind.NOTE
        is CaptureInput.Link -> ItemKind.WEB
        is CaptureInput.Feed -> ItemKind.RSS
    }

    private suspend fun schedule(itemId: String, kind: ItemKind, traceId: String) {
        val s = scheduler ?: return
        // 入队失败不影响「已保存」这个结果：条目已经在库里了，
        // 用户重开详情页点「重试」还能再排一次。
        runCatching { s.onCaptured(itemId, kind, traceId) }.onFailure {
            android.util.Log.w("Shiguang/Capture", "入队抓取失败 trace=$traceId item=$itemId", it)
        }
    }

    private fun record(result: Result, splitNote: Boolean = false) {
        val s = statistics ?: return
        val outcome = when (result) {
            is Result.Saved -> CaptureStatistics.Outcome.SAVED
            is Result.Duplicate -> CaptureStatistics.Outcome.DUPLICATE
            is Result.Failed -> CaptureStatistics.Outcome.FAILED
            Result.Empty -> CaptureStatistics.Outcome.EMPTY
        }
        s.record(outcome, splitNote)
    }

    private fun failed(reason: String): Result.Failed = Result.Failed(reason)

    private fun logFailure(traceId: String, moduleId: String, input: CaptureInput, t: Throwable) {
        android.util.Log.e(
            "Shiguang/Capture",
            "提交失败 trace=$traceId module=$moduleId input=${input::class.simpleName}",
            t,
        )
    }
}
