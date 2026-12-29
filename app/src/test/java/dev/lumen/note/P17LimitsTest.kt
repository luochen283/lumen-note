package dev.lumen.note

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.lumen.note.core.data.FeedRepositoryImpl
import dev.lumen.note.core.data.LimitInputResult
import dev.lumen.note.core.data.MB
import dev.lumen.note.core.data.ShiguangDatabase
import dev.lumen.note.core.data.SnapshotLimits
import dev.lumen.note.core.data.SnapshotStore
import dev.lumen.note.core.data.parseLimitInput
import dev.lumen.note.core.data.validateLimits
import dev.lumen.note.core.model.FeedSource
import dev.lumen.note.core.model.Ids
import dev.lumen.note.core.rss.FeedRefreshPipeline
import dev.lumen.note.core.web.FetchErrorCode
import dev.lumen.note.core.web.JinaFetcher
import dev.lumen.note.core.web.PageFetcher
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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
 * P17 · B2：快照限额改成可填数字 + 限额贯通抓取层。
 *
 * 钉住六件事：
 * ① `parseLimitInput` 的拒绝矩阵（4.5 / 1e9 / 空格 / 全角 / 0 / 999999 / true）；
 * ② 合法输入 → 字节数；
 * ③ 硬边界 1–64 MB、16–4096 MB 与 quota ≥ max × 4（不静默夹紧，给中文提示）；
 * ④ PageFetcher / JinaFetcher 的 `limits` 覆盖写死的 4 MiB、且每次 fetch 现读；
 * ⑤ FeedRefreshPipeline 成功写快照后会按 `quotaBytes` 调 `SnapshotStore.prune`。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class P17LimitsTest {

    private lateinit var tempDir: File
    private lateinit var snapshots: SnapshotStore

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("shiguang-p17-limits-test").toFile()
        snapshots = SnapshotStore(File(tempDir, "snapshots"))
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    // ------------------------------------------------------------ ① 解析拒绝矩阵

    @Test
    fun `parseLimitInput 拒绝矩阵：4点5、1e9、空格、全角、0、999999、true 全被拒且给中文原因`() {
        val bad = listOf("4.5", "1e9", " 12 ", "１２", "0", "999999", "true")
        for (raw in bad) {
            val result = parseLimitInput(raw)
            assertTrue("「$raw」应被拒，实际 $result", result is LimitInputResult.Invalid)
            val reason = (result as LimitInputResult.Invalid).reason
            assertTrue("「$raw」的拒绝原因应是中文：$reason", Regex("[\\u4e00-\\u9fff]").containsMatchIn(reason))
        }
    }

    @Test
    fun `parseLimitInput 还拒绝空串、千分位、正负号、前导零`() {
        for (raw in listOf("", "1,000", "+8", "-8", "08")) {
            assertTrue("「$raw」应被拒", parseLimitInput(raw) is LimitInputResult.Invalid)
        }
    }

    @Test
    fun `parseLimitInput 合法输入：先正则再 toLong 再乘 MB`() {
        fun bytes(raw: String): Long = (parseLimitInput(raw) as LimitInputResult.Valid).bytes

        assertEquals(1L * MB, bytes("1"))
        assertEquals(8L * MB, bytes("8"))
        assertEquals(16L * MB, bytes("16"))
        assertEquals(64L * MB, bytes("64"))
        assertEquals(4096L * MB, bytes("4096"))
        assertEquals(99999L * MB, bytes("99999"))
    }

    // ------------------------------------------------------ ② 硬边界 / quota ≥ max×4

    @Test
    fun `validateLimits 边界：1、64、16、4096 MB 合法，null 表示通过`() {
        assertNull(validateLimits(1L * MB, 16L * MB))
        assertNull(validateLimits(64L * MB, 4096L * MB))
        assertNull(validateLimits(4L * MB, 16L * MB))
        assertNull(validateLimits(4L * MB, 256L * MB))
        assertNull("默认 4 MiB / 200 MiB 应合法", validateLimits(SnapshotStore.MAX_SNAPSHOT_BYTES, SnapshotStore.QUOTA_BYTES))
    }

    @Test
    fun `validateLimits 越界给具体中文提示，不静默夹紧`() {
        assertTrue(validateLimits(1L * MB - 1, 16L * MB)!!.contains("1 MB"))
        assertTrue(validateLimits(64L * MB + 1, 4096L * MB)!!.contains("64 MB"))
        assertTrue(validateLimits(4L * MB, 16L * MB - 1)!!.contains("16 MB"))
        assertTrue(validateLimits(4L * MB, 4096L * MB + 1)!!.contains("4096 MB"))
        assertNotNull("0 也不能被当成合法（不夹紧）", validateLimits(0L, 0L))
    }

    @Test
    fun `validateLimits 强制 quota 至少是 max 的 4 倍`() {
        val msg = validateLimits(16L * MB, 32L * MB)
        assertNotNull("16 MB 单张 + 32 MB 总配额：不足 4 倍，应拒", msg)
        assertTrue("提示里要说清 4 倍：$msg", msg!!.contains("4 倍"))

        // 判据原句：配额设成 8 MB、单张设成 16 MB → 拒绝并提示。
        assertNotNull(validateLimits(16L * MB, 8L * MB))

        assertNull("刚好 4 倍是合法边界", validateLimits(16L * MB, 64L * MB))
    }

    @Test
    fun `SnapshotLimits 旧构造仍可编译且构造器不做 require`() {
        val default = SnapshotLimits()
        assertEquals(SnapshotStore.MAX_SNAPSHOT_BYTES, default.maxBytes)
        assertEquals(SnapshotStore.QUOTA_BYTES, default.quotaBytes)
        assertEquals(1L * MB, default.minBytes)

        // FetchPipelineTest 用的就是这个小值：构造不能 require 拒绝。
        val tiny = SnapshotLimits(maxBytes = 100, quotaBytes = SnapshotStore.QUOTA_BYTES)
        assertEquals(100L, tiny.maxBytes)
        assertEquals(SnapshotStore.QUOTA_BYTES, tiny.quotaBytes)
    }

    // ------------------------------------------- ③ PageFetcher 动态限额（MockWebServer）

    private fun testClient() = PageFetcher.client(
        connectTimeoutMs = 2_000,
        readTimeoutMs = 5_000,
        callTimeoutMs = 10_000,
    )

    private fun htmlPage(payloadBytes: Int): String =
        "<html><head><meta charset=\"utf-8\"><title>大页</title></head>" +
            "<body><p>" + "a".repeat(payloadBytes) + "</p></body></html>"

    private fun htmlResponse(body: String) = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "text/html; charset=utf-8")
        .setBody(body)

    @Test
    fun `PageFetcher 读 limits 的 maxBytes：8 MB 设置下 6 MB 页成功，默认 4 MiB 仍拒`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val page = htmlPage(6 * 1024 * 1024)
            repeat(2) { server.enqueue(htmlResponse(page)) }
            val url = server.url("/big").toString()

            val defaultFetcher = PageFetcher(client = testClient(), cleartextAllowed = true)
            val rejected = defaultFetcher.fetch(url) as PageFetcher.Outcome.Failure
            assertEquals("没注入 limits 时仍按旧 4 MiB 常量拒", FetchErrorCode.TOO_LARGE, rejected.code)

            val wide = PageFetcher(
                client = testClient(),
                cleartextAllowed = true,
                limits = { SnapshotLimits(maxBytes = 8L * MB, quotaBytes = 32L * MB) },
            )
            val ok = wide.fetch(url)
            assertTrue("8 MB 限额下 6 MB 页应 Success，实际 $ok", ok is PageFetcher.Outcome.Success)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `PageFetcher 的 limits 每次 fetch 重新读——改大立刻生效`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val page = htmlPage(2_000)
            server.enqueue(htmlResponse(page))
            server.enqueue(htmlResponse(page))
            var current = SnapshotLimits(maxBytes = 500, quotaBytes = 2_000)
            val fetcher = PageFetcher(
                client = testClient(),
                cleartextAllowed = true,
                limits = { current },
            )
            val url = server.url("/dynamic").toString()

            val first = fetcher.fetch(url) as PageFetcher.Outcome.Failure
            assertEquals(FetchErrorCode.TOO_LARGE, first.code)

            current = SnapshotLimits(maxBytes = 4_096, quotaBytes = 16_384)
            val second = fetcher.fetch(url)
            assertTrue("同一个 fetcher 第二次 fetch 就该用新限额", second is PageFetcher.Outcome.Success)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `PageFetcher 旧 maxBodyBytes 参数仍生效（limits=null）`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val page = htmlPage(2_000)
            server.enqueue(htmlResponse(page))
            val fetcher = PageFetcher(
                client = testClient(),
                maxBodyBytes = 4_096,
                cleartextAllowed = true,
            )
            val out = fetcher.fetch(server.url("/legacy").toString())
            assertTrue("没注入 limits 时用 maxBodyBytes=4096，应成功", out is PageFetcher.Outcome.Success)
        } finally {
            server.shutdown()
        }
    }

    // ---------------------------------------------- ④ JinaFetcher 动态限额

    private fun jinaBody(payloadBytes: Int): String =
        "Title: Jina 大文件\n\nURL Source: https://example.com/big\n\nMarkdown Content:\n" + "a".repeat(payloadBytes)

    @Test
    fun `JinaFetcher 读 limits 的 maxBytes：8 MB 设置下 6 MB 正文成功，默认 4 MiB 仍拒`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val body = jinaBody(6 * 1024 * 1024)
            repeat(2) {
                server.enqueue(
                    MockResponse().setResponseCode(200)
                        .setHeader("Content-Type", "text/plain; charset=utf-8")
                        .setBody(body)
                )
            }
            val baseUrl = server.url("/jina/").toString()

            val defaultFetcher = JinaFetcher(client = testClient(), baseUrl = baseUrl)
            val rejected = defaultFetcher.fetch("https://example.com/big") as JinaFetcher.Outcome.Failure
            assertEquals(FetchErrorCode.TOO_LARGE, rejected.code)

            val wide = JinaFetcher(
                client = testClient(),
                baseUrl = baseUrl,
                limits = { SnapshotLimits(maxBytes = 8L * MB, quotaBytes = 32L * MB) },
            )
            val ok = wide.fetch("https://example.com/big")
            assertTrue("8 MB 限额下 6 MB 正文应 Success，实际 $ok", ok is JinaFetcher.Outcome.Success)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `JinaFetcher 的 limits 每次 fetch 重新读——改大立刻生效`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val body = jinaBody(500)
            server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/plain; charset=utf-8").setBody(body))
            server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/plain; charset=utf-8").setBody(body))
            var current = SnapshotLimits(maxBytes = 100, quotaBytes = 400)
            val fetcher = JinaFetcher(
                client = testClient(),
                baseUrl = server.url("/jina/").toString(),
                limits = { current },
            )

            val first = fetcher.fetch("https://example.com/x") as JinaFetcher.Outcome.Failure
            assertEquals(FetchErrorCode.TOO_LARGE, first.code)

            current = SnapshotLimits(maxBytes = 4_096, quotaBytes = 16_384)
            val second = fetcher.fetch("https://example.com/x")
            assertTrue("同一个 JinaFetcher 第二次 fetch 就该用新限额", second is JinaFetcher.Outcome.Success)
        } finally {
            server.shutdown()
        }
    }

    // ---------------------------------------- ⑤ FeedRefreshPipeline 写完快照后 prune

    @Test
    fun `FeedRefreshPipeline 成功写快照后按 quotaBytes 调 prune，最旧快照被清掉`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, ShiguangDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val feeds = FeedRepositoryImpl(db)
        val server = MockWebServer()
        server.start()
        try {
            val sourceId = Ids.newItemId()
            feeds.insertSource(
                FeedSource(
                    id = sourceId,
                    url = server.url("/rss.xml").toString(),
                    title = "P17 订阅",
                    siteName = "example.com",
                    createdAt = 1L,
                    updatedAt = 1L,
                )
            )
            val articleUrl = server.url("/article").toString()
            val rss = FEED_RSS.replace("https://example.com/new", articleUrl)
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "application/rss+xml; charset=utf-8")
                    .setBody(rss)
            )
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "text/html; charset=utf-8")
                    .setBody(P17_ARTICLE_HTML)
            )

            // 一份远早于现在、体积很大的旧快照：quota 很小（50 KB）时它应被 prune 掉。
            val old = snapshots.write(Ids.newItemId(), "x".repeat(200_000)).getOrThrow()
            val oldFile = File(snapshots.root(), old.fileName)
            assertTrue(oldFile.setLastModified(1L))
            assertEquals(1, snapshots.count())

            val pipeline = FeedRefreshPipeline(
                fetcher = PageFetcher(cleartextAllowed = true),
                feeds = feeds,
                snapshots = snapshots,
                limits = { SnapshotLimits(maxBytes = SnapshotStore.MAX_SNAPSHOT_BYTES, quotaBytes = 50_000L) },
                now = { 1_000L },
            )
            val out = pipeline.refresh(sourceId)
            assertTrue("应 Refreshed，实际 $out", out is FeedRefreshPipeline.Outcome.Refreshed)
            assertTrue("最新一条应挂上快照", (out as FeedRefreshPipeline.Outcome.Refreshed).snapshotted)

            assertFalse("超配额时最旧快照应被 prune 删掉（此前 FeedRefreshPipeline 从不调 prune）", oldFile.exists())
            assertEquals("旧快照删了、新快照还在，只剩 1 个文件", 1, snapshots.count())
            val latest = feeds.latestEntry(sourceId)!!
            assertNotNull(latest.snapshotFile)
            assertTrue(
                "新快照仍要能读回",
                snapshots.read(latest.id, latest.snapshotSha256, latest.snapshotFile).isSuccess,
            )
        } finally {
            server.shutdown()
            db.close()
        }
    }

    private companion object {
        val FEED_RSS = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"><channel>
              <title>P17 订阅</title>
              <item><title>最新一篇</title><link>https://example.com/new</link><description>新摘要</description></item>
            </channel></rss>
        """.trimIndent()

        val P17_ARTICLE_HTML = """
            <html lang="zh-CN">
            <head><meta charset="utf-8"><title>新文章</title></head>
            <body>
              <article>
                <h1>新文章</h1>
                <p>这是一段正文，足够长以至于抽取器不会把它当成导航。它需要包含足够多的中文字符，才能通过 readability 的字数阈值判定。所以这里继续补一些句子：拾光是一个用来收集与分类网上看到的东西的工具。</p>
                <p>第二段正文。再补一些内容让整段足够长，避免被当成空文档丢掉。</p>
              </article>
            </body>
            </html>
        """.trimIndent()
    }
}
