package dev.lumen.note

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.lumen.note.core.capture.CaptureService
import dev.lumen.note.core.capture.NoteModule
import dev.lumen.note.core.data.CategoryRepositoryImpl
import dev.lumen.note.core.data.ExportDocument
import dev.lumen.note.core.data.ExportJson
import dev.lumen.note.core.data.ExportService
import dev.lumen.note.core.data.ItemRepositoryImpl
import dev.lumen.note.core.data.ShiguangDatabase
import dev.lumen.note.core.data.SnapshotStore
import dev.lumen.note.core.data.toEntity
import dev.lumen.note.core.design.ByteFormat
import dev.lumen.note.core.model.CategoryRepository
import dev.lumen.note.core.model.Ids
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.core.model.ItemRepository
import dev.lumen.note.core.model.ModuleRegistry
import dev.lumen.note.core.model.SearchPattern
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/**
 * P5 的验收测试（搜索 / 导出 / 回收站清空 / 存储用量可读化）。
 *
 * 分两半，理由不同：
 *
 * - **纯函数**（`SearchPattern`、`ByteFormat`、导出编码）：JVM 直接断言，不碰 Room。
 * - **真 SQL**（搜索的 `ESCAPE '\'`、清空回收站）：必须用真 Room 跑。
 *   转义这件事最容易「纯函数测着对、SQL 里其实没生效」——
 *   `LIKE :pattern ESCAPE '\'` 少写一半，纯函数的断言照样全绿，
 *   而用户搜 `100%` 会搜出一堆无关条目（[[D-006]] K17 那类假绿的近亲）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class P5LayerTest {

    private lateinit var db: ShiguangDatabase
    private lateinit var items: ItemRepository
    private lateinit var categories: CategoryRepository
    private lateinit var snapshotStore: SnapshotStore
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ShiguangDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        tempDir = Files.createTempDirectory("shiguang-p5-test").toFile()
        snapshotStore = SnapshotStore(File(tempDir, "snapshots"))
        items = ItemRepositoryImpl(db, snapshotStore)
        categories = CategoryRepositoryImpl(db)
    }

    @After
    fun tearDown() {
        db.close()
        tempDir.deleteRecursively()
    }

    /**
     * 单个反斜杠字符。
     *
     * 断言的期望值一律用它拼，不在字符串字面量里数反斜杠——`"\\%"` 与 `"\\\\%"`
     * 在屏幕上几乎看不出差别，但一个是「转义后的百分号」，另一个是「两个反斜杠 + 通配符」。
     * 这类断言写错了仍然会绿/红得很自信，是最难发现的一种测试缺陷。
     */
    private val BS = "\\"

    private fun note(
        id: String = Ids.newItemId(),
        title: String = "标题",
        body: String = "正文",
        url: String? = null,
        kind: ItemKind = ItemKind.NOTE,
        createdAt: Long = 1_700_000_000_000,
    ): Item = Item(
        id = id,
        kind = kind,
        title = title,
        body = body,
        url = url,
        createdAt = createdAt,
        traceId = "abcd1234",
    )

    // ------------------------------------------------------- ① 搜索词转义

    @Test
    fun `搜索词里的百分号与下划线被转义成字面量`() {
        // 断言的是「转义后的确切形态」，不是「包含反斜杠」。
        // 期望值一律用 BS 常量拼，不在字面量里数反斜杠——这一点见 BS 的注释。
        assertEquals("%100${BS}%%", SearchPattern.likePattern("100%"))
        assertEquals("%a${BS}_b%", SearchPattern.likePattern("a_b"))
    }

    @Test
    fun `反斜杠先于通配符被转义`() {
        // 用户输入 c\d：反斜杠本身要先变成两个，得到 %c\\d%。
        // 若顺序反了（先处理 %/_ 再处理 \），\% 会被二次转义成 \\%，模式就错了。
        assertEquals("%c${BS}${BS}d%", SearchPattern.likePattern("c\\d"))
        // 混合情形：反斜杠 + 百分号
        assertEquals("%x${BS}${BS}y${BS}%%", SearchPattern.likePattern("x\\y%"))
    }

    @Test
    fun `空白搜索词返回 null 而不是全表模式`() {
        assertNull(SearchPattern.likePattern(""))
        assertNull(SearchPattern.likePattern("   \t\n "))
    }

    @Test
    fun `搜索词两端空白被去掉且超长被截断`() {
        assertEquals("%abc%", SearchPattern.likePattern("  abc  "))
        val long = "a".repeat(SearchPattern.MAX_QUERY_LENGTH + 50)
        val pattern = SearchPattern.likePattern(long)
        assertNotNull(pattern)
        // 前后各一个 %，中间恰好 MAX_QUERY_LENGTH 个 a
        assertEquals(SearchPattern.MAX_QUERY_LENGTH + 2, pattern!!.length)
    }

    // ------------------------------------------- ② 搜真库（ESCAPE 真的生效）

    @Test
    fun `真库搜索把百分号当字面量而不是通配符`() = runTest {
        items.insert(note(title = "完成度 100%", body = "进度正文")).getOrThrow()
        items.insert(note(title = "完成度 1000", body = "另一个正文")).getOrThrow()

        val hits = items.search("100%").first()

        assertEquals("搜 100% 不应把 1000 也搜出来", 1, hits.size)
        assertEquals("完成度 100%", hits.single().title)
    }

    @Test
    fun `真库搜索把下划线当字面量而不是单字符通配`() = runTest {
        items.insert(note(title = "a_b")).getOrThrow()
        items.insert(note(title = "axb")).getOrThrow()

        val hits = items.search("a_b").first()

        assertEquals("下划线必须是字面量，不能匹配任意单字符", 1, hits.size)
        assertEquals("a_b", hits.single().title)
    }

    @Test
    fun `搜索覆盖标题正文与链接且跳过回收站`() = runTest {
        val noteHit = note(title = "无关标题", body = "这里写了 kotlin 协程")
        val webHit = note(
            title = "另一个标题",
            body = "网页正文",
            url = "https://example.com/post",
            kind = ItemKind.WEB,
        )
        val deleted = note(title = "kotlin 在回收站里")
        items.insert(noteHit).getOrThrow()
        items.insert(webHit).getOrThrow()
        items.insert(deleted).getOrThrow()
        items.softDelete(deleted.id, now = 5_000).getOrThrow()

        assertEquals("正文命中", listOf(noteHit.id), items.search("kotlin").first().map { it.id })
        assertEquals("链接命中", listOf(webHit.id), items.search("example").first().map { it.id })
        assertEquals("回收站里的不参与搜索", 0, items.search("回收站").first().size)
    }

    @Test
    fun `空白搜索返回空列表而不是整库`() = runTest {
        items.insert(note()).getOrThrow()
        assertEquals(0, items.search("   ").first().size)
    }

    // ----------------------------------------------------- ③ 清空回收站

    @Test
    fun `清空回收站同时删行与快照文件且不动正常条目`() = runTest {
        val alive = note(title = "活着")
        val gone = note(title = "要清掉的")
        items.insert(alive).getOrThrow()
        items.insert(gone).getOrThrow()

        // 两条都写一份快照：清空只该删回收站那条的文件。
        snapshotStore.write(alive.id, "<html>alive</html>").getOrThrow()
        snapshotStore.write(gone.id, "<html>gone</html>").getOrThrow()
        items.softDelete(gone.id, now = 6_000).getOrThrow()

        val deletedCount = items.purgeRecycleBin().getOrThrow()

        assertEquals("只该清掉回收站里的那一条", 1, deletedCount)
        assertNull("行应当被彻底删掉", items.find(gone.id))
        assertNotNull("正常条目不能被连坐", items.find(alive.id))
        assertFalse(
            "回收站条目的快照文件应当被删掉，否则永久占配额",
            File(snapshotStore.root(), "${gone.id}.html").exists(),
        )
        assertTrue(
            "正常条目的快照必须留着",
            File(snapshotStore.root(), "${alive.id}.html").exists(),
        )
    }

    @Test
    fun `空回收站清空返回 0 且不报错`() = runTest {
        items.insert(note()).getOrThrow()
        assertEquals(0, items.purgeRecycleBin().getOrThrow())
        assertEquals(1, items.count())
    }

    /**
     * P7：回收站 30 天自动清理（用户拍板「是 30 天自动清理，这个就是默认的」）。
     *
     * 边界靠 `deletedAt < now - 30 天`：31 天前的删，29 天前的不删，活着的更不删。
     * 用 `autoPurgeRecycleBin` 这个顶层函数（`ShiguangApp.onCreate` 起的同一个）。
     */
    @Test
    fun `回收站 30 天自动清理只删过期条目`() = runTest {
        val now = 100L * ItemRepository.DAY_MILLIS
        val old = note(title = "过期")
        val fresh = note(title = "还没过期")
        val alive = note(title = "活着")
        listOf(old, fresh, alive).forEach { items.insert(it).getOrThrow() }
        items.softDelete(old.id, now = now - 31L * ItemRepository.DAY_MILLIS).getOrThrow()
        items.softDelete(fresh.id, now = now - 29L * ItemRepository.DAY_MILLIS).getOrThrow()
        snapshotStore.write(old.id, "<html>old</html>").getOrThrow()

        val swept = autoPurgeRecycleBin(items, now)

        assertEquals("只该清掉 31 天前那条", 1, swept)
        assertNull(items.find(old.id))
        assertNotNull(items.find(fresh.id))
        assertNotNull(items.find(alive.id))
        assertFalse(File(snapshotStore.root(), "${old.id}.html").exists())
    }

    // ------------------------------------------------------------ ④ 导出

    @Test
    fun `导出 JSON 能原样读回难缠字符`() = runTest {
        // 这一段刻意塞满「手写转义会翻车」的字符：引号、反斜杠、换行、制表符、emoji。
        val trickyBody = "他说\"好\"，路径 C:\\tmp\\x，换行\n第二段，制表\t，emoji 🎉 与 \u0007 响铃"
        val item = note(title = "导出样本", body = trickyBody)
        items.insert(item).getOrThrow()
        val cat = categories.create("灵感", null, now = 1_000).getOrThrow()

        val result = ExportService(db).exportJson(exportedAt = 9_000)

        assertEquals(1, result.itemCount)
        assertEquals(1, result.categoryCount)
        assertFalse("只有一条，不该判定为截断", result.truncated)

        // 用真反序列化验证，而不是「JSON 里包含某个子串」：
        // 后者对「转义写错但恰好没破坏结构」的情形无感。
        // 2.0 · B1：v2 文档（schema 2）——外层多 app/counts/sha256/payload。
        val decoded = Json { ignoreUnknownKeys = true }.decodeFromString<ExportDocument>(result.json)
        assertEquals(2, decoded.schema)
        assertEquals("1970-01-01T00:00:09Z", decoded.exportedAt)
        assertEquals(trickyBody, decoded.payload.items.single().body)
        assertEquals(item.title, decoded.payload.items.single().title)
        assertEquals(cat.id, decoded.payload.categories.single().id)
        assertEquals(decoded.sha256, ExportJson.payloadSha256(decoded.payload))
    }

    @Test
    fun `条目超过导出上限时截断并显式标记`() = runTest {
        // 上限是内存闸，不是「够用就好」。多取一条（limit + 1）来判截断，
        // 这一条被截掉的记录必须在导出结果里标出来，否则用户以为备份是全的。
        val over = ExportService.EXPORT_ITEM_LIMIT + 1
        repeat(over) { index ->
            // 直接走 DAO：5001 次仓库加锁与 Result 包装没有必要，这里验的是导出截断。
            db.itemDao().insert(note(title = "T$index", body = "B").toEntity())
        }

        val result = ExportService(db).exportJson(exportedAt = 1)

        assertEquals(ExportService.EXPORT_ITEM_LIMIT, result.itemCount)
        assertTrue("超过上限必须标 truncated，界面据此提示用户", result.truncated)
        assertEquals("截断不再静默：要给总数，能说出「共 N 条，只导出前 5000」", over, result.totalItemCount)
    }

    @Test
    fun `导出包含回收站条目并保留删除时间`() = runTest {
        val alive = note(title = "活着")
        val deleted = note(title = "删掉的")
        items.insert(alive).getOrThrow()
        items.insert(deleted).getOrThrow()
        items.softDelete(deleted.id, now = 7_000).getOrThrow()

        val result = ExportService(db).exportJson(exportedAt = 8_000)
        val decoded = Json { ignoreUnknownKeys = true }.decodeFromString<ExportDocument>(result.json)

        assertEquals("备份不该悄悄丢掉回收站里的东西", 2, decoded.payload.items.size)
        val restoredDeleted = decoded.payload.items.single { it.id == deleted.id }
        assertEquals(7_000L, restoredDeleted.deletedAt)
        assertNull(decoded.payload.items.single { it.id == alive.id }.deletedAt)
    }

    // -------------------------------------------------------- ⑤ 存储用量

    @Test
    fun `字节可读化按 1024 进位且边界不越级`() {
        assertEquals("0 B", ByteFormat.human(0))
        assertEquals("1023 B", ByteFormat.human(1023))
        assertEquals("1.0 KB", ByteFormat.human(1024))
        assertEquals("1.00 MB", ByteFormat.human(1024L * 1024))
        assertEquals("1.50 GB", ByteFormat.human((1024L * 1024 * 1024 * 3) / 2))
        assertEquals("负数按 0 处理，不显示负占用", "0 B", ByteFormat.human(-1))
    }

    @Test
    fun `用量文案在配额非法时不显示假百分比`() {
        assertEquals("50 B / 100 B（50%）", ByteFormat.usage(50, 100))
        assertEquals("50 B / —", ByteFormat.usage(50, 0))
        assertEquals("50 B / —", ByteFormat.usage(50, -1))
        // 超配额时百分比封顶 100，不出现 120%
        assertTrue(ByteFormat.usage(120, 100).endsWith("（100%）"))
    }

    // ------------------------------------------------------------ ⑥ 种子

    @Test
    fun `清空回收站后计数归零`() = runTest {
        val a = note(title = "一")
        val b = note(title = "二")
        items.insert(a).getOrThrow()
        items.insert(b).getOrThrow()
        items.softDelete(a.id, now = 1_000).getOrThrow()
        items.softDelete(b.id, now = 1_001).getOrThrow()

        assertEquals(2, items.observeCounts().first().trash)
        assertEquals(2, items.purgeRecycleBin().getOrThrow())

        val counts = items.observeCounts().first()
        assertEquals("回收站计数必须跟着清空归零", 0, counts.trash)
        assertEquals(0, counts.aliveTotal)
    }

    @Test
    fun `导出的追踪 id 与源条目一致`() = runTest {
        val item = note().copy(traceId = "deadbeef")
        db.itemDao().insert(item.toEntity())

        val decoded = Json { ignoreUnknownKeys = true }
            .decodeFromString<ExportDocument>(ExportService(db).exportJson(0).json)

        assertEquals("deadbeef", decoded.payload.items.single().traceId)
    }

    // --------------------------------------------------- ⑦ 便签正文上限（P5 补）

    private fun noteService(): CaptureService = CaptureService(
        modules = ModuleRegistry(listOf(NoteModule(items))),
        items = items,
    )

    @Test
    fun `便签正文超过 200k 被拒绝且不落库`() = runTest {
        // 编辑器的保存路径不经过 UrlDetector（那里限 64k），所以 200k 这条线只能由
        // NoteModule / NoteEditorViewModel 守。没有这道闸，几 MB 的便签会直接进库。
        val over = "字".repeat(NoteModule.MAX_BODY_CHARS + 1)

        val result = noteService().submitNote(over)

        assertTrue("超限必须失败而不是静默截断", result is CaptureService.Result.Failed)
        assertTrue(
            "拒绝原因要说清上限与当前长度",
            (result as CaptureService.Result.Failed).reason.contains("200000"),
        )
        assertEquals("被拒绝的正文不能留下任何行", 0, items.count())
    }

    @Test
    fun `便签正文恰好到上限可以保存`() = runTest {
        // 边界值本身要被接受：否则上限实际是「200k-1」，而文档写的是 200k。
        val exact = "字".repeat(NoteModule.MAX_BODY_CHARS)

        val result = noteService().submitNote(exact)

        assertTrue(result is CaptureService.Result.Saved)
        assertEquals(1, items.count())
        assertEquals(NoteModule.MAX_BODY_CHARS, items.observeRecent().first().single().body.length)
    }
}
