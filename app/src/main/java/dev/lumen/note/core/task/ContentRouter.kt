package dev.lumen.note.core.task

import dev.lumen.note.core.model.Task
import dev.lumen.note.core.model.TaskKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 2.0 · B4：内容路由 —— `kind + payload.contentType → Processor`。
 *
 * 调用方（[TaskQueue]）不再写 `when (kind)` 瀑布，只问一句 [resolve]：
 * 先看 [Task.kind]，再从 payload 这段 JSON 里读 `contentType` 字段，查路由表。
 * 同一 kind 可以有多个 contentType（比如 FETCH 的网页 / 订阅条目），
 * 同一 contentType 在不同 kind 下互不干扰。
 *
 * payload 不是 JSON 对象、没有 `contentType` 字段或该字段不是字符串 → 返回 null（不抛）。
 */
class ContentRouter(routes: List<Route> = emptyList()) {

    /** 一条路由 = (kind, payload 里的 contentType) → Processor。 */
    data class Route(val kind: TaskKind, val contentType: String, val processor: Processor)

    private val table: Map<Pair<TaskKind, String>, Processor> =
        routes.associate { (it.kind to it.contentType) to it.processor }

    fun resolve(kind: TaskKind, payload: String): Processor? {
        val contentType = contentTypeOf(payload) ?: return null
        return table[kind to contentType]
    }

    fun resolve(task: Task): Processor? = resolve(task.kind, task.payload)

    companion object {
        /** 从 JSON 字符串里读 `contentType`；读不到 / 不是字符串 → null。 */
        fun contentTypeOf(payload: String): String? {
            val obj = runCatching { Json.parseToJsonElement(payload) as? JsonObject }.getOrNull() ?: return null
            val raw = obj["contentType"] as? JsonPrimitive ?: return null
            return if (raw.isString) raw.content else null
        }
    }
}
