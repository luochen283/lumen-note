package dev.lumen.note

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.lumen.note.core.data.CaptureLogRepositoryImpl
import dev.lumen.note.core.data.FeedRepositoryImpl
import dev.lumen.note.core.data.ItemRepositoryImpl
import dev.lumen.note.core.data.ShiguangDatabase
import dev.lumen.note.core.data.SnapshotStore
import dev.lumen.note.core.data.TaskDao
import dev.lumen.note.core.model.AttemptStage
import dev.lumen.note.core.model.AttemptStatus
import dev.lumen.note.core.model.CaptureState
import dev.lumen.note.core.model.FeedSource
import dev.lumen.note.core.model.FeedState
import dev.lumen.note.core.model.Ids
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.core.model.Task
import dev.lumen.note.core.model.TaskKind
import dev.lumen.note.core.model.TaskStatus
import dev.lumen.note.core.rss.FeedRefreshPipeline
import dev.lumen.note.core.task.ContentRouter
import dev.lumen.note.core.task.FeedRefreshProcessor
import dev.lumen.note.core.task.FetchProcessor
import dev.lumen.note.core.task.IngestionRouter
import dev.lumen.note.core.task.PermanentTaskFailure
import dev.lumen.note.core.task.Processor
import dev.lumen.note.core.task.TaskDispatch
import dev.lumen.note.core.task.TaskQueue
import dev.lumen.note.core.task.TaskWorker
import dev.lumen.note.core.task.defaultTaskRouter
import dev.lumen.note.core.web.FetchPipeline
import dev.lumen.note.core.web.PageFetcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/**
 * P17 · B4：统一 Task 信封 + ContentRouter + TaskQueue 的验收（Robolectric + 真 Room 内存库）。
 *
 * 钉住十件事：
 * ① 同一 payload 入队 10 次 → 1 行，且返回同一个 id；
 * ② dedupeKey = kind.name + ":" + sha256(payload) 小写 hex；
 * ③ claimNext 只认领 nextAt <= now 的 PENDING；
 * ④ 成功 → DONE；
 * ⑤ 失败 → attempts+1 重排 PENDING → 次数用尽 DEAD；
 * ⑥ Router 按 kind + payload.contentType 选 Processor；
 * ⑦ B4 ②③：IngestionRouter 分流（web.page / rss.feed / 便签不排）与 ENQUEUED 日志；
 * ⑧ reschedulePending 只扫 PENDING，队里有活才唤醒；
 * ⑨ enqueue 复位已结束的行、不打断 RUNNING；PermanentTaskFailure 直接 DEAD；
 * ⑩ FetchProcessor / FeedRefreshProcessor 经默认路由器与 tasks 队列跑通；TaskWorker 唯一名按 kind 分。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class P17TaskTest {

    private lateinit var db: ShiguangDatabase
    private lateinit var dao: TaskDao
    private lateinit var queue: TaskQueue
    private lateinit var snapshots: SnapshotStore
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ShiguangDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.taskDao()
        queue = TaskQueue(dao)
        tempDir = Files.createTempDirectory("shiguang-p17-task").toFile()
        snapshots = SnapshotStore(File(tempDir, "snapshots"))
    }

    @After
    fun tearDown() {
        db.close()
        tempDir.deleteRecursively()
    }

    private fun item(
        id: String,
        kind: ItemKind = ItemKind.WEB,
        url: String? = "https://example.com/$id",
        state: CaptureState = CaptureState.PENDING,
    ) = Item(
        id = id,
        kind = kind,
        title = "待抓取",
        body = "",
        url = url,
        captureState = state,
        createdAt = 1_000L,
        updatedAt = 1_000L,
        traceId = "trace-$id",
    )

    private class RecordingDispatch : TaskDispatch {
        val scheduled = mutableListOf<TaskKind>()
        override fun schedule(kind: TaskKind) {
            scheduled += kind
        }
    }

    // ---------------------------------------------------------------- ① 幂等入队

    @Test
    fun `enqueue 同一 payload 10 次只落 1 行并返回同 id`() = runTest {
        val payload = FetchProcessor.payload("item-1", "trace-1")
        val ids = (0 until 10).map { queue.enqueue(TaskKind.FETCH, payload, now = 1_000L).id }

        assertEquals(1, ids.distinct().size)
        assertEquals(1, dao.count())
        val row = dao.all().single()
        assertEquals(TaskStatus.PENDING.name, row.status)
        assertEquals(0, row.attempts)
        assertEquals(1_000L, row.nextAt)
        assertEquals(TaskQueue.dedupeKey(TaskKind.FETCH, payload), row.dedupeKey)
    }

    @Test
    fun `dedupeKey 是 kind 名加冒号加 sha256 小写 hex`() = runTest {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            TaskQueue.sha256Hex("abc"),
        )
        val payload = FetchProcessor.payload("item-1", "trace-1")
        assertEquals("FETCH:" + TaskQueue.sha256Hex(payload), TaskQueue.dedupeKey(TaskKind.FETCH, payload))
        assertEquals(64, TaskQueue.sha256Hex(payload).length)
        assertEquals(TaskQueue.sha256Hex(payload).lowercase(), TaskQueue.sha256Hex(payload))

        // 同一个 payload 换 kind 是另一条任务（不被对方去重）
        val a = queue.enqueue(TaskKind.FETCH, payload, 1L)
        val b = queue.enqueue(TaskKind.CLASSIFY, payload, 1L)
        assertTrue(a.id != b.id)
        assertEquals(2, dao.count())
    }

    // ---------------------------------------------------------------- ③ claimNext

    @Test
    fun `claimNext 只取 nextAt 小于等于 now 的 PENDING`() = runTest {
        val a = queue.enqueue(TaskKind.FETCH, FetchProcessor.payload("a", "ta"), now = 100L)
        val b = queue.enqueue(TaskKind.FETCH, FetchProcessor.payload("b", "tb"), now = 200L)

        assertNull(dao.claimNext(99L))
        val claimedA = dao.claimNext(100L)
        assertEquals(a.id, claimedA?.id)
        assertEquals(TaskStatus.RUNNING.name, claimedA?.status)
        // 认领后变 RUNNING → 同刻再认领拿不到它（b 还没到期）
        assertNull(dao.claimNext(100L))
        assertEquals(b.id, dao.claimNext(200L)?.id)
        assertNull(dao.claimNext(1_000L))
    }

    // ---------------------------------------------------------------- ④ 成功 → DONE

    @Test
    fun `runNext 成功 把任务标成 DONE`() = runTest {
        val payload = FetchProcessor.payload("item-1", "trace-1")
        val t = queue.enqueue(TaskKind.FETCH, payload, 1_000L)

        var seen: String? = null
        val router = ContentRouter(
            listOf(
                ContentRouter.Route(
                    TaskKind.FETCH,
                    FetchProcessor.CONTENT_TYPE,
                    object : Processor {
                        override suspend fun handle(payload: String): Result<Unit> {
                            seen = payload
                            return Result.success(Unit)
                        }
                    },
                )
            )
        )

        val out = queue.runNext(1_000L, router)
        assertTrue(out is TaskQueue.Outcome.Succeeded)
        assertEquals(t.id, (out as TaskQueue.Outcome.Succeeded).task.id)
        assertEquals(payload, seen)

        val row = dao.find(t.id)!!
        assertEquals(TaskStatus.DONE.name, row.status)
        assertEquals(0, row.attempts)
        assertTrue(queue.runNext(1_000L, router) is TaskQueue.Outcome.Idle)
    }

    // ---------------------------------------------------------------- ⑤ 失败 → 重试 → DEAD

    @Test
    fun `runNext 失败 attempts 加 1 先重排 PENDING 用尽后 DEAD`() = runTest {
        val t = queue.enqueue(TaskKind.FETCH, FetchProcessor.payload("item-1", "trace-1"), 0L)
        var calls = 0
        val router = ContentRouter(
            listOf(
                ContentRouter.Route(
                    TaskKind.FETCH,
                    FetchProcessor.CONTENT_TYPE,
                    object : Processor {
                        override suspend fun handle(payload: String): Result<Unit> {
                            calls += 1
                            return Result.failure(IllegalStateException("boom"))
                        }
                    },
                )
            )
        )

        val r1 = queue.runNext(0L, router)
        assertTrue(r1 is TaskQueue.Outcome.RetryScheduled)
        var row = dao.find(t.id)!!
        assertEquals(TaskStatus.PENDING.name, row.status)
        assertEquals(1, row.attempts)
        assertEquals(30_000L, row.nextAt)
        assertEquals(TaskQueue.backoffMs(1), row.nextAt)
        assertTrue(queue.runNext(29_999L, router) is TaskQueue.Outcome.Idle)

        val r2 = queue.runNext(30_000L, router)
        assertTrue(r2 is TaskQueue.Outcome.RetryScheduled)
        row = dao.find(t.id)!!
        assertEquals(2, row.attempts)
        assertEquals(30_000L + 60_000L, row.nextAt)

        val r3 = queue.runNext(90_000L, router)
        assertTrue(r3 is TaskQueue.Outcome.Dead)
        row = dao.find(t.id)!!
        assertEquals(TaskStatus.DEAD.name, row.status)
        assertEquals(3, row.attempts)
        assertEquals(TaskQueue.MAX_ATTEMPTS, row.attempts)
        assertEquals(3, calls)
        // DEAD 之后不再被认领
        assertTrue(queue.runNext(1_000_000L, router) is TaskQueue.Outcome.Idle)
        assertEquals(3, calls)
    }

    // ---------------------------------------------------------------- ⑥ Router

    @Test
    fun `Router 按 kind 和 payload contentType 选 Processor`() = runTest {
        val seen = mutableListOf<String>()
        fun proc(tag: String) = object : Processor {
            override suspend fun handle(payload: String): Result<Unit> {
                seen += tag
                return Result.success(Unit)
            }
        }
        val fetchPage = proc("fetch-page")
        val classifyPage = proc("classify-page")
        val router = ContentRouter(
            listOf(
                ContentRouter.Route(TaskKind.FETCH, "web.page", fetchPage),
                ContentRouter.Route(TaskKind.CLASSIFY, "web.page", classifyPage),
            )
        )

        assertSame(fetchPage, router.resolve(TaskKind.FETCH, """{"contentType":"web.page"}"""))
        assertSame(classifyPage, router.resolve(TaskKind.CLASSIFY, """{"contentType":"web.page"}"""))
        assertSame(
            classifyPage,
            router.resolve(Task(id = "x", kind = TaskKind.CLASSIFY, payload = """{"contentType":"web.page"}""")),
        )
        assertNull(router.resolve(TaskKind.FETCH, """{"contentType":"other"}"""))
        assertNull(router.resolve(TaskKind.FETCH, """{"noContentType":1}"""))
        assertNull(router.resolve(TaskKind.FETCH, """{"contentType":123}"""))
        assertNull(router.resolve(TaskKind.FETCH, "not json"))
        assertNull(router.resolve(TaskKind.INDEX, """{"contentType":"web.page"}"""))
        assertEquals("web.page", ContentRouter.contentTypeOf("""{"contentType":"web.page"}"""))

        // 经 TaskQueue 走一遍：按 contentType 选到正确的 Processor，payload 原样传入
        val payload = """{"contentType":"web.page","itemId":"i1","traceId":"t1"}"""
        queue.enqueue(TaskKind.FETCH, payload, 10L)
        val out = queue.runNext(10L, router)
        assertTrue(out is TaskQueue.Outcome.Succeeded)
        assertEquals(listOf("fetch-page"), seen)
    }

    // ---------------------------------------------------------------- ⑦ B4 ②③ 摄取路由

    @Test
    fun `IngestionRouter 分流：网页写网页类型与 ENQUEUED，RSS 写订阅类型，便签不排`() = runTest {
        val items = ItemRepositoryImpl(db, snapshots)
        items.insert(item("item-web")).getOrThrow()
        val logs = CaptureLogRepositoryImpl(db)
        val dispatch = RecordingDispatch()
        val router = IngestionRouter(queue, dispatch, logs, now = { 500L })

        router.onCaptured("item-web", ItemKind.WEB, "tr-web")
        val webRow = dao.all().single()
        assertEquals(TaskKind.FETCH.name, webRow.kind)
        assertEquals(FetchProcessor.CONTENT_TYPE, ContentRouter.contentTypeOf(webRow.payload))
        assertTrue(webRow.payload.contains("\"itemId\":\"item-web\""))
        assertEquals(listOf(TaskKind.FETCH), dispatch.scheduled)
        val enqueued = logs.observeByItem("item-web").first().single()
        assertEquals(AttemptStage.ENQUEUED, enqueued.stage)
        assertEquals(AttemptStatus.OK, enqueued.status)
        assertEquals("tr-web", enqueued.traceId)
        assertEquals(500L, enqueued.startedAt)

        router.onCaptured("src-1", ItemKind.RSS, "tr-rss")
        assertEquals(2, dao.count())
        val rssRow = dao.all().first { it.payload.contains("\"sourceId\"") }
        assertEquals(FeedRefreshProcessor.CONTENT_TYPE, ContentRouter.contentTypeOf(rssRow.payload))
        assertTrue(rssRow.payload.contains("\"sourceId\":\"src-1\""))
        assertTrue(
            "RSS 刷新不写 capture_attempts（itemId 外键指向 items，信源不是 items 行）",
            logs.observeByItem("src-1").first().isEmpty(),
        )

        router.onCaptured("note-1", ItemKind.NOTE, "tr-note")
        assertEquals("便签没有后台活，不该入队", 2, dao.count())
        assertEquals(listOf(TaskKind.FETCH, TaskKind.FETCH), dispatch.scheduled)
    }

    // ---------------------------------------------------------------- ⑧ 启动补排

    @Test
    fun `reschedulePending：空库不唤醒；有 PENDING 条目时逐条入队`() = runTest {
        val items = ItemRepositoryImpl(db, snapshots)
        val logs = CaptureLogRepositoryImpl(db)
        val dispatch = RecordingDispatch()
        val router = IngestionRouter(queue, dispatch, logs, now = { 700L })

        assertEquals("库里没有待抓取条目", 0, router.reschedulePending(items))
        assertTrue("队里没活不该唤醒 Worker", dispatch.scheduled.isEmpty())
        assertEquals(0, dao.count())

        items.insert(item("p1")).getOrThrow()
        items.insert(item("p2")).getOrThrow()
        items.insert(item("ok", state = CaptureState.OK)).getOrThrow()
        items.insert(item("failed", state = CaptureState.FAILED)).getOrThrow()

        val scanned = router.reschedulePending(items)
        assertEquals("只扫到 2 条 PENDING", 2, scanned)
        assertEquals(2, dao.count())
        assertEquals(2, dao.countByStatus(TaskStatus.PENDING.name))
        // 每条 enqueueWeb 自己唤醒一次（2 次），末尾「队里还有 PENDING 再唤醒」又补 1 次；
        // KEEP 策略下重复唤醒无害，这里钉住「唤醒只针对 FETCH」与至少覆盖两条。
        assertEquals(3, dispatch.scheduled.size)
        assertTrue(dispatch.scheduled.all { it == TaskKind.FETCH })
        assertEquals(1, dao.all().count { it.payload.contains("\"itemId\":\"p1\"") })
        assertEquals(1, dao.all().count { it.payload.contains("\"itemId\":\"p2\"") })
        assertEquals(
            "补排也要补 ENQUEUED，详情页才知道排过队",
            1,
            logs.observeByItem("p1").first().count { it.stage == AttemptStage.ENQUEUED },
        )
    }

    // ---------------------------------------------------------------- ⑨ 复位 / 永久失败

    @Test
    fun `enqueue 复位已结束的行、不打断 RUNNING；PermanentTaskFailure 立即 DEAD`() = runTest {
        val payload = FetchProcessor.payload("item-1", "trace-1")
        val t = queue.enqueue(TaskKind.FETCH, payload, 1_000L)
        var permanent = false
        val router = ContentRouter(
            listOf(
                ContentRouter.Route(
                    TaskKind.FETCH,
                    FetchProcessor.CONTENT_TYPE,
                    object : Processor {
                        override suspend fun handle(payload: String): Result<Unit> =
                            if (permanent) {
                                Result.failure(PermanentTaskFailure("这类失败重试也没用"))
                            } else {
                                Result.success(Unit)
                            }
                    },
                )
            )
        )

        assertTrue(queue.runNext(1_000L, router) is TaskQueue.Outcome.Succeeded)
        assertEquals(TaskStatus.DONE.name, dao.find(t.id)!!.status)

        // 已结束（DONE）的行再次入队 = 用户点「重试」：复位为 PENDING、attempts 清零
        val again = queue.enqueue(TaskKind.FETCH, payload, 2_000L)
        assertEquals("同一 payload 必须复用同一行", t.id, again.id)
        assertEquals(TaskStatus.PENDING, again.status)
        assertEquals(0, again.attempts)
        assertEquals(2_000L, again.nextAt)
        val resetRow = dao.find(t.id)!!
        assertEquals(TaskStatus.PENDING.name, resetRow.status)
        assertEquals(0, resetRow.attempts)
        assertEquals(2_000L, resetRow.nextAt)

        // 认领后（RUNNING）再入队：不打断正在跑的那一次
        assertNotNull(dao.claimNext(2_000L))
        val during = queue.enqueue(TaskKind.FETCH, payload, 3_000L)
        assertEquals(TaskStatus.RUNNING, during.status)
        assertEquals(TaskStatus.RUNNING.name, dao.find(t.id)!!.status)

        // PermanentTaskFailure：不走退避，第一次就直接 DEAD
        permanent = true
        val t2 = queue.enqueue(TaskKind.FETCH, FetchProcessor.payload("item-2", "trace-2"), 4_000L)
        val out = queue.runNext(4_000L, router)
        assertTrue("永久失败应直接 DEAD，实际 $out", out is TaskQueue.Outcome.Dead)
        val deadRow = dao.find(t2.id)!!
        assertEquals(TaskStatus.DEAD.name, deadRow.status)
        assertEquals("永久失败只记 1 次尝试", 1, deadRow.attempts)
    }

    // ---------------------------------------------------------------- ⑩ 默认路由器端到端

    @Test
    fun `默认路由器把网页类型与订阅类型分别送到抓取与订阅管线`() = runTest {
        val items = ItemRepositoryImpl(db, snapshots)
        val logs = CaptureLogRepositoryImpl(db)
        val feeds = FeedRepositoryImpl(db)
        val server = MockWebServer()
        server.start()
        try {
            val fetcher = PageFetcher(cleartextAllowed = true)
            val fetchPipeline = FetchPipeline(
                fetcher = fetcher,
                items = items,
                snapshots = snapshots,
                logs = logs,
            )
            val feedPipeline = FeedRefreshPipeline(
                fetcher = fetcher,
                feeds = feeds,
                snapshots = snapshots,
            )
            val router = defaultTaskRouter(fetchPipeline, feedPipeline)

            // ① 网页：web.page → FetchProcessor → 写回 OK + 快照
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/html; charset=utf-8")
                    .setBody(WEB_PAGE)
            )
            // SnapshotStore 只接受 UUID 形状的 itemId 作为文件名，测试 id 必须走 Ids.newItemId()。
            val web = item(Ids.newItemId(), url = server.url("/a").toString())
            items.insert(web).getOrThrow()
            queue.enqueue(TaskKind.FETCH, FetchProcessor.payload(web.id, "t-web"), 10L)
            val webOut = queue.runNext(10L, router)
            assertTrue("网页抓取应成功，实际 $webOut", webOut is TaskQueue.Outcome.Succeeded)
            val after = items.find(web.id)!!
            assertEquals(CaptureState.OK, after.captureState)
            assertNotNull("必须落快照", after.snapshotFile)

            // ② 订阅：rss.feed → FeedRefreshProcessor → 写条目 + 最新一条挂快照
            val articleUrl = server.url("/new").toString()
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/rss+xml; charset=utf-8")
                    .setBody(RSS.replace("https://example.com/new", articleUrl))
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/html; charset=utf-8")
                    .setBody(WEB_PAGE)
            )
            feeds.insertSource(
                FeedSource(
                    id = "s-1",
                    url = server.url("/rss.xml").toString(),
                    title = "订阅",
                    siteName = "example.com",
                    createdAt = 1L,
                    updatedAt = 1L,
                )
            ).getOrThrow()
            queue.enqueue(TaskKind.FETCH, FeedRefreshProcessor.payload("s-1", "t-rss"), 20L)
            val rssOut = queue.runNext(20L, router)
            assertTrue("订阅刷新应成功，实际 $rssOut", rssOut is TaskQueue.Outcome.Succeeded)
            assertEquals(FeedState.OK, feeds.findSource("s-1")!!.lastState)
            assertNotNull("最新一条要挂快照", feeds.latestEntry("s-1")!!.snapshotFile)

            // ③ 不可重试的 4xx：FetchProcessor 返回 PermanentTaskFailure → 队列直接 DEAD
            server.enqueue(MockResponse().setResponseCode(403))
            val bad = item(Ids.newItemId(), url = server.url("/forbidden").toString())
            items.insert(bad).getOrThrow()
            val badTask = queue.enqueue(TaskKind.FETCH, FetchProcessor.payload(bad.id, "t-bad"), 30L)
            val badOut = queue.runNext(30L, router)
            assertTrue("403 应直接 DEAD，实际 $badOut", badOut is TaskQueue.Outcome.Dead)
            assertEquals(1, dao.find(badTask.id)!!.attempts)
        } finally {
            runCatching { server.shutdown() }
        }
    }

    @Test
    fun `TaskWorker 唯一名按 kind 分`() {
        assertEquals("task-fetch", TaskWorker.uniqueNameOf(TaskKind.FETCH))
        assertEquals("task-snapshot", TaskWorker.uniqueNameOf(TaskKind.SNAPSHOT))
        assertEquals("task-classify", TaskWorker.uniqueNameOf(TaskKind.CLASSIFY))
        assertEquals("task-index", TaskWorker.uniqueNameOf(TaskKind.INDEX))
        assertEquals(4, TaskKind.entries.map { TaskWorker.uniqueNameOf(it) }.distinct().size)
    }

    private companion object {
        val WEB_PAGE = """
            <html lang="zh-CN">
            <head>
              <meta charset="utf-8">
              <title>P17 抓取页</title>
            </head>
            <body>
              <article>
                <h1>P17 抓取页</h1>
                <p>这是一段正文，足够长以至于抽取器不会把它当成导航。它需要包含足够多的中文字符，才能通过 readability 的字数阈值判定。所以这里继续补一些句子：拾光是一个用来收集与分类网上看到的东西的工具。</p>
                <p>第二段正文。再补一些内容让整段足够长，避免被当成空文档丢掉。</p>
              </article>
            </body>
            </html>
        """.trimIndent()

        val RSS = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"><channel>
              <title>P17 订阅</title>
              <item><title>最新一篇</title><link>https://example.com/new</link><description>新摘要</description></item>
            </channel></rss>
        """.trimIndent()
    }
}
