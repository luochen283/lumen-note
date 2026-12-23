package dev.lumen.note.core.model

import java.security.SecureRandom
import java.util.UUID

/**
 * id 生成。
 *
 * 条目 id 用 **UUIDv7**（RFC 9562）：前 48 位是毫秒时间戳，所以
 * **按 id 排序就等于按创建时间排序**。这点很实用——列表排序不必再额外加一列索引，
 * 分页 keyset 也可以直接用 id 当游标（[[D-005]] §3.1）。
 *
 * 同一毫秒内用 12 位计数器保证单调，计数器用完就借下一秒。
 * 不用 `UUID.randomUUID()`（v4）：它是纯随机，排序无意义。
 */
object Ids {

    private val random = SecureRandom()
    private var lastMillis = 0L
    private var counter = 0

    @Synchronized
    fun newItemId(): String {
        var millis = System.currentTimeMillis()
        if (millis > lastMillis) {
            lastMillis = millis
            counter = 0
        } else {
            millis = lastMillis
            counter += 1
            if (counter > 0x0FFF) {
                // 12 位计数器满了（单毫秒 4096 条），借下一秒继续，保证严格递增
                lastMillis += 1
                millis = lastMillis
                counter = 0
            }
        }
        val msb = (millis shl 16) or (0x7L shl 12) or counter.toLong()
        // 变体位 10xxxx：最高位必须置 1、次高位保持 0
        val lsb = (random.nextLong() and 0x3FFF_FFFF_FFFF_FFFFL) or Long.MIN_VALUE
        return UUID(msb, lsb).toString()
    }

    /** 8 位短 id，贯穿一次采集的所有日志与 attempt 行（[[D-005]] §9）。 */
    fun newTraceId(): String {
        val bytes = ByteArray(4)
        random.nextBytes(bytes)
        return buildString(8) {
            bytes.forEach { b -> append(HEX[(b.toInt() ushr 4) and 0x0F]); append(HEX[b.toInt() and 0x0F]) }
        }
    }

    private const val HEX = "0123456789abcdef"
}
