package dev.lumen.note

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import dev.lumen.note.core.design.BirdVisit
import dev.lumen.note.core.design.DropTarget
import dev.lumen.note.core.design.ItemDragController
import dev.lumen.note.core.design.VineLayout
import dev.lumen.note.core.design.VinePeriod
import dev.lumen.note.core.design.VineZoom
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.core.web.FetchErrorCode
import dev.lumen.note.core.web.FetchPipeline
import dev.lumen.note.core.web.FetchRetry
import dev.lumen.note.core.web.NetFailures
import dev.lumen.note.core.web.PageFetcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.Proxy
import java.net.ProxySelector
import java.net.InetSocketAddress
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.time.LocalDateTime
import java.time.ZoneId
import javax.net.ssl.SSLHandshakeException

/**
 * P6 的验收测试（判据见 [[D-005]] §8.7 与 §5.6）。
 *
 * **本套件刻意不用 Robolectric**（界面那条在 `P6UiTest`）：
 * 藤蔓的时间口径、网络异常归类、拖拽命中测试三者都是纯逻辑，
 * 不 `@RunWith` 同时证明它们确实没碰 Android——谁往里塞 `Context` 或 `Log`，这里立刻编不过。
 *
 * 三条被真实使用打回来的缺陷，在这里各有一条反例：
 * 1. 拖拽入盒失效 → [ItemDragController] 的命中测试与派发是纯函数，可断言；
 * 2. 抓取报错说不清原因 → [NetFailures.classify] 的每条映射都被钉住；
 * 3. 改色色块不能滑 → 在 `P6UiTest`（需要真实测量）。
 */
class P6LayerTest {

    // =========================================== ① 藤蔓时间轴的时间口径

    /**
     * 固定时区，别用 `systemDefault()`。
     *
     * 断言里要算「今天 00:00」，用系统时区会让同一条用例在 CI 与本机算出不同的边界，
     * 而且失败信息里看不出是时区还是逻辑错了。
     */
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    /** 2026-12-23 15:00 本地时间。所有相对时间都以它为「现在」。 */
    private val now: Long = at(2026, 12, 23, 15, 0)

    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int): Long =
        LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    private fun note(id: String, createdAt: Long, title: String = id) = Item(
        id = id,
        kind = ItemKind.NOTE,
        title = title,
        body = title,
        createdAt = createdAt,
        traceId = "abcd1234",
    )

    @Test
    fun `期间筛选按自然日截断而不是按毫秒差`() {
        // 7 天口径的关键反例：昨天 23:50 与今天 00:10 只差 20 分钟，
        // 但「今天和前 6 天」必须都算进来。按 now - 7*24h 算的写法会把它算成差一天。
        val lateYesterday = note("a", at(2026, 12, 22, 23, 50))
        val earlyToday = note("b", at(2026, 12, 23, 0, 10))
        val sixDaysAgo = note("c", at(2026, 12, 17, 0, 0))
        val sevenDaysAgo = note("d", at(2026, 12, 16, 23, 59))
        val all = listOf(lateYesterday, earlyToday, sixDaysAgo, sevenDaysAgo)

        val kept = VineLayout.filter(all, VinePeriod.WEEK, now, zone).map { it.id }

        assertEquals("应保留今天与前 6 天共 3 条", listOf("a", "b", "c"), kept)
        assertFalse("第 7 天之前必须排除", "d" in kept)
    }

    @Test
    fun `今天筛选排除昨晚 23 时 59 分`() {
        val yesterday = note("y", at(2026, 12, 22, 23, 59))
        val today = note("t", at(2026, 12, 23, 0, 0))

        val kept = VineLayout.filter(listOf(yesterday, today), VinePeriod.TODAY, now, zone)

        assertEquals("只剩今天 0 点整那条", listOf("t"), kept.map { it.id })
    }

    @Test
    fun `全部不筛任何东西`() {
        val items = listOf(note("old", at(2020, 1, 1, 0, 0)))
        assertEquals(items, VineLayout.filter(items, VinePeriod.ALL, now, zone))
    }

    @Test
    fun `按月缩放时同月合并成一段`() {
        val items = listOf(
            note("d1", at(2026, 12, 23, 10, 0)),
            note("d2", at(2026, 12, 20, 10, 0)),
            note("d3", at(2026, 11, 30, 10, 0)),
        )

        val buckets = VineLayout.buckets(items, VineZoom.MONTH, now, zone)

        assertEquals(2, buckets.size)
        assertEquals("2026年12月", buckets[0].label)
        assertEquals(2, buckets[0].count)
        assertEquals("2026年11月", buckets[1].label)
    }

    @Test
    fun `按小时缩放时标签带日期`() {
        // 跨午夜时两个「9时」会同时出现，标签不带日期就分不清是哪天的。
        val todayNine = note("t9", at(2026, 12, 23, 9, 30))
        val yesterdayNine = note("y9", at(2026, 12, 22, 9, 30))

        val buckets = VineLayout.buckets(listOf(todayNine, yesterdayNine), VineZoom.HOUR, now, zone)

        assertEquals(2, buckets.size)
        assertEquals("今天 9时", buckets[0].label)
        assertEquals("昨天 9时", buckets[1].label)
    }

    @Test
    fun `只合并相邻的同段条目，不重排`() {
        // 置顶条目会把顺序打乱成 12-23 → 12-21 → 12-23。
        // 若实现「把同段全部归拢」，第二段就能看到 12-23 的条目跑到 12-21 后面，顺序被打断。
        val items = listOf(
            note("a", at(2026, 12, 23, 10, 0)),
            note("b", at(2026, 12, 21, 10, 0)),
            note("c", at(2026, 12, 23, 9, 0)),
        )

        val buckets = VineLayout.buckets(items, VineZoom.DAY, now, zone)

        assertEquals("同一天出现两次是允许的，顺序不能变", 3, buckets.size)
        assertEquals(listOf("a"), buckets[0].items.map { it.id })
        assertEquals(listOf("b"), buckets[1].items.map { it.id })
        assertEquals(listOf("c"), buckets[2].items.map { it.id })
    }

    // =========================================== ② 折叠

    @Test
    fun `超过四条的段折叠成三条并露出剩余数`() {
        val items = (1..5).map { note("n$it", at(2026, 12, 23, 10, 0) + it * 1000L) }
        val bucket = VineLayout.buckets(items, VineZoom.DAY, now, zone).single()

        assertEquals(3, VineLayout.visibleCount(bucket, expanded = false))
        assertEquals(2, VineLayout.hiddenCount(bucket, expanded = false))

        assertEquals("展开后全画出来", 5, VineLayout.visibleCount(bucket, expanded = true))
        assertEquals("展开后没有隐藏项", 0, VineLayout.hiddenCount(bucket, expanded = true))
    }

    @Test
    fun `恰好四条不折叠`() {
        // 阈值是「超过 4 才折叠」，4 本身不折。写错成 >= 时这条会红。
        val items = (1..4).map { note("n$it", at(2026, 12, 23, 10, 0) + it * 1000L) }
        val bucket = VineLayout.buckets(items, VineZoom.DAY, now, zone).single()

        assertEquals(4, VineLayout.visibleCount(bucket, expanded = false))
        assertEquals(0, VineLayout.hiddenCount(bucket, expanded = false))
    }

    @Test
    fun `buildState 把筛选分段与折叠状态一次算完`() {
        val items = listOf(
            note("a", at(2026, 12, 23, 10, 0)),
            note("b", at(2026, 12, 23, 11, 0)),
            note("c", at(2026, 12, 22, 11, 0)),
            note("old", at(2026, 12, 1, 11, 0)),
        )

        val state = VineLayout.buildState(
            items = items,
            period = VinePeriod.TODAY,
            zoom = VineZoom.DAY,
            expandedKeys = emptySet(),
            nowMillis = now,
            zone = zone,
        )

        assertEquals("今天只有 2 条，更早的必须被筛掉", 2, state.total)
        assertEquals(1, state.buckets.size)
        assertEquals(2, state.buckets.single().visibleItems.size)
        assertEquals(0, state.buckets.single().hidden)
    }

    // =========================================== ③ 网络异常归类（真机「抓取报错」）

    @Test
    fun `TLS 握手失败归到 TLS_ERROR 且不可重试`() {
        // 代理工具的 HTTPS 解密（MITM）就是这个异常。重试一次结果完全一样。
        val code = NetFailures.classify(SSLHandshakeException("certificate"), usingProxy = true)
        assertEquals(FetchErrorCode.TLS_ERROR, code)
        assertFalse("证书问题重试没用", FetchErrorCode.TLS_ERROR.retryable)
        assertTrue(
            "文案必须点出「关掉 HTTPS 解密」，否则用户不知道下一步做什么",
            FetchErrorCode.TLS_ERROR.userMessage.contains("HTTPS 解密"),
        )
    }

    @Test
    fun `同一种连接失败按是否走代理分成两个码`() {
        // 这是本次修复的核心：一个异常，两种下一步动作。
        assertEquals(
            "走了代理就该说代理",
            FetchErrorCode.PROXY_ERROR,
            NetFailures.classify(ConnectException("refused"), usingProxy = true),
        )
        assertEquals(
            "没代理就是没网",
            FetchErrorCode.NETWORK_UNAVAILABLE,
            NetFailures.classify(ConnectException("refused"), usingProxy = false),
        )
    }

    @Test
    fun `域名解析失败同样按代理分流`() {
        assertEquals(
            FetchErrorCode.PROXY_ERROR,
            NetFailures.classify(UnknownHostException("fake-ip"), usingProxy = true),
        )
        assertEquals(
            FetchErrorCode.NETWORK_UNAVAILABLE,
            NetFailures.classify(UnknownHostException("dns"), usingProxy = false),
        )
    }

    @Test
    fun `没有路由归到网络不可用`() {
        assertEquals(
            FetchErrorCode.NETWORK_UNAVAILABLE,
            NetFailures.classify(NoRouteToHostException("no route"), usingProxy = false),
        )
    }

    @Test
    fun `超时仍归 TIMEOUT 而不是网络不可用`() {
        // 超时是「连上了但对方不回」，与「连不上」的动作不同：前者重试，后者查网络。
        assertEquals(
            FetchErrorCode.TIMEOUT,
            NetFailures.classify(SocketTimeoutException("read"), usingProxy = false),
        )
    }

    @Test
    fun `其余 IO 异常归 UNKNOWN 且保留可重试`() {
        val code = NetFailures.classify(IOException("connection reset"), usingProxy = false)
        assertEquals(FetchErrorCode.UNKNOWN, code)
        assertTrue("未知 IO 可能是瞬时的，值得再试", code.retryable)
    }

    @Test
    fun `代理、网络、TLS 三个新码的重试判定符合设计`() {
        // 代理与网络可重试（节点切换、地铁断网都会恢复）；TLS 与 403 不可重试。
        assertTrue(FetchErrorCode.PROXY_ERROR.retryable)
        assertTrue(FetchErrorCode.NETWORK_UNAVAILABLE.retryable)
        assertFalse(FetchErrorCode.TLS_ERROR.retryable)
        assertFalse(FetchErrorCode.HTTP_FORBIDDEN.retryable)

        assertEquals(
            "代理暂时不可达首跑应重试",
            FetchRetry.Decision.Retry,
            FetchRetry.decide(FetchPipeline.Outcome.Failed(FetchErrorCode.PROXY_ERROR), 0),
        )
        assertEquals(
            "TLS 失败首跑就放弃",
            FetchRetry.Decision.GiveUp,
            FetchRetry.decide(FetchPipeline.Outcome.Failed(FetchErrorCode.TLS_ERROR), 0),
        )
        assertEquals(
            "403 首跑就放弃",
            FetchRetry.Decision.GiveUp,
            FetchRetry.decide(FetchPipeline.Outcome.Failed(FetchErrorCode.HTTP_FORBIDDEN, 403), 0),
        )
    }

    @Test
    fun `用户代理改成了浏览器 UA 且不再是爬虫标识`() {
        // 用户报「爬虫获取报错」，最常见成因就是被按 UA 挡了 403。
        val ua = PageFetcher.USER_AGENT
        assertTrue("必须是浏览器 UA，实际 $ua", ua.contains("Mozilla/5.0"))
        assertTrue("带上 Safari 兼容段，减少被视为机器人的概率", ua.contains("Safari/537.36"))
        assertFalse("不许再自称爬虫/本地阅读器", ua.contains("Shiguang"))
        assertFalse(ua.contains("local reader"))
    }

    @Test
    fun `系统代理选择器给出的代理会被识别出来`() {
        // Clash 一类的「系统代理」模式走 ProxySelector，不设 client.proxy。
        // 只判 client.proxy 会把这类场景误报成「没网」。
        val proxied = object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> =
                listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 7890)))

            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
        }
        val direct = object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> = listOf(Proxy.NO_PROXY)

            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
        }

        assertTrue(NetFailures.usesProxy(null, proxied, "https://example.com"))
        assertFalse(NetFailures.usesProxy(null, direct, "https://example.com"))
        assertFalse("没有选择器就是直连", NetFailures.usesProxy(null, null, "https://example.com"))
        assertTrue(
            "显式设置的 HTTP 代理必须认得出来",
            NetFailures.usesProxy(
                Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 7890)),
                null,
                "https://example.com",
            ),
        )
    }

    // =========================================== ④ 拖拽命中（真机「拖不进盒子」）

    private fun rect(l: Float, t: Float, r: Float, b: Float) = Rect(l, t, r, b)

    @Test
    fun `命中测试只认包含手指的落点`() {
        val targets = listOf(
            DropTarget("a", rect(0f, 0f, 100f, 40f)) {},
            DropTarget("b", rect(120f, 0f, 220f, 40f)) {},
        )

        assertEquals("a", ItemDragController.hitTest(Offset(50f, 20f), targets))
        assertEquals("b", ItemDragController.hitTest(Offset(200f, 20f), targets))
        assertNull("两块之间是空白，不该命中任何一块", ItemDragController.hitTest(Offset(110f, 20f), targets))
        assertNull("垂直方向在芯片之外", ItemDragController.hitTest(Offset(50f, 60f), targets))
    }

    @Test
    fun `重叠时后注册的落点优先`() {
        // LazyRow 滚动时新旧芯片的矩形可能短暂重叠；后注册的那个是当前真正可见的。
        val targets = listOf(
            DropTarget("first", rect(0f, 0f, 100f, 40f)) {},
            DropTarget("second", rect(50f, 0f, 150f, 40f)) {},
        )
        assertEquals("second", ItemDragController.hitTest(Offset(80f, 20f), targets))
    }

    @Test
    fun `松手在落点上会派发一次且只一次`() {
        val dropped = mutableListOf<String>()
        val controller = ItemDragController()
        controller.register(DropTarget("box1", rect(0f, 0f, 100f, 40f)) { dropped += it })

        controller.start("item-1", "标题", Offset(10f, 10f))
        assertEquals("box1", controller.hoveredKey)
        val hit = controller.end()

        assertEquals("box1", hit)
        assertEquals(listOf("item-1"), dropped)
        assertNull("结束后不该还在拖", controller.dragging)
        assertNull("结束后不该还高亮", controller.hoveredKey)
    }

    @Test
    fun `松手在空白处一律取消，不派发`() {
        // 拖到一半反悔的用户不该被静默归类进某个盒子。
        val dropped = mutableListOf<String>()
        val controller = ItemDragController()
        controller.register(DropTarget("box1", rect(0f, 0f, 100f, 40f)) { dropped += it })

        controller.start("item-1", "标题", Offset(10f, 10f))
        controller.move(Offset(400f, 400f))
        val hit = controller.end()

        assertNull(hit)
        assertTrue("空白处松手不许派发，实际派发了 $dropped", dropped.isEmpty())
    }

    @Test
    fun `拖动过程中位置与高亮跟着手指走`() {
        val controller = ItemDragController()
        controller.register(DropTarget("box1", rect(0f, 0f, 100f, 40f)) {})

        controller.start("item-1", "标题", Offset(10f, 10f))
        assertEquals("box1", controller.hoveredKey)

        controller.move(Offset(500f, 500f))
        assertNull("移出落点后必须取消高亮", controller.hoveredKey)
        assertEquals(Offset(500f, 500f), controller.position)

        controller.move(Offset(30f, 20f))
        assertEquals("移回来要重新高亮", "box1", controller.hoveredKey)
    }

    @Test
    fun `未开始拖动时移动与松手都是空操作`() {
        val dropped = mutableListOf<String>()
        val controller = ItemDragController()
        controller.register(DropTarget("box1", rect(0f, 0f, 100f, 40f)) { dropped += it })

        controller.move(Offset(10f, 10f))
        assertNull(controller.hoveredKey)
        assertNull(controller.end())
        assertTrue(dropped.isEmpty())
    }

    @Test
    fun `芯片消失后取消注册，不再命中`() {
        // 盒子被删或 LazyRow 回收后，旧矩形必须失效，否则会往一个不存在的盒子里派发。
        val dropped = mutableListOf<String>()
        val controller = ItemDragController()
        controller.register(DropTarget("box1", rect(0f, 0f, 100f, 40f)) { dropped += it })
        controller.unregister("box1")

        controller.start("item-1", "标题", Offset(10f, 10f))
        assertNull(controller.hoveredKey)
        controller.end()
        assertTrue(dropped.isEmpty())
    }

    // =========================================== ⑤ 横杆门铃上的鸟（彩蛋）纯函数

    @Test
    fun `鸟只在彩蛋窗口里落在横杆上`() {
        // 周期 3 分钟（P13 从 5 分钟缩短），第 42 秒起停 8 秒。边界各测一次：窗口前、窗口首、窗口末、窗口后。
        assertFalse("周期开头不该有鸟", BirdVisit.perchAt(0L))
        assertFalse("窗口前一毫秒", BirdVisit.perchAt(BirdVisit.OFFSET_MS - 1))
        assertTrue("窗口第一毫秒", BirdVisit.perchAt(BirdVisit.OFFSET_MS))
        assertTrue("窗口最后一毫秒", BirdVisit.perchAt(BirdVisit.OFFSET_MS + BirdVisit.STAY_MS - 1))
        assertFalse("窗口结束后", BirdVisit.perchAt(BirdVisit.OFFSET_MS + BirdVisit.STAY_MS))
        // 下一个周期同样成立：是按毫秒取模，不是一次性。
        assertTrue(BirdVisit.perchAt(BirdVisit.PERIOD_MS + BirdVisit.OFFSET_MS + 1))
    }

    @Test
    fun `鸟的占空比很低（偶尔才来）`() {
        val perMille = BirdVisit.STAY_MS * 1000 / BirdVisit.PERIOD_MS
        assertTrue("彩蛋不该常驻，占空比 $perMille‰ 太常驻了", perMille < 50)
    }

    @Test
    fun `鸟的判定对同一时刻是确定的`() {
        val t = BirdVisit.OFFSET_MS + 1234
        assertEquals(BirdVisit.perchAt(t), BirdVisit.perchAt(t))
    }
}
