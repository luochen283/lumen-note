package dev.lumen.note

import dev.lumen.note.core.auth.CaptureAuth
import dev.lumen.note.core.auth.CaptureCaller
import dev.lumen.note.core.capture.UrlDetector
import dev.lumen.note.core.capture.Urls
import dev.lumen.note.core.data.SnapshotLimits
import dev.lumen.note.core.data.SnapshotStore
import dev.lumen.note.core.model.CaptureContext
import dev.lumen.note.core.model.CaptureInput
import dev.lumen.note.core.model.ContentModule
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.core.model.ModuleHost
import dev.lumen.note.core.model.ModuleNode
import dev.lumen.note.core.model.ModulePhase
import dev.lumen.note.core.model.ModuleRegistry
import dev.lumen.note.core.model.ModuleTree
import dev.lumen.note.core.model.ShiguangModuleTree
import dev.lumen.note.core.rss.RssParser
import dev.lumen.note.core.schedule.CaptureStatistics
import dev.lumen.note.core.schedule.FetchScheduler
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P7 的纯逻辑测试：模块分层 / 生命周期 / 鉴权 / 调度与统计面 / RSS 解析。
 * （P7 的门牌字 `DoorFont` 用例已在 P8 删：手画笔画字被真机否掉，门牌改用普通 Text。）
 *
 * 不碰 Android、不碰 Room——像 `CaptureLayerTest` 一样跑得快。
 * 「有没有真的接进 `CaptureService`」在 `CaptureLayerTest` 新增的 P7 用例里，
 * 「界面真的挂上去了」在 `P7UiTest`。
 */
class P7LayerTest {

    // ---------------------------------------------- ① 模块主从树

    @Test
    fun `模块树把爬虫挂在 URL 获取下、时间轴挂在文字处理下`() {
        val tree = ShiguangModuleTree.tree

        assertEquals("爬虫是 URL 获取的子模块", ShiguangModuleTree.URL, tree.parentOf(ShiguangModuleTree.CRAWLER))
        assertEquals(ShiguangModuleTree.URL, tree.parentOf(ShiguangModuleTree.RSS))
        assertEquals(ShiguangModuleTree.TEXT, tree.parentOf(ShiguangModuleTree.TIMELINE))
        assertEquals(ShiguangModuleTree.TEXT, tree.parentOf(ShiguangModuleTree.NOTE))
        assertTrue(tree.childrenOf(ShiguangModuleTree.URL).any { it.id == ShiguangModuleTree.CRAWLER })
        assertEquals(listOf(ShiguangModuleTree.URL, ShiguangModuleTree.CRAWLER), tree.pathOf(ShiguangModuleTree.CRAWLER))
        assertTrue(tree.isSubmodule(ShiguangModuleTree.CRAWLER))
        assertFalse("根不是子模块", tree.isSubmodule(ShiguangModuleTree.URL))
        assertNotNull(tree.find(ShiguangModuleTree.TEXT))
    }

    @Test
    fun `模块树拒绝重复 id 与三层结构`() {
        val dup = runCatching {
            ModuleTree(
                listOf(
                    ModuleNode("a", "A", listOf(ModuleNode("x", "X"))),
                    ModuleNode("b", "B", listOf(ModuleNode("x", "X2"))),
                )
            )
        }.exceptionOrNull()
        assertTrue("重复 id 必须抛 IllegalArgumentException，实际 $dup", dup is IllegalArgumentException)

        val deep = runCatching {
            ModuleTree(listOf(ModuleNode("a", "A", listOf(ModuleNode("x", "X", listOf(ModuleNode("y", "Y")))))))
        }.exceptionOrNull()
        assertTrue("只允许两层，三层必须被拒，实际 $deep", deep is IllegalArgumentException)
    }

    // ---------------------------------------------- ② 生命周期

    private class FakeModule(override val id: String) : ContentModule {
        override val displayName: String = id
        override fun canHandle(input: CaptureInput): Boolean = false
        override suspend fun create(input: CaptureInput, ctx: CaptureContext): String = "x"
    }

    @Test
    fun `ModuleHost 生命周期：注册不算可用，start 才 ACTIVE，stop 就停`() {
        val host = ModuleHost(ModuleRegistry(listOf(FakeModule("a"), FakeModule("b"))))

        assertEquals(ModulePhase.REGISTERED, host.phaseOf("a"))
        assertFalse("注册了不等于能分派", host.isActive("a"))
        assertTrue(host.activeEntries().isEmpty())

        assertTrue(host.start("a"))
        assertEquals(ModulePhase.ACTIVE, host.phaseOf("a"))
        assertTrue(host.isActive("a"))
        assertEquals(listOf("a"), host.activeEntries().map { it.id })

        assertTrue(host.stop("a"))
        assertEquals(ModulePhase.STOPPED, host.phaseOf("a"))
        assertFalse(host.isActive("a"))

        assertEquals("startAll 返回变 ACTIVE 的个数", 2, host.startAll())
        assertEquals(2, host.activeEntries().size)

        assertFalse("未知 id 不抛异常，返回 false", host.start("nope"))
    }

    // ---------------------------------------------- ③ 鉴权

    @Test
    fun `CaptureAuth 只放行 UI SHARE EDITOR 三个调用方`() {
        assertTrue(CaptureAuth.isAllowed(CaptureCaller.UI))
        assertTrue(CaptureAuth.isAllowed(CaptureCaller.SHARE))
        assertTrue(CaptureAuth.isAllowed(CaptureCaller.EDITOR))
        assertFalse("来路不明的调用方默认拒绝", CaptureAuth.isAllowed(CaptureCaller.UNKNOWN))
    }

    // ---------------------------------------------- ④ 调度面 / 统计面

    @Test
    fun `FetchScheduler 只给网页与 RSS 排抓取`() = runTest {
        val calls = mutableListOf<Pair<String, String>>()
        val scheduler = FetchScheduler(enqueue = { itemId, traceId -> calls.add(itemId to traceId) })

        scheduler.onCaptured("w", ItemKind.WEB, "t1")
        scheduler.onCaptured("n", ItemKind.NOTE, "t2")
        scheduler.onCaptured("r", ItemKind.RSS, "t3")

        assertEquals(listOf("w" to "t1", "r" to "t3"), calls)
    }

    @Test
    fun `CaptureStatistics 只记账不碰数据`() {
        val stats = CaptureStatistics()
        stats.record(CaptureStatistics.Outcome.SAVED, splitNote = true)
        stats.record(CaptureStatistics.Outcome.DUPLICATE)
        stats.record(CaptureStatistics.Outcome.FAILED)
        stats.record(CaptureStatistics.Outcome.EMPTY)

        val v = stats.value
        assertEquals(4, v.submitted)
        assertEquals(1, v.saved)
        assertEquals(1, v.duplicates)
        assertEquals(1, v.failed)
        assertEquals(1, v.splitNotes)

        stats.reset()
        assertEquals(0, stats.value.submitted)
    }

    // ---------------------------------------------- ⑤ RSS 解析

    @Test
    fun `RssParser 解析 RSS 2 0 的条目`() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"><channel>
              <title>拾光订阅</title>
              <item><title>第一条</title><link>https://example.com/1</link><description>摘要一</description></item>
              <item><title>第二条</title><link>https://example.com/2</link><description>摘要二</description></item>
            </channel></rss>
        """.trimIndent()

        val ex = RssParser.extract(RssParser.parseXml(xml))
        assertNotNull("应识别为订阅源", ex)
        assertEquals("拾光订阅", ex!!.title)
        assertTrue(ex.body.contains("第一条"))
        assertTrue(ex.body.contains("https://example.com/1"))
        assertTrue(ex.body.contains("第二条"))
        assertTrue("摘要应进 excerpt", ex.excerpt == "摘要一")
    }

    @Test
    fun `RssParser 解析 Atom 的 entry 与 link href`() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Atom 源</title>
              <entry><title>条目A</title><link href="https://example.com/a"/><summary>sa</summary></entry>
            </feed>
        """.trimIndent()

        val ex = RssParser.extract(RssParser.parseXml(xml))
        assertNotNull(ex)
        assertEquals("Atom 源", ex!!.title)
        assertTrue(ex.body.contains("条目A"))
        assertTrue(ex.body.contains("https://example.com/a"))
    }

    @Test
    fun `RssParser 对普通 HTML 返回 null`() {
        val doc = RssParser.parseXml("<html><body><p>一篇文章</p></body></html>")
        assertNull(RssParser.extract(doc))
    }

    @Test
    fun `UrlDetector 把订阅地址判成 AsFeed`() {
        assertTrue(UrlDetector.detect("https://example.com/feed") is UrlDetector.Result.AsFeed)
        assertTrue(UrlDetector.detect("https://example.com/rss.xml") is UrlDetector.Result.AsFeed)
        assertTrue(UrlDetector.detect("https://example.com/atom") is UrlDetector.Result.AsFeed)
        assertTrue(UrlDetector.detect("https://example.com/a") is UrlDetector.Result.AsLink)
        assertFalse(Urls.looksLikeFeed("https://example.com/read"))
    }

    // ---------------------------------------------- ⑥ 快照限额默认值

    @Test
    fun `SnapshotLimits 默认仍是 4 MiB 与 200 MiB`() {
        val limits = SnapshotLimits()
        assertEquals(SnapshotStore.MAX_SNAPSHOT_BYTES, limits.maxBytes)
        assertEquals(SnapshotStore.QUOTA_BYTES, limits.quotaBytes)
        assertEquals(4L * 1024 * 1024, limits.maxBytes)
        assertEquals(200L * 1024 * 1024, limits.quotaBytes)
    }
}
