package dev.lumen.note

import dev.lumen.note.core.data.SnapshotFormat
import dev.lumen.note.core.data.SnapshotStore
import dev.lumen.note.core.model.Ids
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 快照存储的验收测试（[[D-001]] 里程碑表 P1 判据 ④ ⑤）。
 *
 * 四个必须证明的点：
 * ① 原子写：成功后只有正式文件、没有 `.tmp` 残留；
 * ② 校验：内容被改写后 read 必须失败，而不是把坏内容当正常页面返回；
 * ③ 路径穿越：非法 itemId 一律拒绝，且拒绝时**不产生任何文件**；
 * ④ 配额 LRU：超配额时按最旧优先删，删完总量不超配额，且最新的那份还在。
 *
 * 用临时目录而不是 `filesDir`：这些用例不该把测试产物留在应用私有目录里。
 */
class SnapshotStoreTest {

    private lateinit var tempDir: File
    private lateinit var store: SnapshotStore

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("shiguang-snapshot-test").toFile()
        store = SnapshotStore(File(tempDir, "snapshots"))
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    // ------------------------------------------------------------ ① 原子写

    @Test
    fun `写入成功后只剩正式文件，没有 tmp 残留`() {
        val id = Ids.newItemId()
        val html = "<html><body><p>你好，拾光</p></body></html>"

        val ref = store.write(id, html).getOrThrow()

        assertEquals("$id.html", ref.fileName)
        assertEquals(html.toByteArray(Charsets.UTF_8).size.toLong(), ref.bytes)
        assertEquals("sha256 必须是 64 位十六进制", 64, ref.sha256.length)
        assertTrue(ref.sha256.all { it in "0123456789abcdef" })

        val written = File(store.root(), ref.fileName)
        assertTrue("正式文件应当存在", written.isFile)
        assertEquals(html, written.readText())

        val leftovers = store.root().listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
        assertTrue("原子写失败，留下了临时文件：${leftovers.map { it.name }}", leftovers.isEmpty())
    }

    @Test
    fun `重复写同一 id 会覆盖且 sha256 跟着变`() {
        val id = Ids.newItemId()
        val first = store.write(id, "第一版").getOrThrow()
        val second = store.write(id, "第二版，内容更长一点").getOrThrow()

        assertTrue("内容变了 sha256 必须变", first.sha256 != second.sha256)
        assertEquals("第二版，内容更长一点", File(store.root(), second.fileName).readText())
        assertEquals("同一 id 只应有一个文件", 1, store.count())
    }

    // -------------------------------------------------------------- ② 校验

    @Test
    fun `sha256 不符时读取失败`() {
        val id = Ids.newItemId()
        val ref = store.write(id, "原始内容").getOrThrow()

        assertEquals("原始内容", store.read(id, ref.sha256).getOrThrow())

        // 模拟磁盘损坏 / 外部改写
        File(store.root(), ref.fileName).writeText("被改过的内容")
        val corrupted = store.read(id, ref.sha256)
        assertTrue("内容被改写后必须失败，不能静默返回坏内容", corrupted.isFailure)
    }

    @Test
    fun `不传 sha256 时跳过校验`() {
        val id = Ids.newItemId()
        store.write(id, "内容").getOrThrow()
        assertEquals("内容", store.read(id, expectedSha256 = null).getOrThrow())
    }

    @Test
    fun `读取不存在的快照失败`() {
        val result = store.read(Ids.newItemId(), null)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is java.io.FileNotFoundException)
    }

    @Test
    fun `超过 4 MiB 的快照被拒绝且不落盘`() {
        val id = Ids.newItemId()
        val tooBig = "x".repeat(SnapshotStore.MAX_SNAPSHOT_BYTES.toInt() + 1)

        val result = store.write(id, tooBig)

        assertTrue("超限必须失败", result.isFailure)
        assertEquals("失败时不该留下任何文件", 0, store.count())
        assertFalse(File(store.root(), "$id.html").exists())
    }

    // ------------------------------------------------------- ③ 路径穿越

    @Test
    fun `非法 itemId 一律拒绝且不产生文件`() {
        val bad = listOf(
            "../../etc/passwd",
            "..\\..\\windows\\system32",
            "CON",
            "NUL",
            "not-a-uuid",
            "",
            "0123456789abcdef",
            "01234567-89ab-cdef-0123-456789abcdef/../x",
            "01234567-89AB-CDEF-0123-456789ABCDEF",
        )

        bad.forEach { candidate ->
            assertFalse("应当判为非法：<$candidate>", SnapshotStore.isValidItemId(candidate))
            assertTrue("write 必须拒绝：<$candidate>", store.write(candidate, "<html/>").isFailure)
            assertTrue("read 必须拒绝：<$candidate>", store.read(candidate, null).isFailure)
            assertFalse("delete 必须拒绝：<$candidate>", store.delete(candidate))
        }

        val produced = store.root().listFiles()?.map { it.name }.orEmpty()
        assertTrue("拒绝路径时不该产生任何文件，实际：$produced", produced.isEmpty())
    }

    @Test
    fun `合法 UUID 形状能通过校验`() {
        assertTrue(SnapshotStore.isValidItemId("01234567-89ab-cdef-0123-456789abcdef"))
        assertTrue(SnapshotStore.isValidItemId(Ids.newItemId()))
    }

    // ---------------------------------------------------------- ④ 配额 LRU

    @Test
    fun `超配额时按最旧优先删，最新的一份保留`() {
        // 每份 1000 字节，三份共 3000 字节；配额设 1500，至少要删掉两份。
        val payload = "y".repeat(1000)
        val ids = List(3) { Ids.newItemId() }
        val capturedAt = mapOf(ids[0] to 100L, ids[1] to 200L, ids[2] to 300L)

        ids.forEach { store.write(it, payload).getOrThrow() }
        assertEquals(3, store.count())

        val report = store.prune(quotaBytes = 1500L, capturedAtOf = { capturedAt[it] })

        assertEquals("应当删掉两份", 2, report.deletedCount)
        assertTrue("剩余量必须不超配额", report.remainingBytes <= 1500L)
        assertTrue("最后写的那份必须保留", File(store.root(), "${ids[2]}.html").isFile)
        assertFalse("捕获时间最早的应先被删", File(store.root(), "${ids[0]}.html").exists())
        assertFalse(File(store.root(), "${ids[1]}.html").exists())
        assertEquals(1, store.count())
    }

    @Test
    fun `未超配额时不删任何文件`() {
        val ids = List(2) { Ids.newItemId() }
        ids.forEach { store.write(it, "z".repeat(100)).getOrThrow() }

        val report = store.prune(quotaBytes = 1_000_000L)

        assertEquals(0, report.deletedCount)
        assertEquals(0L, report.freedBytes)
        assertEquals(2, store.count())
    }

    @Test
    fun `查不到 capturedAt 时退回文件修改时间`() {
        val ids = List(2) { Ids.newItemId() }
        // 把第一个文件的修改时间拨到很久以前，模拟「DB 里没有记录」
        ids.forEachIndexed { index, id ->
            store.write(id, "w".repeat(600)).getOrThrow()
            if (index == 0) {
                File(store.root(), "$id.html").setLastModified(1_000_000_000_000L)
            }
            // 拉开时间差，避免两次写落在同一毫秒
            Thread.sleep(20)
        }

        val report = store.prune(quotaBytes = 700L, capturedAtOf = { null })

        assertEquals(1, report.deletedCount)
        assertFalse("最早的那份应被删", File(store.root(), "${ids[0]}.html").exists())
        assertTrue("较新的那份应保留", File(store.root(), "${ids[1]}.html").isFile)
    }

    // ------------------------------------------------------------ 其他约定

    @Test
    fun `delete 删掉文件但不动目录`() {
        val id = Ids.newItemId()
        store.write(id, "内容").getOrThrow()
        assertTrue(store.delete(id))
        assertEquals(0, store.count())
        assertTrue("目录本身不该被删掉", store.root().isDirectory)
        assertFalse("重复删同一份应当返回 false", store.delete(id))
    }

    @Test
    fun `usageBytes 与 count 反映实际占用`() {
        assertEquals(0L, store.usageBytes())
        assertEquals(0, store.count())

        val id = Ids.newItemId()
        val ref = store.write(id, "内容").getOrThrow()

        assertEquals(ref.bytes, store.usageBytes())
        assertEquals(1, store.count())
        assertNotNull(File(store.root(), ref.fileName))
    }

    @Test
    fun `目录不存在时会自动创建`() {
        val id = Ids.newItemId()
        assertFalse("前置条件：目录还不存在", store.root().exists())
        store.write(id, "内容").getOrThrow()
        assertTrue(store.root().isDirectory)
    }

    @Test
    fun `Markdown 快照用 md 后缀，不给文件名也能按现存格式读回`() {
        val id = Ids.newItemId()
        val md = "# 标题\n\n正文"
        val ref = store.write(id, md, format = SnapshotFormat.MARKDOWN).getOrThrow()

        assertEquals("$id.md", ref.fileName)
        assertEquals(SnapshotFormat.MARKDOWN, SnapshotStore.formatOf(ref.fileName))
        assertEquals(SnapshotFormat.HTML, SnapshotStore.formatOf("$id.html"))
        assertEquals(
            "不传 fileName 时找得到 .md",
            md,
            store.read(id, ref.sha256).getOrThrow(),
        )
        assertEquals(md, store.read(id, ref.sha256, ref.fileName).getOrThrow())

        // 1.0.0 的 HTML 仍按 HTML 读。
        val old = Ids.newItemId()
        val oldRef = store.write(old, "<html>旧快照</html>").getOrThrow()
        assertEquals(
            "<html>旧快照</html>",
            store.read(old, oldRef.sha256).getOrThrow(),
        )
    }

    @Test
    fun `同一 id 的 html 与 md 都在时 delete 两种一起清掉`() {
        val id = Ids.newItemId()
        store.write(id, "<html>旧</html>").getOrThrow()
        store.write(id, "# 新", format = SnapshotFormat.MARKDOWN).getOrThrow()

        assertEquals(2, store.count())
        assertTrue(store.delete(id))
        assertEquals(0, store.count())
        assertFalse(File(store.root(), "$id.html").exists())
        assertFalse(File(store.root(), "$id.md").exists())
        assertFalse("临时文件不会被当作快照", SnapshotStore.isValidSnapshotFileName("$id.md.tmp"))
    }

    @Test
    fun `tmp 文件不会被当成正式快照计入统计`() {
        val id = Ids.newItemId()
        store.write(id, "正式内容").getOrThrow()
        // 手工扔一个残留 tmp（模拟上次进程被杀）
        File(store.root(), "$id.html.tmp").writeText("半截")

        assertEquals("tmp 不计入 count", 1, store.count())
        assertEquals("tmp 不计入用量", "正式内容".toByteArray().size.toLong(), store.usageBytes())
        assertEquals("正式内容", store.read(id, null).getOrThrow())
    }
}
