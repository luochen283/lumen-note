package dev.lumen.note

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.lumen.note.core.data.CaptureLogRepositoryImpl
import dev.lumen.note.core.data.ItemRepositoryImpl
import dev.lumen.note.core.data.ShiguangDatabase
import dev.lumen.note.core.data.SnapshotLimits
import dev.lumen.note.core.data.SnapshotStore
import dev.lumen.note.core.model.AttemptStage
import dev.lumen.note.core.model.AttemptStatus
import dev.lumen.note.core.model.CaptureState
import dev.lumen.note.core.model.Ids
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.core.model.ItemRepository
import dev.lumen.note.core.web.FetchErrorCode
import dev.lumen.note.core.web.FetchPipeline
import dev.lumen.note.core.web.JinaFetcher
import dev.lumen.note.core.web.PageFetcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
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
import java.nio.charset.Charset
import java.nio.file.Files

/**
 * P4 抓取链路的验收测试（判据见 [[D-001]] 里程碑表 P4、[[D-005]] §10「抓取」那一行）。
 *
 * 为什么要真 socket + 真 Room + 真文件，而不是全部塞假对象：
 * 这一层最容易错的恰恰不是「分支有没有写」，而是
 * ① OkHttp 在真响应下的行为（重定向链、超时抛哪个异常、Content-Length 撒谎）；
 * ② 快照是否真的落盘且被清洗；
 * ③ `capture_attempts` 里到底记了几行什么阶段。
 * 假对象只能证明假对象自己记得（与 `CategoryLayerTest` 同一口径）。
 *
 * **本文件证明不了**：真机上的网络权限表现、系统对明文 http 的真实拦截（那由 Manifest 与
 * 独立用例覆盖）、以及任何 UI 上的「待抓取 → 正文」切换观感（无设备）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FetchPipelineTest {

    private lateinit var db: ShiguangDatabase
    private lateinit var items: ItemRepository
    private lateinit var snapshots: SnapshotStore
    private lateinit var logs: CaptureLogRepositoryImpl
    private lateinit var server: MockWebServer
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ShiguangDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        tempDir = Files.createTempDirectory("shiguang-fetch-test").toFile()
        snapshots = SnapshotStore(File(tempDir, "snapshots"))
        items = ItemRepositoryImpl(db, snapshots)
        logs = CaptureLogRepositoryImpl(db)
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
        db.close()
        tempDir.deleteRecursively()
    }

    // ------------------------------------------------------------- 工具

    /**
     * 测试专用 fetcher。
     *
     * 两处与生产不同，都是必要的：
     * - `cleartextAllowed = true`：MockWebServer 只提供 http，而生产必须拦明文；
     *   拦截行为本身由 [生产模式拦截明文 http] 单独证明。
     * - 超时压到 2s：超时分支要真等，生产档 15s 会让整个套件慢到没人愿意跑。
     */
    private fun fetcher(
        readTimeoutMs: Long = 2_000,
        maxBodyBytes: Long = PageFetcher.MAX_BODY_BYTES,
    ) = PageFetcher(
        client = PageFetcher.client(
            connectTimeoutMs = 2_000,
            readTimeoutMs = readTimeoutMs,
            callTimeoutMs = 4_000,
        ),
        maxBodyBytes = maxBodyBytes,
        cleartextAllowed = true,
    )

    /**
     * 固定时钟：**永远返回同一个值**。
     *
     * 为什么不做成「每次 +1s」的递增时钟：那看起来更能验出耗时，实际却把断言绑死在
     * 「管线内部调了几次 `now()`」上——我往里加一行 `record(...)`，`capturedAt` 就变一个值，
     * 用例开始莫名其妙地红。那种红不指向任何真实缺陷，只指向我改过代码。
     *
     * 固定值之后，`capturedAt == CLOCK_BASE` 是一个真断言：它验的是「写回的是抓取时刻，
     * 不是别的时间」。`durationMs` 会是 0，但我们本来就不靠它判定任何事。
     */
    private fun pipeline(
        fetcher: PageFetcher = fetcher(),
        limits: SnapshotLimits = SnapshotLimits(SnapshotStore.MAX_SNAPSHOT_BYTES, SnapshotStore.QUOTA_BYTES),
        jina: JinaFetcher? = null,
    ) = FetchPipeline(
        fetcher = fetcher,
        items = items,
        snapshots = snapshots,
        logs = logs,
        now = { CLOCK_BASE },
        limits = { limits },
        jina = jina,
    )

    /** 指向 MockWebServer 的 Jina 客户端；本地抓取仍用 [fetcher]。 */
    private fun jinaAgainst(server: MockWebServer) = JinaFetcher(
        client = PageFetcher.client(
            connectTimeoutMs = 2_000,
            readTimeoutMs = 2_000,
            callTimeoutMs = 4_000,
        ),
        baseUrl = server.url("/jina/").toString(),
    )

    private suspend fun newWebItem(url: String, title: String = "待抓取"): Item {
        val item = Item(
            id = Ids.newItemId(),
            kind = ItemKind.WEB,
            title = title,
            body = "",
            url = url,
            siteName = "example.com",
            captureState = CaptureState.PENDING,
            createdAt = 1_700_000_000_000,
            updatedAt = 1_700_000_000_000,
            traceId = "abcd1234",
        )
        items.insert(item).getOrThrow()
        return item
    }

    private suspend fun stagesOf(itemId: String): List<Pair<String, String>> =
        logs.observeByItem(itemId).first().map { it.stage to it.status }

    // ------------------------------------------------- ① 200 正常页

    @Test
    fun `正常页面抓取成功并落快照且记录六个阶段`() = runTest {
        server.enqueue(htmlResponse(NORMAL_PAGE, contentType = "text/html; charset=utf-8"))
        val item = newWebItem(server.url("/a").toString())

        val outcome = pipeline().runFor(item.id)

        assertTrue("期望 Saved，实际 $outcome", outcome is FetchPipeline.Outcome.Saved)

        val after = items.find(item.id)!!
        assertEquals(CaptureState.OK, after.captureState)
        assertNull("成功后不该残留错误码", after.errorCode)
        assertEquals("标题应取 og:title", "拾光测试页", after.title)
        assertTrue("正文应包含 article 内容", after.body.contains("这是一段正文"))
        assertNotNull("必须写回收到的摘要", after.excerpt)
        assertEquals("capturedAt 必须是抓取时刻（固定时钟值）", CLOCK_BASE, after.capturedAt)
        assertNotNull(after.snapshotFile)
        assertNotNull(after.snapshotSha256)
        assertEquals("原链接必须保留：抓取不会改写 item.url", item.url, after.url)

        // 快照必须真落盘、能被读回、sha 对得上。1.1.0 起普通网页存 Markdown（`.md`）。
        assertTrue("新快照应是 .md", after.snapshotFile!!.endsWith(".md"))
        val markdown = snapshots.read(item.id, after.snapshotSha256, after.snapshotFile).getOrThrow()
        assertTrue("快照里标题应转成 Markdown 标题", markdown.contains("# 拾光测试页"))
        assertTrue("快照应保留正文", markdown.contains("这是一段正文"))

        // 阶段链：取页成功时不写 FETCH_START（见 FetchPipeline.run 的口径注释）。
        val stages = stagesOf(item.id)
        assertFalse("取页成功不该出现 FETCH_START", stages.any { it.first == AttemptStage.FETCH_START })
        assertTrue(stages.contains(AttemptStage.FETCH_HTTP to AttemptStatus.OK))
        assertTrue(stages.contains(AttemptStage.SNAPSHOT to AttemptStatus.OK))
        assertTrue(stages.contains(AttemptStage.SAVE to AttemptStatus.OK))
        assertEquals(
            "所有 attempt 行都必须带同一条 traceId",
            setOf(item.traceId),
            logs.observeByItem(item.id).first().map { it.traceId }.toSet(),
        )
    }

    /**
     * 清洗的实证：脚本、内联事件、iframe 都不许进快照。
     *
     * 这是「快照是本地文件、离线可打开」这一设定下唯一真正危险的地方——
     * 页面里的脚本一旦被原样存下来并在 WebView 里执行，就等于把第三方代码请进本地。
     */
    @Test
    fun `快照被清洗掉脚本与事件属性`() = runTest {
        val evil = """
            <html><head><title>脏页面</title></head><body><article>
              <p onclick="steal()">正文段落</p>
              <script>alert('xss')</script>
              <iframe src="https://evil.example/frame"></iframe>
              <a href="javascript:alert(1)">点我</a>
            </article></body></html>
        """.trimIndent()
        server.enqueue(htmlResponse(evil, contentType = "text/html; charset=utf-8"))
        val item = newWebItem(server.url("/evil").toString())

        assertTrue(pipeline().runFor(item.id) is FetchPipeline.Outcome.Saved)

        val after = items.find(item.id)!!
        val markdown = snapshots.read(item.id, after.snapshotSha256, after.snapshotFile).getOrThrow()
        assertFalse("快照里不许有 script 标签", markdown.contains("<script", ignoreCase = true))
        assertFalse("快照里不许有 iframe", markdown.contains("<iframe", ignoreCase = true))
        assertFalse("快照里不许有 onclick 属性", markdown.contains("onclick", ignoreCase = true))
        assertFalse("快照里不许有 javascript: 链接", markdown.contains("javascript:", ignoreCase = true))
        assertTrue("但正文本身要留着", markdown.contains("正文段落"))
        assertFalse("脚本内容也不该被文字化进来", markdown.contains("alert('xss')"))
    }

    // ------------------------------------------------------- ② 404

    @Test
    fun `404 落 HTTP_ERROR 且不可重试`() = runTest {
        server.enqueue(MockResponse().setResponseCode(404).setBody("not found"))
        val item = newWebItem(server.url("/missing").toString())

        val outcome = pipeline().runFor(item.id)

        assertTrue(outcome is FetchPipeline.Outcome.Failed)
        val failed = outcome as FetchPipeline.Outcome.Failed
        assertEquals(FetchErrorCode.HTTP_ERROR, failed.code)
        assertEquals(404, failed.httpStatus)
        assertFalse("4xx 重试一次结果也一样，不该重试", failed.retryable)

        val after = items.find(item.id)!!
        assertEquals(CaptureState.FAILED, after.captureState)
        assertEquals(FetchErrorCode.HTTP_ERROR.name, after.errorCode)
        assertEquals(FetchErrorCode.HTTP_ERROR.userMessage, after.errorMessage)
        assertNull("失败不该写快照", after.snapshotFile)
        assertTrue(stagesOf(item.id).contains(AttemptStage.FETCH_START to AttemptStatus.FAILED))
    }

    @Test
    fun `5xx 不可当场成功但允许重试`() = runTest {
        server.enqueue(MockResponse().setResponseCode(503).setBody("busy"))
        val item = newWebItem(server.url("/busy").toString())

        val failed = pipeline().runFor(item.id) as FetchPipeline.Outcome.Failed

        assertEquals(FetchErrorCode.HTTP_ERROR, failed.code)
        assertEquals(503, failed.httpStatus)
        assertTrue("5xx 是服务端一时抽风，值得再试", failed.retryable)
    }

    // ----------------------------------------------------- ③ 重定向

    @Test
    fun `重定向会被跟随并记录最终地址`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(302)
                .setHeader("Location", server.url("/final").toString())
        )
        server.enqueue(htmlResponse(NORMAL_PAGE, contentType = "text/html; charset=utf-8"))
        val item = newWebItem(server.url("/start").toString())

        assertTrue(pipeline().runFor(item.id) is FetchPipeline.Outcome.Saved)
        assertEquals("应当发了两次请求（原地址 + 跳转后）", 2, server.requestCount)
        assertEquals(CaptureState.OK, items.find(item.id)!!.captureState)
    }

    @Test
    fun `重定向超过 5 跳被判失败`() = runTest {
        // 排 6 次 302，链尾再给一个正常页。若没有闸门，OkHttp 会一路跟到底。
        repeat(6) { i ->
            server.enqueue(
                MockResponse().setResponseCode(302)
                    .setHeader("Location", server.url("/hop${i + 1}").toString())
            )
        }
        server.enqueue(htmlResponse(NORMAL_PAGE, contentType = "text/html; charset=utf-8"))
        val item = newWebItem(server.url("/hop0").toString())

        val failed = pipeline().runFor(item.id) as FetchPipeline.Outcome.Failed

        assertEquals(FetchErrorCode.TOO_MANY_REDIRECTS, failed.code)
        assertFalse("跳转太多次重试也一样", failed.retryable)
        assertEquals(CaptureState.FAILED, items.find(item.id)!!.captureState)
    }

    // --------------------------------------------------------- ④ 超时

    @Test
    fun `读超时落 TIMEOUT 且可重试`() = runTest {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val item = newWebItem(server.url("/slow").toString())

        val failed = pipeline(fetcher(readTimeoutMs = 300)).runFor(item.id) as FetchPipeline.Outcome.Failed

        assertEquals(FetchErrorCode.TIMEOUT, failed.code)
        assertTrue("超时是最该重试的一类", failed.retryable)
        assertEquals(FetchErrorCode.TIMEOUT.name, items.find(item.id)!!.errorCode)
    }

    // ------------------------------------------------------ ⑤ 超过 4 MiB

    @Test
    fun `超过 4 MiB 的响应被拒绝且不留快照`() = runTest {
        val huge = "a".repeat(5 * 1024 * 1024)
        server.enqueue(htmlResponse(huge, contentType = "text/html; charset=utf-8"))
        val item = newWebItem(server.url("/huge").toString())

        val failed = pipeline().runFor(item.id) as FetchPipeline.Outcome.Failed

        assertEquals(FetchErrorCode.TOO_LARGE, failed.code)
        assertFalse("超大页面重试也不会变小", failed.retryable)
        assertNull(items.find(item.id)!!.snapshotFile)
        assertEquals(0, snapshots.count())
    }

    /**
     * P7：单快照上限可配（默认 4 MiB）——把 `limits.maxBytes` 调小，同样一页就该判 TOO_LARGE。
     * 这条证明 `FetchPipeline` 真的读的是 `limits` 的 `maxBytes`，不是写死的常量。
     */
    @Test
    fun `快照限额可配：把单快照上限调小后同一页就判 TOO_LARGE`() = runTest {
        server.enqueue(htmlResponse(NORMAL_PAGE, contentType = "text/html; charset=utf-8"))
        val item = newWebItem(server.url("/tiny-limit").toString())

        val failed = pipeline(limits = SnapshotLimits(maxBytes = 100, quotaBytes = SnapshotStore.QUOTA_BYTES))
            .runFor(item.id) as FetchPipeline.Outcome.Failed

        assertEquals(FetchErrorCode.TOO_LARGE, failed.code)
        assertEquals(0, snapshots.count())
    }

    // ---------------------------------------------------- ⑥ 非 HTML

    @Test
    fun `非 HTML 的 Content-Type 被拒绝`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"ok\":true}")
        )
        val item = newWebItem(server.url("/api.json").toString())

        val failed = pipeline().runFor(item.id) as FetchPipeline.Outcome.Failed

        assertEquals(FetchErrorCode.UNSUPPORTED_TYPE, failed.code)
        assertFalse(failed.retryable)
    }

    @Test
    fun `缺省 Content-Type 的页面按 HTML 处理`() = runTest {
        // 一部分网关不发 Content-Type；直接拒绝会让用户看到「这不是网页」而明明能打开。
        server.enqueue(MockResponse().setResponseCode(200).setBody(NORMAL_PAGE))
        val item = newWebItem(server.url("/no-type").toString())

        assertTrue(pipeline().runFor(item.id) is FetchPipeline.Outcome.Saved)
        assertEquals(CaptureState.OK, items.find(item.id)!!.captureState)
    }

    // ------------------------------------------- ⑥b RSS XML（P8 真机反馈）

    private suspend fun newRssItem(url: String): Item {
        val item = Item(
            id = Ids.newItemId(),
            kind = ItemKind.RSS,
            title = "待抓取",
            body = "",
            url = url,
            siteName = "example.com",
            captureState = CaptureState.PENDING,
            createdAt = 1_700_000_000_000,
            updatedAt = 1_700_000_000_000,
            traceId = "abcd1234",
        )
        items.insert(item).getOrThrow()
        return item
    }

    /**
     * P8 真机反馈：RSS 的 `rss.xml` 返回 `text/xml`，P7 的 PageFetcher 只认 text/html →
     * 一进门就被 `UNSUPPORTED_TYPE`（「这个地址不是网页（不是 HTML）」）拦死。
     * 这条走真 socket + 真 Room：text/xml 的 RSS 2.0 → Saved，正文是 RssParser 渲染的条目。
     */
    @Test
    fun `RSS XML 的 text xml 响应能解析成订阅正文`() = runTest {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"><channel>
              <title>拾光测试订阅</title>
              <link>https://example.com/</link>
              <item><title>订阅第一条</title><link>https://example.com/a1</link><description>摘要甲</description></item>
              <item><title>订阅第二条</title><link>https://example.com/a2</link><description>摘要乙</description></item>
            </channel></rss>
        """.trimIndent()
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/xml; charset=utf-8")
                .setBody(xml)
        )
        val item = newRssItem(server.url("/rss.xml").toString())

        val outcome = pipeline().runFor(item.id)
        assertTrue("RSS XML 应抓成功，实际 $outcome", outcome is FetchPipeline.Outcome.Saved)

        val after = items.find(item.id)!!
        assertEquals(CaptureState.OK, after.captureState)
        assertEquals("成订阅的标题是 feed 的 channel/title", "拾光测试订阅", after.title)
        assertTrue("正文里要有第一条的标题", after.body.contains("订阅第一条"))
        assertTrue("链接在 XML 解析器下要读得到（HTML 解析器会吞掉 link 文本）", after.body.contains("https://example.com/a1"))
    }

    @Test
    fun `Atom 的 application atom xml 响应也能解析`() = runTest {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Atom 测试源</title>
              <entry><title>Atom 条目</title><link href="https://example.com/atom-1"/><summary>摘要</summary></entry>
            </feed>
        """.trimIndent()
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "application/atom+xml")
                .setBody(xml)
        )
        val item = newRssItem(server.url("/atom.xml").toString())

        val outcome = pipeline().runFor(item.id)
        assertTrue("Atom XML 应抓成功，实际 $outcome", outcome is FetchPipeline.Outcome.Saved)
        assertTrue(items.find(item.id)!!.body.contains("Atom 条目"))
        assertTrue(items.find(item.id)!!.body.contains("https://example.com/atom-1"))
    }

    @Test
    fun `RSS XML 的空文档仍判 EMPTY_DOCUMENT`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/xml")
                .setBody("")
        )
        val item = newRssItem(server.url("/empty.xml").toString())

        val failed = pipeline().runFor(item.id) as FetchPipeline.Outcome.Failed
        assertEquals(FetchErrorCode.EMPTY_DOCUMENT, failed.code)
    }

    // ------------------------------------------------------ ⑦ 空文档

    @Test
    fun `空文档落 EMPTY_DOCUMENT`() = runTest {
        server.enqueue(htmlResponse("", contentType = "text/html; charset=utf-8"))
        val item = newWebItem(server.url("/empty").toString())

        val failed = pipeline().runFor(item.id) as FetchPipeline.Outcome.Failed

        assertEquals(FetchErrorCode.EMPTY_DOCUMENT, failed.code)
        assertEquals(0, snapshots.count())
    }

    // -------------------------------------------------- ⑧ charset 嗅探

    @Test
    fun `按 meta charset 嗅探非 UTF-8 页面`() = runTest {
        val gbk = Charset.forName("GBK")
        val html = """
            <html><head><meta charset="gbk"><title>中文标题</title></head>
            <body><article><p>这是用 GBK 编码的正文，如果按 UTF-8 解会变成乱码。</p></article></body></html>
        """.trimIndent()
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/html")
                .setBody(Buffer().write(html.toByteArray(gbk)))
        )
        val item = newWebItem(server.url("/gbk").toString())

        assertTrue(pipeline().runFor(item.id) is FetchPipeline.Outcome.Saved)

        val after = items.find(item.id)!!
        assertEquals("中文标题", after.title)
        assertTrue("正文必须是正确解码的中文，不能是乱码", after.body.contains("GBK 编码的正文"))
    }

    // ------------------------------------------------ ⑨ readability 降级

    /**
     * 降级判据的实证（[[D-006]] K18）。
     *
     * **样本为什么是「只有一张图片」而不是「只有一个 div 一句话」**：
     * 这条用例最初拿 `<div>x</div>` 当「抽不出正文」的样本，跑出来 `degraded=false`，
     * 一度以为实现坏了。写探针实测才发现：那个页面 readability **确实抽到了 `x`**，
     * 它没失败，只是页面本来就只有一个字。拿错样本验降级，最后只会逼着实现把
     * 「页面上只有一个字」也判成降级。
     *
     * 真正抽不出正文的是「去掉标题后什么都不剩」的页面：只有图、只有脚本、
     * 或 body 就是空的。这类页面上 readability4j 不返回空，而是把 `<title>` 当正文返回，
     * 所以判据必须是「减去标题后还剩不剩实义字符」，不能是「内容是不是空串」。
     */
    @Test
    fun `抽不出正文时降级并记 DEGRADED`() = runTest {
        // 只有一张图：没有可读文字，去掉标题后什么都不剩。
        val prose = "<html><head><title>图片页</title></head><body>" +
            "<img src=\"/only.png\"></body></html>"
        server.enqueue(htmlResponse(prose, contentType = "text/html; charset=utf-8"))
        val item = newWebItem(server.url("/prose").toString())

        val outcome = pipeline().runFor(item.id)

        // 降级仍然算成功：抽到脏正文也比「这个页面抓不了」有用。
        assertTrue("降级应仍算 Saved，实际 $outcome", outcome is FetchPipeline.Outcome.Saved)
        val stages = stagesOf(item.id)
        assertTrue(
            "EXTRACT 必须记 DEGRADED，否则「某站点总抓出菜单」查不出来",
            stages.contains(AttemptStage.EXTRACT to AttemptStatus.DEGRADED),
        )
        assertEquals(CaptureState.OK, items.find(item.id)!!.captureState)
        assertEquals("标题仍要取到", "图片页", items.find(item.id)!!.title)
    }

    // ------------------------------------------- 迟到的旧结果不得覆盖新结果

    @Test
    fun `用户先改过时只认领快照不覆盖正文`() = runTest {
        server.enqueue(htmlResponse(NORMAL_PAGE, contentType = "text/html; charset=utf-8"))
        val item = newWebItem(server.url("/conflict").toString())
        // 模拟「抓取发起之后，用户改了标题」。
        items.updateContent(item.id, title = "我自己写的标题", body = "我自己写的正文", now = 1_700_000_009_000)
            .getOrThrow()

        val outcome = pipeline().run(item.id, item.url!!, item.traceId, expectedUpdatedAt = item.updatedAt)

        assertTrue(outcome is FetchPipeline.Outcome.Saved)
        val after = items.find(item.id)!!
        assertEquals("用户写的标题不许被覆盖", "我自己写的标题", after.title)
        assertEquals("用户写的正文不许被覆盖", "我自己写的正文", after.body)
        assertEquals("但抓取状态要推进", CaptureState.OK, after.captureState)
        assertNotNull("快照仍要认领", after.snapshotFile)
        assertTrue(
            "SAVE 必须记 DEGRADED，否则下次排查会以为正文也该被更新",
            stagesOf(item.id).contains(AttemptStage.SAVE to AttemptStatus.DEGRADED),
        )
    }

    @Test
    fun `抓取期间条目被删时清理孤儿快照`() = runTest {
        server.enqueue(htmlResponse(NORMAL_PAGE, contentType = "text/html; charset=utf-8"))
        val item = newWebItem(server.url("/gone").toString())
        items.hardDelete(item.id).getOrThrow()

        val outcome = pipeline().run(item.id, item.url!!, item.traceId, expectedUpdatedAt = item.updatedAt)

        assertEquals(FetchPipeline.Outcome.ItemGone, outcome)
        assertEquals("没有 DB 行的快照必须被删掉", 0, snapshots.count())
    }

    // ------------------------------------------------ 入口与安全

    @Test
    fun `条目不存在时直接返回 ItemGone 而不发请求`() = runTest {
        val outcome = pipeline().runFor(Ids.newItemId())

        assertEquals(FetchPipeline.Outcome.ItemGone, outcome)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `生产模式拦截明文 http`() = runTest {
        server.enqueue(htmlResponse(NORMAL_PAGE, contentType = "text/html; charset=utf-8"))
        val item = newWebItem(server.url("/plain").toString())

        // 这里刻意用默认的 cleartextAllowed=false：生产容器就是这样构造的。
        val productionLike = PageFetcher(client = PageFetcher.client())
        val failed = pipeline(productionLike).runFor(item.id) as FetchPipeline.Outcome.Failed

        assertEquals(FetchErrorCode.CLEARTEXT_BLOCKED, failed.code)
        assertEquals("拦截发生在发请求之前", 0, server.requestCount)
    }

    @Test
    fun `桩地址不会被误判成抓取成功`() = runTest {
        // 防止「server 没起但测试仍绿」：url 指向一个必然连不上的端口。
        val item = newWebItem("http://127.0.0.1:1/nowhere")
        val outcome = pipeline().runFor(item.id)

        assertTrue("连不上必须是失败，实际 $outcome", outcome is FetchPipeline.Outcome.Failed)
        assertEquals(CaptureState.FAILED, items.find(item.id)!!.captureState)
        assertNotNull(items.find(item.id)!!.errorCode)
    }

    // ---------------------------------------------- ⑨ 1.1.0 Jina 优先 + 本地兜底

    @Test
    fun `Jina 成功时不回落本地，正文与快照都是 Markdown`() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/plain; charset=utf-8")
                .setBody(JINA_PAGE)
        )
        val item = newWebItem(server.url("/jina-target").toString())
        val outcome = pipeline(jina = jinaAgainst(server)).runFor(item.id)

        assertTrue("期望 Saved，实际 $outcome", outcome is FetchPipeline.Outcome.Saved)
        assertEquals("Jina 成功就不该再打本地页", 1, server.requestCount)
        val after = items.find(item.id)!!
        assertEquals(CaptureState.OK, after.captureState)
        assertEquals("标题用 Jina 返回的 Title", "Jina 标题", after.title)
        assertEquals("正文直接用 Jina 的 Markdown", "# 来自 Jina 的正文\n\n第二段", after.body)
        assertTrue("Jina 路径也要落 .md 快照", after.snapshotFile!!.endsWith(".md"))
        assertFalse("Markdown 快照不该带 HTML 文档头", after.body.contains("<!DOCTYPE"))
        val stages = stagesOf(item.id)
        assertTrue(stages.contains(AttemptStage.FETCH_HTTP to AttemptStatus.OK))
        assertTrue(stages.contains(AttemptStage.EXTRACT to AttemptStatus.OK))
        assertTrue(stages.contains(AttemptStage.SNAPSHOT to AttemptStatus.OK))
        val http = logs.observeByItem(item.id).first().first { it.stage == AttemptStage.FETCH_HTTP }
        assertTrue("取页记录应标明走了 Jina：${http.message}", http.message.orEmpty().contains("Jina"))
    }

    @Test
    fun `Jina 失败会记 DEGRADED 并回落本地，本地结果仍存 Markdown`() = runTest {
        server.enqueue(MockResponse().setResponseCode(503).setBody("jina busy"))
        server.enqueue(htmlResponse(NORMAL_PAGE, contentType = "text/html; charset=utf-8"))
        val item = newWebItem(server.url("/fallback").toString())
        val outcome = pipeline(jina = jinaAgainst(server)).runFor(item.id)

        assertTrue("回落本地后应成功，实际 $outcome", outcome is FetchPipeline.Outcome.Saved)
        assertEquals("一次 Jina + 一次本地", 2, server.requestCount)
        val after = items.find(item.id)!!
        assertEquals("本地回落后标题取 og:title", "拾光测试页", after.title)
        assertTrue(after.body.contains("这是一段正文"))
        assertTrue(after.snapshotFile!!.endsWith(".md"))
        val stages = stagesOf(item.id)
        assertTrue(
            "Jina 失败要显式记一条 DEGRADED，不能悄悄回落",
            stages.contains(AttemptStage.FETCH_HTTP to AttemptStatus.DEGRADED),
        )
        assertTrue(stages.contains(AttemptStage.FETCH_HTTP to AttemptStatus.OK))
        assertTrue(stages.contains(AttemptStage.SNAPSHOT to AttemptStatus.OK))
        val markdown = snapshots.read(item.id, after.snapshotSha256, after.snapshotFile).getOrThrow()
        assertTrue("本地 HTML 转出来的快照也应是 Markdown 标题", markdown.contains("# 拾光测试页"))
    }

    private fun htmlResponse(body: String, contentType: String) =
        MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", contentType)
            .setBody(body)

    private companion object {
        /** 固定时钟的基准时刻（2026-12-23T11:03:20+08:00 左右）。测试里所有时间断言都以它为参照。 */
        const val CLOCK_BASE = 1_766_500_000_000L

        /** Jina Reader 的纯文本响应样例。 */
        val JINA_PAGE = """
            Title: Jina 标题
            URL Source: https://example.com/jina
            Published Time: 2026-12-01T08:00:00Z

            Markdown Content:
            # 来自 Jina 的正文

            第二段
        """.trimIndent()

        /** 一个能被 readability 抽出正文的「正常网页」。 */
        val NORMAL_PAGE = """
            <html lang="zh-CN">
            <head>
              <meta charset="utf-8">
              <title>页面标题（会被 og:title 覆盖）</title>
              <meta property="og:title" content="拾光测试页">
              <meta property="og:description" content="这是一段摘要">
              <meta property="og:site_name" content="拾光">
              <meta property="article:published_time" content="2026-12-01T08:00:00Z">
            </head>
            <body>
              <nav>首页 / 目录 / 关于</nav>
              <article>
                <h1>拾光测试页</h1>
                <p>这是一段正文，足够长以至于抽取器不会把它当成导航。
                它需要包含足够多的中文字符，才能通过 readability 的字数阈值判定。
                所以这里继续补一些句子：拾光是一个用来收集与分类网上看到的东西的工具。</p>
                <p>第二段正文。再补一些内容让整段足够长，避免被当成空文档丢掉。</p>
              </article>
              <footer>版权所有</footer>
            </body>
            </html>
        """.trimIndent()
    }
}
