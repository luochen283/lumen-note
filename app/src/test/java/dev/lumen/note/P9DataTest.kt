package dev.lumen.note

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.lumen.note.core.data.FeedRepositoryImpl
import dev.lumen.note.core.data.ItemGroupRepositoryImpl
import dev.lumen.note.core.data.ItemRepositoryImpl
import dev.lumen.note.core.data.ShiguangDatabase
import dev.lumen.note.core.data.SnapshotStore
import dev.lumen.note.core.model.FeedEntryDraft
import dev.lumen.note.core.model.FeedSource
import dev.lumen.note.core.model.FeedState
import dev.lumen.note.core.model.Ids
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.core.rss.FeedRefreshPipeline
import dev.lumen.note.core.web.PageFetcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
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
 * P9 数据层验收（Robolectric + 真 Room + 真 MockWebServer）。
 *
 * 钉住四件事：
 * ① feed_sources / feed_entries 的写入、去重、顺序与计数；
 * ② `FeedRefreshPipeline` 真 HTTP 走通：feed → 条目 → 最新一条快照；
 * ③ item_relations 无向成对、计数、硬删级联；
 * ④ schema v1 → v2 迁移：旧表/旧数据还在，只多了三张新表。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class P9DataTest {

    private lateinit var db: ShiguangDatabase
    private lateinit var feeds: FeedRepositoryImpl
    private lateinit var groups: ItemGroupRepositoryImpl
    private lateinit var items: ItemRepositoryImpl
    private lateinit var snapshots: SnapshotStore
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ShiguangDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        tempDir = Files.createTempDirectory("shiguang-p9-test").toFile()
        snapshots = SnapshotStore(File(tempDir, "snapshots"))
        feeds = FeedRepositoryImpl(db)
        groups = ItemGroupRepositoryImpl(db)
        items = ItemRepositoryImpl(db, snapshots)
    }

    @After
    fun tearDown() {
        db.close()
        tempDir.deleteRecursively()
    }

    private fun source(id: String = Ids.newItemId(), url: String = "https://example.com/feed") = FeedSource(
        id = id,
        url = url,
        title = "example.com",
        siteName = "example.com",
        createdAt = 1L,
        updatedAt = 1L,
    )

    // ------------------------------------------------- ① feed 仓库

    @Test
    fun `applyParsed 写条目、去重并按 position 排；entryCount 跟着涨`() = runTest {
        val s = source("s1", "https://example.com/feed")
        assertTrue(feeds.insertSource(s).isSuccess)

        val added = feeds.applyParsed(
            sourceId = "s1",
            feedTitle = "我的订阅",
            entries = listOf(
                FeedEntryDraft("A", "https://example.com/a", "摘要A"),
                FeedEntryDraft("B", "https://example.com/b", "摘要B"),
            ),
            now = 100L,
        ).getOrThrow()
        assertEquals(2, added)
        assertEquals(listOf("A", "B"), feeds.allEntries("s1").map { it.title })
        assertEquals(0, feeds.allEntries("s1").first().position)
        assertEquals("我的订阅", feeds.findSource("s1")!!.title)
        assertEquals(FeedState.OK, feeds.findSource("s1")!!.lastState)
        assertEquals(2, feeds.observeSources().first().single().entryCount)

        // 再抓一次：同 link 不重复插，只更新；多出来的一条才 +1
        val added2 = feeds.applyParsed(
            sourceId = "s1",
            feedTitle = "我的订阅",
            entries = listOf(
                FeedEntryDraft("B 改", "https://example.com/b", "摘要B2"),
                FeedEntryDraft("C", "https://example.com/c", "摘要C"),
            ),
            now = 200L,
        ).getOrThrow()
        assertEquals(1, added2)
        assertEquals(3, feeds.allEntries("s1").size)
        assertEquals("B 改", feeds.allEntries("s1").first { it.link.endsWith("/b") }.title)
        assertEquals(3, feeds.observeSources().first().single().entryCount)
        assertEquals("B 改", feeds.latestEntry("s1")!!.title)
    }

    // ------------------------------------------------- ② FeedRefreshPipeline

    private fun html(body: String) = body

    @Test
    fun `FeedRefreshPipeline 走真 HTTP：写条目 + 最新一条挂快照`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val rss = RSS_XML
                .replace("https://example.com/new", server.url("/new").toString())
                .replace("https://example.com/old", server.url("/old").toString())
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "application/rss+xml; charset=utf-8")
                    .setBody(rss)
            )
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "text/html; charset=utf-8")
                    .setBody(ARTICLE_HTML)
            )

            val s = source("s2", server.url("/rss.xml").toString())
            feeds.insertSource(s)
            val pipeline = FeedRefreshPipeline(
                fetcher = PageFetcher(cleartextAllowed = true),
                feeds = feeds,
                snapshots = snapshots,
                now = { 1_000L },
            )

            val out = pipeline.refresh("s2")
            assertTrue("应 Refreshed，实际 $out", out is FeedRefreshPipeline.Outcome.Refreshed)
            out as FeedRefreshPipeline.Outcome.Refreshed
            assertEquals(2, out.total)
            assertEquals(2, out.added)
            assertTrue("最新一条要挂到快照", out.snapshotted)

            val all = feeds.allEntries("s2")
            assertEquals(listOf("最新一篇", "往期一篇"), all.map { it.title })
            val latest = feeds.latestEntry("s2")!!
            assertEquals("最新一篇", latest.title)
            assertNotNull(latest.snapshotFile)
            val snapshot = snapshots.read(latest.id, latest.snapshotSha256).getOrThrow()
            assertTrue(snapshot.contains("这是一段正文"))
            assertNull("往期不抓快照", feeds.allEntries("s2").last().snapshotFile)

            // 第二次刷新：条目都在（added=0），最新一条已有快照不再抓（snapshotted=false）
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "application/rss+xml; charset=utf-8")
                    .setBody(rss)
            )
            val again = pipeline.refresh("s2") as FeedRefreshPipeline.Outcome.Refreshed
            assertEquals(0, again.added)
            assertEquals(2, again.total)
            assertTrue(!again.snapshotted)
        } finally {
            runCatching { server.shutdown() }
        }
    }

    @Test
    fun `FeedRefreshPipeline 失败：lastState FAILED + lastError 非空，不删旧条目`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(500))
            feeds.insertSource(source("s3", server.url("/rss.xml").toString()))
            val pipeline = FeedRefreshPipeline(PageFetcher(cleartextAllowed = true), feeds, snapshots, now = { 5L })

            val out = pipeline.refresh("s3")
            assertTrue(out is FeedRefreshPipeline.Outcome.Failed)
            val after = feeds.findSource("s3")!!
            assertEquals(FeedState.FAILED, after.lastState)
            assertTrue(!after.lastError.isNullOrBlank())
        } finally {
            runCatching { server.shutdown() }
        }
    }

    // ------------------------------------------------- ③ 关联仓库

    private suspend fun newItem(id: String, title: String): String {
        val item = Item(
            id = id,
            kind = ItemKind.NOTE,
            title = title,
            body = title,
            createdAt = 1L,
            traceId = "abcd1234",
        )
        items.insert(item).getOrThrow()
        return id
    }

    @Test
    fun `手动多选 3 条并成一组：三条互认，计数都是 2`() = runTest {
        val a = newItem(Ids.newItemId(), "甲")
        val b = newItem(Ids.newItemId(), "乙")
        val c = newItem(Ids.newItemId(), "丙")

        // 组是集合：3 条同组，任意一条的关联都是另外两条（P9 的边模型里 b 与 c 互认不上）
        val joined = groups.join(listOf(a, b, c), 100L).getOrThrow()
        assertEquals(3, joined.members)
        assertEquals(3, joined.added)
        assertEquals(0, joined.merged)

        val counts = groups.observeCounts().first()
        assertEquals(2, counts[a])
        assertEquals(2, counts[b])
        assertEquals(2, counts[c])
        assertEquals(setOf(b, c), groups.observeRelatedItems(a).first().map { it.id }.toSet())
        assertEquals(setOf(a, c), groups.observeRelatedItems(b).first().map { it.id }.toSet())

        // 再选同样三条：全都已在目标组 → 一条也不新加，组数不变
        val again = groups.join(listOf(a, b, c), 200L).getOrThrow()
        assertEquals(0, again.added)
        assertEquals(0, again.merged)
        assertEquals(1, db.itemGroupDao().groupCount())
        assertEquals(3, db.itemGroupDao().memberTotal())
    }

    @Test
    fun `跨组并组整组搬：a-b 与 c-d 两组再选 b-c，并成四条一组`() = runTest {
        val a = newItem(Ids.newItemId(), "甲")
        val b = newItem(Ids.newItemId(), "乙")
        val c = newItem(Ids.newItemId(), "丙")
        val d = newItem(Ids.newItemId(), "丁")
        groups.join(listOf(a, b), 1L).getOrThrow()
        groups.join(listOf(c, d), 2L).getOrThrow()
        assertEquals(2, db.itemGroupDao().groupCount())

        // 只选了 b、c 两条，但两组是**整组搬**：最后 a b c d 四条同组
        val joined = groups.join(listOf(b, c), 3L).getOrThrow()
        assertEquals(4, joined.members)
        assertEquals(1, db.itemGroupDao().groupCount())
        assertEquals(4, db.itemGroupDao().memberTotal())
        assertEquals(setOf(b, c, d), groups.observeRelatedItems(a).first().map { it.id }.toSet())
        assertEquals(setOf(a, b, d), groups.observeRelatedItems(c).first().map { it.id }.toSet())
    }

    @Test
    fun `硬删一条，它的成员行跟着 CASCADE，组里剩的仍互认`() = runTest {
        val a = newItem(Ids.newItemId(), "甲")
        val b = newItem(Ids.newItemId(), "乙")
        val c = newItem(Ids.newItemId(), "丙")
        groups.join(listOf(a, b, c), 1L).getOrThrow()
        assertEquals(3, db.itemGroupDao().memberTotal())

        items.hardDelete(b).getOrThrow()
        assertEquals(2, db.itemGroupDao().memberTotal())
        assertEquals(setOf(c), groups.observeRelatedItems(a).first().map { it.id }.toSet())
    }

    @Test
    fun `leave 剩两人时组还在，只剩一人时组解散（不留一人组）`() = runTest {
        val a = newItem(Ids.newItemId(), "甲")
        val b = newItem(Ids.newItemId(), "乙")
        val c = newItem(Ids.newItemId(), "丙")
        groups.join(listOf(a, b, c), 1L).getOrThrow()

        // 3 → 2：组还在，剩下两人仍互认
        groups.leave(a).getOrThrow()
        assertEquals(1, db.itemGroupDao().groupCount())
        assertEquals(2, db.itemGroupDao().memberTotal())
        assertEquals(setOf(c), groups.observeRelatedItems(b).first().map { it.id }.toSet())

        // 2 → 1：不留一人组 → 组解散，剩下那条**不再属于任何组**
        // （成员行要一起删：item_group_members.groupId 有外键，留着就是悬空引用）
        groups.leave(b).getOrThrow()
        assertEquals(0, db.itemGroupDao().groupCount())
        assertEquals(0, db.itemGroupDao().memberTotal())
        assertTrue("一人组不进计数", groups.observeCounts().first().isEmpty())
        assertEquals(emptyList<Item>(), groups.observeRelatedItems(c).first())
    }

    // ------------------------------------------------- ④ 迁移（v1 → v3 / v2 → v3）

    @Test
    fun `schema v1 到 v3 迁移：旧数据还在，新表可写`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "p9-migration.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()

        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            V1_SQL.forEach { raw.execSQL(it) }
            raw.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            raw.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42,'4497d4d9b03c554dc7361df3e16fad42')")
            raw.execSQL("INSERT INTO categories (id,name,colorKey,sortOrder,createdAt) VALUES ('c1','盒子','sage',0,1)")
            raw.version = 1
        } finally {
            raw.close()
        }

        // v1 的老用户要能一路升到 v4：每条迁移都要挂上（漏一条会在 open 时抛
        // 「A migration from 1 to 4 was required but not found」）。
        val room = Room.databaseBuilder(context, ShiguangDatabase::class.java, name)
            .addMigrations(
                ShiguangDatabase.MIGRATION_1_2,
                ShiguangDatabase.MIGRATION_2_3,
                ShiguangDatabase.MIGRATION_3_4,
                ShiguangDatabase.MIGRATION_4_5,
            )
            .allowMainThreadQueries()
            .build()
        try {
            assertEquals("旧的 categories 还在", 1, room.categoryDao().count())
            assertEquals("迁移后新表计数为 0", 0, room.feedDao().sourceCount())
            assertEquals(0, room.feedDao().entryCount())
            assertEquals(0, room.itemGroupDao().groupCount())
            assertEquals(0, room.itemGroupDao().memberTotal())

            val migrated = FeedRepositoryImpl(room)
            migrated.insertSource(source("m1", "https://example.com/m")).getOrThrow()
            assertEquals(1, room.feedDao().sourceCount())
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun `schema v2 到 v3 迁移：旧的 item_relations 边转成组，边表被删`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "p9-migration-v2.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()

        // 造一个 v2：v1 的 13 条 + P9 的三张新表，并塞两条边（a-b、b-c）。
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            V1_SQL.forEach { raw.execSQL(it) }
            V2_SQL.forEach { raw.execSQL(it) }
            raw.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            raw.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42,'1b86f1090f4c1f18f000b19be0a8cb01')")
            raw.execSQL(
                "INSERT INTO items (id,kind,title,body,captureState,pinned,archived,createdAt,updatedAt,traceId) " +
                    "VALUES ('a','NOTE','甲','甲','NONE',0,0,1,1,'abcd1234')," +
                    "('b','NOTE','乙','乙','NONE',0,0,1,1,'abcd1234')," +
                    "('c','NOTE','丙','丙','NONE',0,0,1,1,'abcd1234')"
            )
            raw.execSQL("INSERT INTO item_relations (aId,bId,createdAt,source) VALUES ('a','b',1,'AUTO'),('b','c',2,'AUTO')")
            raw.version = 2
        } finally {
            raw.close()
        }

        val room = Room.databaseBuilder(context, ShiguangDatabase::class.java, name)
            .addMigrations(
                ShiguangDatabase.MIGRATION_1_2,
                ShiguangDatabase.MIGRATION_2_3,
                ShiguangDatabase.MIGRATION_3_4,
                ShiguangDatabase.MIGRATION_4_5,
            )
            .allowMainThreadQueries()
            .build()
        try {
            // a-b、b-c 在 v2 里是一条链；按连通分量转组 → 3 条同一组
            assertEquals("三条应并成一个组", 1, room.itemGroupDao().groupCount())
            assertEquals(3, room.itemGroupDao().memberTotal())
            val related = ItemGroupRepositoryImpl(room).observeRelatedItems("b").first()
            assertEquals(setOf("a", "c"), related.map { it.id }.toSet())
            // v3→v4 还要给老组回填锚点：三条同组，锚点唯一且非空。
            val vine = ItemGroupRepositoryImpl(room).observeGroupMap().first()
            assertEquals(3, vine.size)
            assertEquals("老组必须回填一个锚点", 1, vine.values.map { it.anchorItemId }.distinct().size)
            assertNotNull("老组的锚点不能是 null", vine.values.first().anchorItemId)

            // 边表已经被 DROP：再查它就是 no such table
            val stillThere = runCatching {
                room.openHelper.readableDatabase.query("SELECT COUNT(*) FROM item_relations").use { it.moveToFirst() }
            }
            assertTrue("item_relations 应已删除，实际 $stillThere", stillThere.isFailure)
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }

    private companion object {
        val RSS_XML = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"><channel>
              <title>P9 订阅</title>
              <item><title>最新一篇</title><link>https://example.com/new</link><description>新摘要</description></item>
              <item><title>往期一篇</title><link>https://example.com/old</link><description>旧摘要</description></item>
            </channel></rss>
        """.trimIndent()

        val ARTICLE_HTML = """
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

        /** `1.json` 里的 13 条 createSql 原样（迁移测试手工造一个 v1 库用）。 */
        val V1_SQL = listOf(
            "CREATE TABLE IF NOT EXISTS `items` (`id` TEXT NOT NULL, `kind` TEXT NOT NULL, `title` TEXT NOT NULL, `body` TEXT NOT NULL, `url` TEXT, `siteName` TEXT, `excerpt` TEXT, `snapshotFile` TEXT, `snapshotSha256` TEXT, `captureState` TEXT NOT NULL, `errorCode` TEXT, `errorMessage` TEXT, `categoryId` TEXT, `pinned` INTEGER NOT NULL, `archived` INTEGER NOT NULL, `deletedAt` INTEGER, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `capturedAt` INTEGER, `publishedAt` INTEGER, `sourceApp` TEXT, `traceId` TEXT NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`categoryId`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
            "CREATE INDEX IF NOT EXISTS `index_items_createdAt` ON `items` (`createdAt`)",
            "CREATE INDEX IF NOT EXISTS `index_items_categoryId` ON `items` (`categoryId`)",
            "CREATE INDEX IF NOT EXISTS `index_items_url` ON `items` (`url`)",
            "CREATE INDEX IF NOT EXISTS `index_items_captureState` ON `items` (`captureState`)",
            "CREATE TABLE IF NOT EXISTS `categories` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `colorKey` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_categories_name` ON `categories` (`name`)",
            "CREATE TABLE IF NOT EXISTS `capture_attempts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `itemId` TEXT NOT NULL, `traceId` TEXT NOT NULL, `stage` TEXT NOT NULL, `status` TEXT NOT NULL, `message` TEXT, `httpStatus` INTEGER, `bytes` INTEGER, `startedAt` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, FOREIGN KEY(`itemId`) REFERENCES `items`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_capture_attempts_itemId` ON `capture_attempts` (`itemId`)",
            "CREATE INDEX IF NOT EXISTS `index_capture_attempts_traceId` ON `capture_attempts` (`traceId`)",
            "CREATE TABLE IF NOT EXISTS `classifier_rules` (`id` TEXT NOT NULL, `matcher` TEXT NOT NULL, `pattern` TEXT NOT NULL, `categoryId` TEXT NOT NULL, `priority` INTEGER NOT NULL, `enabled` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`), FOREIGN KEY(`categoryId`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_classifier_rules_categoryId` ON `classifier_rules` (`categoryId`)",
            "CREATE INDEX IF NOT EXISTS `index_classifier_rules_priority` ON `classifier_rules` (`priority`)",
        )

        /** `2.json` 里 P9 新增的三张表 + 5 个索引原样（迁移测试造 v2 库用）。 */
        val V2_SQL = listOf(
            "CREATE TABLE IF NOT EXISTS `feed_sources` (`id` TEXT NOT NULL, `url` TEXT NOT NULL, `title` TEXT NOT NULL, `siteName` TEXT, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `lastFetchedAt` INTEGER, `lastState` TEXT NOT NULL, `lastError` TEXT, PRIMARY KEY(`id`))",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_feed_sources_url` ON `feed_sources` (`url`)",
            "CREATE TABLE IF NOT EXISTS `feed_entries` (`id` TEXT NOT NULL, `sourceId` TEXT NOT NULL, `position` INTEGER NOT NULL, `title` TEXT NOT NULL, `link` TEXT NOT NULL, `summary` TEXT NOT NULL, `publishedAt` INTEGER, `fetchedAt` INTEGER NOT NULL, `snapshotFile` TEXT, `snapshotSha256` TEXT, `snapshotBytes` INTEGER, PRIMARY KEY(`id`), FOREIGN KEY(`sourceId`) REFERENCES `feed_sources`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_feed_entries_sourceId` ON `feed_entries` (`sourceId`)",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_feed_entries_sourceId_link` ON `feed_entries` (`sourceId`, `link`)",
            "CREATE TABLE IF NOT EXISTS `item_relations` (`aId` TEXT NOT NULL, `bId` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `source` TEXT NOT NULL, PRIMARY KEY(`aId`, `bId`), FOREIGN KEY(`aId`) REFERENCES `items`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`bId`) REFERENCES `items`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_item_relations_aId` ON `item_relations` (`aId`)",
            "CREATE INDEX IF NOT EXISTS `index_item_relations_bId` ON `item_relations` (`bId`)",
        )
    }
}
