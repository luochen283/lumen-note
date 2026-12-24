package dev.lumen.note

import dev.lumen.note.core.design.CrowSprite
import dev.lumen.note.core.model.CaptureTarget
import dev.lumen.note.core.model.FeedEntry
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.core.model.pickTargetGroup
import dev.lumen.note.core.rss.RssParser
import dev.lumen.note.core.schedule.FetchScheduler
import dev.lumen.note.feature.timeline.TimelineFilter
import dev.lumen.note.feature.timeline.captureTargetFor
import dev.lumen.note.core.design.isBackSwipe
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * P9 纯逻辑测试：订阅折叠口径 / parseFeed / 盒子落点 / 滑动阈值 / 关联排序 / 乌鸦对比度 / 调度分流。
 */
class P9LayerTest {

    // ---------------------------------------------- ① 订阅折叠

    private fun entry(id: String, pos: Int) = FeedEntry(
        id = id,
        sourceId = "s1",
        position = pos,
        title = "条$id",
        link = "https://example.com/$id",
        fetchedAt = 10L,
    )

    @Test
    fun `digestFeed 第 0 条是最新，其余全进往期`() {
        val d = dev.lumen.note.core.model.digestFeed(listOf(entry("c", 2), entry("a", 0), entry("b", 1)))
        assertEquals("a", d.latest?.id)
        assertEquals(listOf("b", "c"), d.older.map { it.id })
        assertEquals(2, d.olderCount)

        val empty = dev.lumen.note.core.model.digestFeed(emptyList())
        assertNull(empty.latest)
        assertTrue(empty.older.isEmpty())

        val one = dev.lumen.note.core.model.digestFeed(listOf(entry("x", 0)))
        assertEquals("x", one.latest?.id)
        assertEquals(0, one.olderCount)
    }

    @Test
    fun `RssParser parseFeed 保持 feed 顺序并解析 pubDate`() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"><channel>
              <title>P9 订阅</title>
              <item><title>最新一篇</title><link>https://example.com/new</link>
                <description>新摘要</description><pubDate>Wed, 23 Dec 2026 10:00:00 GMT</pubDate></item>
              <item><title>往期一篇</title><link>https://example.com/old</link></item>
            </channel></rss>
        """.trimIndent()

        val parsed = RssParser.parseFeed(RssParser.parseXml(xml))
        assertNotNull(parsed)
        assertEquals("P9 订阅", parsed!!.title)
        assertEquals(listOf("最新一篇", "往期一篇"), parsed.entries.map { it.title })
        assertEquals("https://example.com/new", parsed.entries[0].link)
        assertEquals("新摘要", parsed.entries[0].summary)
        val expected = ZonedDateTime.parse("Wed, 23 Dec 2026 10:00:00 GMT", DateTimeFormatter.RFC_1123_DATE_TIME)
            .toInstant().toEpochMilli()
        assertEquals(expected, parsed.entries[0].publishedAt)
        assertNull("没有写日期的条目 publishedAt 是 null，不填假时间", parsed.entries[1].publishedAt)
    }

    // ---------------------------------------------- ② 盒子落点

    @Test
    fun `captureTargetFor 在盒子里新建就落进这个盒子，全部仍走默认`() {
        val box = captureTargetFor(TimelineFilter.Box("box-7"))
        assertNotNull(box)
        assertEquals("box-7", box!!.categoryId)

        val all = captureTargetFor(TimelineFilter.All)
        assertNull("全部 = 没有覆盖，走 DataStore 默认盒子", all)

        val unc = captureTargetFor(TimelineFilter.Uncategorized)
        assertNotNull("未分类要显式覆盖成 null，不能被默认盒子改道", unc)
        assertNull(unc!!.categoryId)
    }

    @Test
    fun `左向右返回阈值：64px 触发，63 不触发，反方向不触发`() {
        assertTrue(isBackSwipe(64f, thresholdPx = 64f))
        assertTrue(isBackSwipe(120f, thresholdPx = 64f))
        assertFalse(isBackSwipe(63.9f, thresholdPx = 64f))
        assertFalse(isBackSwipe(0f, thresholdPx = 64f))
        assertFalse(isBackSwipe(-80f, thresholdPx = 64f))
    }

    // ---------------------------------------------- ③ 关联排序

    @Test
    fun `pickTargetGroup 取人最多的组，并列取先遇到的，空集返回 null`() {
        // 跨组并组时以谁为准：人多的那个组当目标，这样组 id 的「姓氏」最稳。
        assertEquals("g2", pickTargetGroup(mapOf("g1" to 2, "g2" to 5)))
        // 并列时取先遇到的一个（linkedMapOf 保插入序）：只影响组 id 归谁，不影响成员集合。
        assertEquals("g1", pickTargetGroup(linkedMapOf("g1" to 3, "g2" to 3)))
        assertNull("没有候选组 = 要新建一个", pickTargetGroup(emptyMap()))
    }

    // ---------------------------------------------- ④ 乌鸦对比度

    private fun luminance(hex: Long): Double {
        fun chan(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.04045) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        val r = ((hex shr 16) and 0xFF).toInt()
        val g = ((hex shr 8) and 0xFF).toInt()
        val b = (hex and 0xFF).toInt()
        return 0.2126 * chan(r) + 0.7152 * chan(g) + 0.0722 * chan(b)
    }

    private fun contrast(a: Long, b: Long): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    @Test
    fun `CrowSprite 三档明度对深色底都有区分度`() {
        val dark = 0x1F1F1DL
        val body = contrast(CrowSprite.BODY_HEX, dark)
        val rim = contrast(CrowSprite.RIM_HEX, dark)
        val eye = contrast(CrowSprite.EYE_HEX, dark)
        assertTrue("身体至少 2.5:1，实际 $body", body >= 2.5)
        assertTrue("亮边至少 5:1，实际 $rim", rim >= 5.0)
        assertTrue("眼睛至少 10:1，实际 $eye", eye >= 10.0)
        // 彩度：不是无彩的灰（R/G/B 至少两条通道差 ≥ 20）
        val r = ((CrowSprite.BODY_HEX shr 16) and 0xFF).toInt()
        val b = (CrowSprite.BODY_HEX and 0xFF).toInt()
        assertTrue("身体要有蓝紫倾向（B 比 R 至少高 20），实际 $r / $b", b - r >= 20)
    }

    // ---------------------------------------------- ⑤ 调度分流

    @Test
    fun `FetchScheduler 的 enqueueFeed 只接 RSS，网页仍走 enqueue`() = runTest {
        val calls = mutableListOf<String>()
        val s = FetchScheduler(
            enqueue = { id, _ -> calls.add("web:$id") },
            enqueueFeed = { id, _ -> calls.add("feed:$id") },
        )
        s.onCaptured("w", ItemKind.WEB, "t")
        s.onCaptured("r", ItemKind.RSS, "t")
        s.onCaptured("n", ItemKind.NOTE, "t")
        assertEquals(listOf("web:w", "feed:r"), calls)
    }

    @Test
    fun `CaptureTarget 是可空 categoryId 的显式覆盖`() {
        assertEquals(null, CaptureTarget(null).categoryId)
        assertEquals("c", CaptureTarget("c").categoryId)
    }
}
