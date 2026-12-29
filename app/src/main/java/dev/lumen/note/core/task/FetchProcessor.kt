package dev.lumen.note.core.task

import dev.lumen.note.core.model.TaskKind
import dev.lumen.note.core.rss.FeedRefreshPipeline
import dev.lumen.note.core.web.FetchPipeline
import dev.lumen.note.core.web.FetchRetry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 2.0 · B4：`TaskKind.FETCH` 的 Processor —— 把统一信封接回旧的 [FetchPipeline]。
 *
 * payload 约定（JSON，由 [payload] 构造）：
 * ```json
 * {"contentType":"web.page","itemId":"…","traceId":"…"}
 * ```
 * - `itemId`：必填，[FetchPipeline.runFor] 只认它；
 * - `traceId`：只用来拼日志/错误文案（管线自己从库里读 item.traceId）。
 *
 * 结果口径沿用 [FetchRetry]（K19）：`Saved` / `ItemGone` 都算成功（`ItemGone` 是正常路径）；
 * 不可重试的失败（4xx、太大、抽不出正文）直接返回 [PermanentTaskFailure]，
 * [TaskQueue] 立刻置 DEAD 不再白耗电；可重试的失败返回普通 failure，交给队列的
 * attempts / 退避 / DEAD 状态机。
 */
class FetchProcessor(private val pipeline: FetchPipeline) : Processor {

    override suspend fun handle(payload: String): Result<Unit> {
        val obj = runCatching { Json.parseToJsonElement(payload) as? JsonObject }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("FETCH payload 不是 JSON 对象"))
        val itemId = (obj["itemId"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return Result.failure(IllegalArgumentException("FETCH payload 缺 itemId"))
        val traceId = (obj["traceId"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "-"

        return when (val outcome = pipeline.runFor(itemId)) {
            FetchPipeline.Outcome.Saved, FetchPipeline.Outcome.ItemGone -> Result.success(Unit)
            is FetchPipeline.Outcome.Failed -> {
                val message = "FETCH 失败 item=$itemId trace=$traceId code=${outcome.code.name} " +
                    "http=${outcome.httpStatus}"
                if (FetchRetry.decide(outcome, attemptsSoFar = 0) == FetchRetry.Decision.GiveUp) {
                    Result.failure(PermanentTaskFailure(message))
                } else {
                    Result.failure(IllegalStateException(message))
                }
            }
        }
    }

    companion object {
        /** payload.contentType 的约定值；[defaultTaskRouter] 用同一条。 */
        const val CONTENT_TYPE = "web.page"

        /** 构造 FETCH 的 payload JSON。 */
        fun payload(itemId: String, traceId: String): String =
            buildJsonObject {
                put("contentType", CONTENT_TYPE)
                put("itemId", itemId)
                put("traceId", traceId)
            }.toString()
    }
}

/**
 * 2.0 · B4：`TaskKind.FETCH` 的 Processor —— 把统一信封接回 [FeedRefreshPipeline]（RSS 信源）。
 *
 * payload 约定（JSON，由 [payload] 构造）：
 * ```json
 * {"contentType":"rss.feed","sourceId":"…","traceId":"…"}
 * ```
 * 内容路由按 `contentType` 把它和网页抓取（[FetchProcessor] 的 `web.page`）分开：
 * 网页抓的是 `items` 的一行，订阅刷新写的是 `feed_sources` / `feed_entries` + 最新快照。
 *
 * 结果口径与之前的 `FeedRefreshWorker` 一致：`Refreshed` / `SourceGone` 算成功，
 * `Failed` 交给 [TaskQueue] 的 attempts/退避/DEAD 状态机。
 */
class FeedRefreshProcessor(private val pipeline: FeedRefreshPipeline) : Processor {

    override suspend fun handle(payload: String): Result<Unit> {
        val obj = runCatching { Json.parseToJsonElement(payload) as? JsonObject }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("RSS 刷新 payload 不是 JSON 对象"))
        val sourceId = (obj["sourceId"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return Result.failure(IllegalArgumentException("RSS 刷新 payload 缺 sourceId"))
        val traceId = (obj["traceId"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "-"

        return when (val outcome = pipeline.refresh(sourceId)) {
            is FeedRefreshPipeline.Outcome.Refreshed,
            FeedRefreshPipeline.Outcome.SourceGone -> Result.success(Unit)
            is FeedRefreshPipeline.Outcome.Failed -> Result.failure(
                IllegalStateException(
                    "RSS 刷新失败 source=$sourceId trace=$traceId message=${outcome.message}"
                )
            )
        }
    }

    companion object {
        /** payload.contentType 的约定值；[defaultTaskRouter] 用同一条。 */
        const val CONTENT_TYPE = "rss.feed"

        /** 构造 RSS 刷新的 payload JSON。 */
        fun payload(sourceId: String, traceId: String): String =
            buildJsonObject {
                put("contentType", CONTENT_TYPE)
                put("sourceId", sourceId)
                put("traceId", traceId)
            }.toString()
    }
}

/** AppContainer 一条式接线：默认路由器（网页抓取 + RSS 刷新）。 */
fun defaultTaskRouter(
    pipeline: FetchPipeline,
    feedPipeline: FeedRefreshPipeline,
): ContentRouter =
    ContentRouter(
        listOf(
            ContentRouter.Route(TaskKind.FETCH, FetchProcessor.CONTENT_TYPE, FetchProcessor(pipeline)),
            ContentRouter.Route(
                TaskKind.FETCH,
                FeedRefreshProcessor.CONTENT_TYPE,
                FeedRefreshProcessor(feedPipeline),
            ),
        )
    )
