package dev.lumen.note

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.lumen.note.core.capture.ClipboardGrate
import dev.lumen.note.core.capture.ClipboardReader
import dev.lumen.note.core.capture.TextBufferKind
import dev.lumen.note.core.capture.WebBufferKind
import dev.lumen.note.core.data.BufferRepositoryImpl
import dev.lumen.note.core.data.DraftRepositoryImpl
import dev.lumen.note.core.data.ItemGroupRepositoryImpl
import dev.lumen.note.core.data.ItemRepositoryImpl
import dev.lumen.note.core.data.ShiguangDatabase
import dev.lumen.note.core.data.SnapshotStore
import dev.lumen.note.core.model.BufferCaptureResult
import dev.lumen.note.core.model.BufferDetected
import dev.lumen.note.core.model.BufferKind
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.core.model.ModuleRegistry
import dev.lumen.note.core.model.NEW_DRAFT_KEY
import dev.lumen.note.core.model.NoteDraft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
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
 * 1.1.0 数据层验收（Robolectric + 真 Room）：缓冲区去重/拍板、草稿落盘与删除、
 * 剪贴板闸门的注册表分流、组锚点的建立/保留/顺位/解散。
 *
 * 不起界面：这些路径的真问题是「表里到底有没有那一行」「同一段剪贴板会不会重复冒出来」，
 * 用 Room 真表验比拿假仓库验更有说服力。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class P11DataTest {

    private lateinit var db: ShiguangDatabase
    private lateinit var tempDir: File
    private lateinit var items: ItemRepositoryImpl
    private lateinit var buffers: BufferRepositoryImpl
    private lateinit var drafts: DraftRepositoryImpl
    private lateinit var groups: ItemGroupRepositoryImpl

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ShiguangDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        tempDir = Files.createTempDirectory("shiguang-p11-test").toFile()
        val snapshots = SnapshotStore(File(tempDir, "snapshots"))
        items = ItemRepositoryImpl(db, snapshots)
        buffers = BufferRepositoryImpl(db)
        drafts = DraftRepositoryImpl(db)
        groups = ItemGroupRepositoryImpl(db)
    }

    @After
    fun tearDown() {
        db.close()
        tempDir.deleteRecursively()
    }

    private suspend fun addItem(id: String) {
        items.insert(
            Item(
                id = id,
                kind = ItemKind.NOTE,
                title = id,
                body = id,
                createdAt = 1L,
                traceId = "abcd1234",
            )
        ).getOrThrow()
    }

    private fun registry() = ModuleRegistry(listOf(TextBufferKind(), WebBufferKind()))

    // ---------------------------------------------- ① 缓冲区仓库

    @Test
    fun `缓冲区去重看历史、存下与丢掉都不再冒出来`() = runTest {
        val first = buffers.addClipboard(BufferDetected(BufferKind.TEXT, "同一段"), "com.a", 100L)
        assertEquals(BufferCaptureResult.ADDED, first)
        assertEquals(
            "存下之前同一段不能重复进",
            BufferCaptureResult.DUPLICATE,
            buffers.addClipboard(BufferDetected(BufferKind.TEXT, "同一段"), "com.b", 200L),
        )

        val pending = buffers.observePending().first()
        assertEquals(1, pending.size)
        assertEquals("com.a", pending.single().sourceApp)
        assertFalse("缓冲区行永远不进模型", pending.single().llmVisibel)
        val id = pending.single().id

        buffers.markPromoted(id).getOrThrow()
        assertTrue("存下后不再待处理", buffers.observePending().first().isEmpty())
        assertEquals(
            "历史行仍用于去重",
            BufferCaptureResult.DUPLICATE,
            buffers.addClipboard(BufferDetected(BufferKind.TEXT, "同一段"), null, 300L),
        )

        buffers.addClipboard(BufferDetected(BufferKind.TEXT, "另一段"), null, 400L).let {
            assertEquals(BufferCaptureResult.ADDED, it)
        }
        assertEquals(1, buffers.dismissAll().getOrThrow())
        assertTrue(buffers.observePending().first().isEmpty())
        assertEquals(
            "丢掉的也记住",
            BufferCaptureResult.DUPLICATE,
            buffers.addClipboard(BufferDetected(BufferKind.TEXT, "另一段"), null, 500L),
        )
    }

    @Test
    fun `仓库兜底拦截疑似凭据且不落行`() = runTest {
        val result = buffers.addClipboard(
            BufferDetected(BufferKind.TEXT, "password: hunter2"),
            sourceApp = null,
            now = 1L,
        )
        assertEquals(BufferCaptureResult.SENSITIVE, result)
        assertTrue("敏感内容连缓冲区行都不该有", buffers.observePending().first().isEmpty())
        assertTrue("也不该留下指纹历史", buffers.addClipboard(
            BufferDetected(BufferKind.TEXT, "password: hunter2"), null, 2L
        ) == BufferCaptureResult.SENSITIVE)
    }

    // ---------------------------------------------- ② 草稿仓库

    @Test
    fun `草稿每次写入覆盖同一行，删除后查不到`() = runTest {
        drafts.save(NoteDraft(NEW_DRAFT_KEY, "写了一半", "c1", 10L)).getOrThrow()
        val first = drafts.find(NEW_DRAFT_KEY)
        assertNotNull(first)
        assertEquals("写了一半", first!!.body)
        assertEquals("c1", first.categoryId)
        assertEquals(10L, first.updatedAt)
        assertNull("别的条目的草稿不应互相串", drafts.find("item-other"))

        drafts.save(NoteDraft(NEW_DRAFT_KEY, "又写了一段", null, 20L)).getOrThrow()
        assertEquals("又写了一段", drafts.find(NEW_DRAFT_KEY)!!.body)

        drafts.delete(NEW_DRAFT_KEY).getOrThrow()
        assertNull("保存成功后草稿要清掉", drafts.find(NEW_DRAFT_KEY))
        assertTrue("删不存在的草稿不报错", drafts.delete("never-there").isSuccess)
    }

    // ---------------------------------------------- ③ 剪贴板闸门

    @Test
    fun `剪贴板闸门先拦敏感再问注册表，链接归 Web、超长不收`() = runTest {
        val grate = ClipboardGrate(
            buffer = buffers,
            kinds = registry(),
            reader = object : ClipboardReader {
                override fun readText(): String? = null
            },
            now = { 100L },
        )

        assertEquals(BufferCaptureResult.EMPTY, grate.captureRaw("   "))
        assertEquals("疑似密码不进缓冲区", BufferCaptureResult.SENSITIVE, grate.captureRaw("密码: abc123"))
        assertTrue("敏感内容不落缓冲区", buffers.observePending().first().isEmpty())

        assertEquals(
            "超过 64k 字的内容注册表不收",
            BufferCaptureResult.UNSUPORTED,
            grate.captureRaw("字".repeat(64 * 1024 + 1)),
        )
        assertEquals(BufferCaptureResult.ADDED, grate.captureRaw("https://example.com/a"))
        val web = buffers.observePending().first().single()
        assertEquals(BufferKind.WEB, web.kind)
        assertEquals("https://example.com/a", web.url)
        assertEquals("同一段再读一次是重复", BufferCaptureResult.DUPLICATE, grate.captureRaw("https://example.com/a"))
        assertEquals(BufferCaptureResult.ADDED, grate.captureRaw("看这个 https://example.com/a 很好"))
        assertEquals(
            "混合段落归 Text",
            BufferKind.TEXT,
            buffers.observePending().first().first { it.text.startsWith("看这个") }.kind,
        )
    }

    @Test
    fun `剪贴板闸门从 Reader 读原文并记来源应用`() = runTest {
        val reader = object : ClipboardReader {
            override fun readText(): String = "从剪贴板来的一段文字"
        }
        val grate = ClipboardGrate(buffers, registry(), reader, now = { 300L })
        assertEquals(BufferCaptureResult.ADDED, grate.captureClipboard("com.example.reader"))

        val entry = buffers.observePending().first().single()
        assertEquals("从剪贴板来的一段文字", entry.text)
        assertEquals("com.example.reader", entry.sourceApp)
        assertEquals(300L, entry.createdAt)
        assertEquals(BufferKind.TEXT, entry.kind)
    }

    // ---------------------------------------------- ④ 组锚点

    @Test
    fun `软删恢复硬删：关联计数与藤蔓同步变化`() = runTest {
        addItem("a")
        addItem("b")
        addItem("c")
        groups.join(listOf("a", "b", "c"), now = 100L).getOrThrow()

        val initialCounts = groups.observeCounts().first()
        val initialVines = groups.observeGroupMap().first()
        assertEquals(mapOf("a" to 2, "b" to 2, "c" to 2), initialCounts)
        assertEquals(3, initialVines.size)
        assertEquals("锚点 a 比同组多一档", 3, initialVines["a"]!!.vineLevel("a"))
        assertEquals(2, initialVines["b"]!!.vineLevel("b"))

        // 软删 b：角标与藤蔓必须同时减少。
        items.softDelete("b", now = 200L).getOrThrow()
        assertEquals("软删后只剩 a/c 互认", mapOf("a" to 1, "c" to 1), groups.observeCounts().first())
        val afterSoftDelete = groups.observeGroupMap().first()
        assertEquals(2, afterSoftDelete.size)
        assertEquals(2, afterSoftDelete["a"]!!.memberCount)
        assertEquals("锚点仍在时 a 比 c 多一档", 2, afterSoftDelete["a"]!!.vineLevel("a"))
        assertEquals(1, afterSoftDelete["c"]!!.vineLevel("c"))

        // 恢复 b：两边同时回来。
        items.restore("b", now = 300L).getOrThrow()
        assertEquals(initialCounts, groups.observeCounts().first())
        assertEquals(initialVines.keys, groups.observeGroupMap().first().keys)
        assertEquals(3, groups.observeGroupMap().first()["a"]!!.vineLevel("a"))

        // 硬删 b：CASCADE 删成员行，两边同时掉。
        items.hardDelete("b").getOrThrow()
        assertEquals(mapOf("a" to 1, "c" to 1), groups.observeCounts().first())
        assertEquals(setOf("a", "c"), groups.observeGroupMap().first().keys)
    }

    @Test
    fun `锚点软删后暂由其余成员按人数算档，恢复后锚点回来`() = runTest {
        addItem("a")
        addItem("b")
        addItem("c")
        groups.join(listOf("a", "b", "c"), now = 100L).getOrThrow()

        items.softDelete("a", now = 200L).getOrThrow()
        val vines = groups.observeGroupMap().first()
        assertNull("锚点被软删时 anchorItemId 为空", vines["b"]!!.anchorItemId)
        assertEquals(1, vines["b"]!!.vineLevel("b"))
        assertEquals(1, vines["c"]!!.vineLevel("c"))
        assertEquals(mapOf("b" to 1, "c" to 1), groups.observeCounts().first())

        items.restore("a", now = 300L).getOrThrow()
        val restored = groups.observeGroupMap().first()
        assertEquals("a", restored["b"]!!.anchorItemId)
        assertEquals(3, restored["a"]!!.vineLevel("a"))
    }

    @Test
    fun `锚点是第一个选定的，之后并组保留，移出后顺位，解散清空`() = runTest {
        addItem("a")
        addItem("b")
        addItem("c")
        addItem("d")

        groups.join(listOf("a", "b"), now = 100L).getOrThrow()
        val two = groups.observeGroupMap().first()
        assertEquals(2, two.size)
        assertEquals("第一个选定的 a 是锚点", "a", two["a"]!!.anchorItemId)
        assertEquals("锚点信息对该组成员一致", "a", two["b"]!!.anchorItemId)
        assertEquals(1, two["b"]!!.vineLevel("b"))
        assertEquals(2, two["b"]!!.vineLevel("a"))
        val groupId = two["a"]!!.groupId
        assertEquals(
            "observeGroupOf 也要带锚点",
            "a",
            groups.observeGroupOf("a").first()!!.anchorItemId,
        )

        groups.join(listOf("b", "c"), now = 200L).getOrThrow()
        val three = groups.observeGroupMap().first()
        assertEquals(3, three.size)
        assertEquals("后并组不能改掉锚点", "a", three["c"]!!.anchorItemId)
        assertEquals(3, three["a"]!!.vineLevel("a"))
        assertEquals(2, three["c"]!!.vineLevel("c"))

        groups.leave("a").getOrThrow()
        assertEquals("锚点走了由最早加入的顺位", "b", db.itemGroupDao().anchorOf(groupId))
        assertEquals("b", groups.observeGroupMap().first()["c"]!!.anchorItemId)

        groups.join(listOf("c", "d"), now = 300L).getOrThrow()
        assertEquals("后加成员不改锚点", "b", groups.observeGroupMap().first()["d"]!!.anchorItemId)

        groups.leave("b").getOrThrow()
        assertEquals("锚点顺位到最早加入的 c", "c", db.itemGroupDao().anchorOf(groupId))
        assertEquals(2, groups.observeGroupMap().first().size)
        assertEquals("c", groups.observeGroupMap().first()["d"]!!.anchorItemId)

        groups.leave("d").getOrThrow()
        assertTrue("只剩一人要解散", groups.observeGroupMap().first().isEmpty())
        assertEquals(0, db.itemGroupDao().groupCount())
        assertNull("解散时锚点行一并清掉", db.itemGroupDao().anchorOf(groupId))
    }

    @Test
    fun `回收站隔离：软删条目不进组也不参与并组，恢复后回到原组`() = runTest {
        addItem("a")
        addItem("b")
        addItem("c")
        addItem("d")
        groups.join(listOf("a", "b"), now = 100L).getOrThrow()
        items.softDelete("a", now = 200L).getOrThrow()

        // 软删的 a 对组写路径也完全不可见。
        assertNull("回收站里的条目不属于任何组", groups.observeGroupOf("a").first())
        assertNull(db.itemGroupDao().groupIdOf("a"))
        assertEquals("并把组里的回收站 a 与 d 尝试并组：不能拉进组", 0, groups.join(listOf("a", "d"), now = 300L).getOrThrow().members)
        assertNull("d 不能因为指向回收站条目而建组", db.itemGroupDao().groupIdOf("d"))

        // 活着的 b 与 d 并组：不把回收站 a 算进人数，但整组搬时连它一起搬走。
        val joined = groups.join(listOf("b", "d"), now = 400L).getOrThrow()
        assertEquals(2, joined.members)
        val map = groups.observeGroupMap().first()
        assertEquals(setOf("b", "d"), map.keys)
        assertNull("回收站 a 不该被搬进新组人数里", map["a"])

        // 软删条目 leave 是空操作：不能把活人的组解散。
        groups.leave("a").getOrThrow()
        assertNotNull("活着的 b 还在组里", db.itemGroupDao().groupIdOf("b"))

        // 恢复 a：旧成员行还在（并组时跟着搬到目标组），回到同一组。
        items.restore("a", now = 500L).getOrThrow()
        val restored = groups.observeGroupMap().first()
        assertEquals(setOf("a", "b", "d"), restored.keys)
        assertEquals(3, restored["a"]!!.memberCount)
        assertEquals(joined.groupId, restored["a"]!!.groupId)
        assertEquals("锚点行保留，恢复后仍是第一个选定的 a", "a", restored["a"]!!.anchorItemId)
        assertEquals("a", restored["b"]!!.anchorItemId)
    }
}
