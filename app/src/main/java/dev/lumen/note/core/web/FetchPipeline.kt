package dev.lumen.note.core.web

import dev.lumen.note.core.data.SnapshotLimits
import dev.lumen.note.core.data.SnapshotStore
import dev.lumen.note.core.model.AttemptStage
import dev.lumen.note.core.model.AttemptStatus
import dev.lumen.note.core.model.CaptureAttempt
import dev.lumen.note.core.model.CaptureLogRepository
import dev.lumen.note.core.model.CaptureReport
import dev.lumen.note.core.model.CaptureWrite
import dev.lumen.note.core.model.ItemRepository
import dev.lumen.note.core.rss.RssParser
import java.nio.charset.StandardCharsets

/**
 * 抓取编排（[[D-005]] §4.3 / §5.4 / §9）。
 *
 * 把「取页 → 抽正文 → 洗并落盘快照 → 写回 DB」串成一条带六个阶段的链，
 * 每个阶段都往 `capture_attempts` 记一行。这是本项目排查的核心：
 * 用户说「这条没存下来」，只看 `traceId` 就能定位卡在哪一阶段、HTTP 几、多少字节。
 *
 * **为什么要有这一层，而不是把逻辑写进 Worker**：
 * Worker 依赖 WorkManager 的运行环境，在 JVM 单测里起不来；
 * 而这里的分支（降级抽取、用户先改过、条目被删、超配额）才是真正容易错的地方。
 * 抽出来之后，`FetchPipelineTest` 可以用 MockWebServer + 真 Room + 临时目录把八类响应全跑一遍，
 * Worker 退化成一个只负责「取 inputData、调这一层、按结果决定重试」的壳。
 *
 * **本类不重试**：重试次数归 Worker（指数退避 30s 起、最多 3 次）。
 * 这里只回答「这次失败值不值得再试」——[Outcome.Failed.retryable]。
 */
class FetchPipeline(
    private val fetcher: PageFetcher,
    private val items: ItemRepository,
    private val snapshots: SnapshotStore,
    private val logs: CaptureLogRepository,
    private val now: () -> Long = System::currentTimeMillis,
    /**
     * 快照限额（P7：设置里可配，默认 4 MiB / 200 MiB）。每次抓取现读一次，
     * 用户改了设置下一条抓取就生效（与 `CaptureService` 的 defaultCategoryId 同一个口径）。
     */
    private val limits: suspend () -> SnapshotLimits = { SnapshotLimits() },
) {

    sealed interface Outcome {

        /** 抓取成功且已写回（含「只认领快照」的降级写）。 */
        data object Saved : Outcome

        /** 条目已经不在库里了（抓取期间被硬删）。快照文件已清理。 */
        data object ItemGone : Outcome

        /** 失败。[httpStatus] 可能为 null（连接没建立）。 */
        data class Failed(
            val code: FetchErrorCode,
            val httpStatus: Int? = null,
        ) : Outcome {
            /** Worker 据此决定是否 `Result.retry()`。5xx 由 [FetchErrorCode.isRetryable] 补判。 */
            val retryable: Boolean get() = code.isRetryable(httpStatus)
        }
    }

    /**
     * 按条目 id 抓取。Worker 只调这一个方法。
     *
     * 条目不存在或没有 url 时**不抛异常**：这条 WorkRequest 可能是几小时前排的，
     * 期间条目被删是正常路径，不是程序缺陷。
     */
    suspend fun runFor(itemId: String): Outcome {
        val item = items.find(itemId) ?: return Outcome.ItemGone
        val url = item.url?.takeIf { it.isNotBlank() }
            ?: return Outcome.Failed(FetchErrorCode.INVALID_URL)
        return run(itemId, url, item.traceId, item.updatedAt)
    }

    /**
     * @param expectedUpdatedAt 发起抓取那一刻的 `updatedAt`，用于「迟到的旧结果不得覆盖新结果」。
     */
    suspend fun run(
        itemId: String,
        url: String,
        traceId: String,
        expectedUpdatedAt: Long,
    ): Outcome {
        val fetchStartedAt = now()
        val limit = limits()
        // 不在这里先写一行 FETCH_START/OK：失败时还会再写一行 FETCH_START/FAILED，
        // 同一个 stage 出现两行，事后要靠数行数才知道走到哪一步。
        // 口径：**FETCH_START 只在取页没成功时出现**（带错误码与耗时）；
        // 取页成功则直接由 FETCH_HTTP 承载状态码与字节数。

        val fetched = fetcher.fetch(url)
        if (fetched is PageFetcher.Outcome.Failure) {
            record(
                itemId, traceId, AttemptStage.FETCH_START, AttemptStatus.FAILED,
                message = fetched.code.name + (fetched.detail?.let { " · $it" } ?: ""),
                httpStatus = fetched.httpStatus,
                startedAt = fetchStartedAt,
            )
            items.markCaptureFailed(itemId, fetched.code.name, fetched.code.userMessage, now())
            return Outcome.Failed(fetched.code, fetched.httpStatus)
        }

        val page = fetched as PageFetcher.Outcome.Success
        record(
            itemId, traceId, AttemptStage.FETCH_HTTP, AttemptStatus.OK,
            message = "HTTP ${page.httpStatus}",
            httpStatus = page.httpStatus,
            bytes = page.bytes,
            startedAt = fetchStartedAt,
        )

        val extractStartedAt = now()
        val extracted = try {
            // P7：订阅源（RSS / Atom）走 RssParser（纯函数），普通页面仍走 Readability 抽取。
            RssParser.extract(page.document) ?: Extractor.extract(page.finalUrl, page.document)
        } catch (t: Throwable) {
            // 抽取库内部崩了（畸形 HTML、正则回溯炸栈）。这属于「取到了但读不出」，
            // 不是程序缺陷意义上的崩溃，所以落一行 EXTRACT/FAILED 后正常失败返回。
            record(
                itemId, traceId, AttemptStage.EXTRACT, AttemptStatus.FAILED,
                message = t.javaClass.simpleName + ": " + (t.message ?: ""),
                startedAt = extractStartedAt,
            )
            items.markCaptureFailed(itemId, FetchErrorCode.EXTRACT_FAILED.name, FetchErrorCode.EXTRACT_FAILED.userMessage, now())
            return Outcome.Failed(FetchErrorCode.EXTRACT_FAILED, page.httpStatus)
        }

        if (extracted.body.isBlank() && extracted.contentHtml.isBlank()) {
            record(
                itemId, traceId, AttemptStage.EXTRACT, AttemptStatus.FAILED,
                message = "正文为空",
                startedAt = extractStartedAt,
            )
            items.markCaptureFailed(itemId, FetchErrorCode.EMPTY_DOCUMENT.name, FetchErrorCode.EMPTY_DOCUMENT.userMessage, now())
            return Outcome.Failed(FetchErrorCode.EMPTY_DOCUMENT, page.httpStatus)
        }

        record(
            itemId, traceId, AttemptStage.EXTRACT,
            if (extracted.degraded) AttemptStatus.DEGRADED else AttemptStatus.OK,
            message = "标题 ${extracted.title.length} 字 · 正文 ${extracted.body.length} 字",
            startedAt = extractStartedAt,
        )

        val snapshotStartedAt = now()
        val html = SnapshotBuilder.build(
            title = extracted.title,
            contentHtml = extracted.contentHtml,
            baseUri = page.finalUrl,
        )
        val written = snapshots.write(itemId, html, limit.maxBytes)
        if (written.isFailure) {
            // 判「超限」必须按字节算，不能按 `html.length`：那是字符数，
            // 一份 2 MB 字符的中文快照是 6 MB 字节，按字符比会判成「磁盘满」，
            // 而用户看到「存储空间不够」去删照片，其实只是页面太大。
            val bytes = html.toByteArray(StandardCharsets.UTF_8).size
            val code = if (bytes > limit.maxBytes) {
                FetchErrorCode.TOO_LARGE
            } else {
                FetchErrorCode.DISK_FULL
            }
            record(
                itemId, traceId, AttemptStage.SNAPSHOT, AttemptStatus.FAILED,
                message = written.exceptionOrNull()?.message ?: code.name,
                startedAt = snapshotStartedAt,
            )
            items.markCaptureFailed(itemId, code.name, code.userMessage, now())
            return Outcome.Failed(code, page.httpStatus)
        }
        val ref = written.getOrThrow()
        record(
            itemId, traceId, AttemptStage.SNAPSHOT, AttemptStatus.OK,
            message = "sha256 ${ref.sha256.take(12)}",
            bytes = ref.bytes,
            startedAt = snapshotStartedAt,
        )

        val saveStartedAt = now()
        val report = CaptureReport(
            title = extracted.title,
            body = extracted.body,
            excerpt = extracted.excerpt,
            siteName = extracted.siteName,
            publishedAt = extracted.publishedAt,
            snapshotFile = ref.fileName,
            snapshotSha256 = ref.sha256,
            capturedAt = saveStartedAt,
        )
        when (val write = items.applyCapture(itemId, report, expectedUpdatedAt, now())) {
            CaptureWrite.Written -> record(
                itemId, traceId, AttemptStage.SAVE, AttemptStatus.OK,
                message = "已写回", startedAt = saveStartedAt,
            )

            CaptureWrite.FieldsOnly -> record(
                itemId, traceId, AttemptStage.SAVE, AttemptStatus.DEGRADED,
                message = "抓取期间条目被改过，只认领快照，不覆盖标题与正文",
                startedAt = saveStartedAt,
            )

            CaptureWrite.ItemGone -> {
                // 行没了，快照成了孤儿。这里必须自己删：没有 DB 行的文件永远不会被配额 LRU 找到
                // 之外的方式清理（prune 靠文件名反查 itemId，行没了就不知道年龄）。
                snapshots.delete(itemId)
                record(
                    itemId, traceId, AttemptStage.SAVE, AttemptStatus.FAILED,
                    message = "条目已被删除，快照已清理", startedAt = saveStartedAt,
                )
                return Outcome.ItemGone
            }
        }

        // 配额收尾。失败不影响本次结果：写成功了，只是清不掉旧文件，下次还会再清。
        snapshots.prune(limit.quotaBytes)

        return Outcome.Saved
    }

    private suspend fun record(
        itemId: String,
        traceId: String,
        stage: String,
        status: String,
        message: String? = null,
        httpStatus: Int? = null,
        bytes: Long? = null,
        startedAt: Long,
    ) {
        val at = now()
        // 写 attempt 失败不能把整次抓取变成失败：这一行的用途是「事后排查」，
        // 而抓取本身已经成功或已经有明确的失败码了。
        runCatching {
            logs.append(
                CaptureAttempt(
                    itemId = itemId,
                    traceId = traceId,
                    stage = stage,
                    status = status,
                    message = message,
                    httpStatus = httpStatus,
                    bytes = bytes,
                    startedAt = startedAt,
                    durationMs = (at - startedAt).coerceAtLeast(0),
                )
            )
        }
    }
}
