package dev.lumen.note.core.data

import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * 快照文件的唯一读写口（[[D-005]] §3.7 / §5.4 / §7.2）。
 *
 * 安全与一致性要求，逐条对应实现：
 *
 * 1. **路径只由校验过的 itemId 拼**。`itemId` 必须整体匹配 UUID 形状，
 *    否则直接拒绝。这条挡的是 `../../` 穿越与 Windows 保留名（`CON`、`NUL`）。
 * 2. **原子写**：先写 `<id>.html.tmp` → 算 sha256 → 用 `ATOMIC_MOVE` 换成正式名。
 *    任一步失败都删掉 `.tmp`，绝不留下半截文件被当成好快照。
 * 3. **单文件 4 MiB 上限**：这是最后一道闸。真正的限流在 P4 的抓取管线里（流式计数），
 *    这里再挡一次，是因为写盘是「已经花掉内存之后」的动作，放过它就等于放过 OOM。
 * 4. **总量配额 + LRU**：由调用方按 `capturedAt` 提供年龄，删文件但**保留 DB 行**，
 *    详情页据此显示「快照已清理，可重新抓取」。
 *
 * 全部方法都是阻塞 IO，调用方负责放到 `Dispatchers.IO`。
 */
class SnapshotStore(private val dir: File) {

    /** 一次成功落盘的产物。`sha256` 为小写十六进制全量 64 位。 */
    data class Ref(
        val fileName: String,
        val sha256: String,
        val bytes: Long,
    )

    data class PruneReport(
        val deletedCount: Int,
        val freedBytes: Long,
        val remainingBytes: Long,
    )

    /**
     * [maxBytes] 默认是 [MAX_SNAPSHOT_BYTES]（4 MiB）；P7 起可由设置里的「单快照上限」传下来。
     * 传进来的值由调用方（`FetchPipeline`）从 `SnapshotLimits` 取。
     */
    fun write(itemId: String, html: String, maxBytes: Long = MAX_SNAPSHOT_BYTES): Result<Ref> {
        if (!isValidItemId(itemId)) {
            return Result.failure(IllegalArgumentException("itemId 非法，拒绝拼路径：$itemId"))
        }
        val bytes = html.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size > maxBytes) {
            return Result.failure(
                IllegalArgumentException("快照 ${bytes.size} 字节，超过 $maxBytes 字节上限")
            )
        }

        val fileName = fileNameOf(itemId)
        val target = File(root(), fileName)
        val temp = File(root(), "$fileName.tmp")

        return try {
            if (!root().exists() && !root().mkdirs()) {
                return Result.failure(java.io.IOException("无法创建快照目录：${root().absolutePath}"))
            }
            FileOutputStream(temp).use { out ->
                out.write(bytes)
                out.flush()
                // fsync：不刷盘的话，掉电后可能得到一个长度对但内容是空块的文件。
                out.fd.sync()
            }
            val sha = sha256(bytes)
            moveReplacing(temp, target)
            Result.success(Ref(fileName = fileName, sha256 = sha, bytes = bytes.size.toLong()))
        } catch (t: Throwable) {
            // 半成品必须清掉，否则下次会被当成「已有快照」直接读。
            runCatching { temp.delete() }
            Result.failure(t)
        }
    }

    /**
     * 读回快照。
     *
     * [expectedSha256] 非空时校验内容；不符视为损坏并失败——静默返回坏内容比报错更糟，
     * 因为 UI 会把它当成正常页面展示（[[D-005]] §7.2）。
     */
    fun read(itemId: String, expectedSha256: String?): Result<String> {
        if (!isValidItemId(itemId)) {
            return Result.failure(IllegalArgumentException("itemId 非法：$itemId"))
        }
        val file = File(root(), fileNameOf(itemId))
        if (!file.isFile) {
            return Result.failure(java.io.FileNotFoundException("快照不存在：${file.name}"))
        }
        return try {
            val bytes = file.readBytes()
            if (expectedSha256 != null && !sha256(bytes).equals(expectedSha256, ignoreCase = true)) {
                return Result.failure(java.io.IOException("快照校验不符，可能已损坏：${file.name}"))
            }
            Result.success(String(bytes, StandardCharsets.UTF_8))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun delete(itemId: String): Boolean {
        if (!isValidItemId(itemId)) return false
        return runCatching { File(root(), fileNameOf(itemId)).delete() }.getOrDefault(false)
    }

    /** 当前快照总字节数。设置页「存储用量」用它。 */
    fun usageBytes(): Long = listSnapshotFiles().sumOf { it.length() }

    fun count(): Int = listSnapshotFiles().size

    /**
     * 超配额时按最旧优先删，删到总量不超 [quotaBytes] 为止。
     *
     * [capturedAtOf] 由调用方（持有 DB 的仓库）提供 `itemId → capturedAt`；
     * 查不到时退回文件的 `lastModified`。**不删 DB 行**——行还在，详情页才好提示可重抓。
     */
    fun prune(quotaBytes: Long, capturedAtOf: (String) -> Long? = { null }): PruneReport {
        val files = listSnapshotFiles()
        var total = files.sumOf { it.length() }
        if (total <= quotaBytes) {
            return PruneReport(0, 0L, total)
        }

        var deleted = 0
        var freed = 0L
        files
            .map { file -> file to (capturedAtOf(itemIdOf(file.name)) ?: file.lastModified()) }
            .sortedBy { it.second }
            .forEach { (file, _) ->
                if (total <= quotaBytes) return@forEach
                val size = file.length()
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    total -= size
                    freed += size
                    deleted += 1
                }
            }
        return PruneReport(deleted, freed, total)
    }

    fun root(): File = dir

    private fun listSnapshotFiles(): List<File> =
        dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(SUFFIX) && !it.name.endsWith(".tmp") }
            .orEmpty()

    private fun fileNameOf(itemId: String): String = itemId + SUFFIX

    private fun itemIdOf(fileName: String): String = fileName.removeSuffix(SUFFIX)

    private fun moveReplacing(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            // 某些文件系统（部分网络盘/FAT）不支持原子换名。退回普通替换，
            // 仍然保证「先 tmp 再覆盖」，只是不再保证掉电时二者必居其一。
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    companion object {
        /** 单快照上限 4 MiB（[[D-005]] §3.7）。 */
        const val MAX_SNAPSHOT_BYTES: Long = 4L * 1024 * 1024

        /** 快照总量配额 200 MiB（[[D-005]] §3.7）。 */
        const val QUOTA_BYTES = 200L * 1024 * 1024

        private const val SUFFIX = ".html"

        /**
         * itemId 形状校验：36 位标准 UUID（8-4-4-4-12，小写十六进制 + 连字符）。
         *
         * 用**白名单**而不是黑名单（拒绝 `..`、`/` 之类）：黑名单永远漏，
         * 白名单只放行一批「只可能是我们自己生成的 id」的字符。
         * 同时挡掉 Windows 保留设备名（`CON`、`NUL`、`AUX`…）——它们不含连字符，
         * 长度也不是 36，天然被排除。
         */
        private val UUID_RE = Regex(
            "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$"
        )

        fun isValidItemId(itemId: String): Boolean = UUID_RE.matches(itemId)

        private fun ByteArray.toHex(): String {
            val hex = "0123456789abcdef"
            return buildString(size * 2) {
                for (b in this@toHex) {
                    val v = b.toInt() and 0xFF
                    append(hex[v ushr 4])
                    append(hex[v and 0x0F])
                }
            }
        }
    }
}