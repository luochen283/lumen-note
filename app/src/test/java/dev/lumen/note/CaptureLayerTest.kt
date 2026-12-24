package dev.lumen.note

import dev.lumen.note.core.auth.CaptureCaller
import dev.lumen.note.core.capture.CaptureService
import dev.lumen.note.core.capture.NoteModule
import dev.lumen.note.core.capture.RssModule
import dev.lumen.note.core.capture.UrlDetector
import dev.lumen.note.core.capture.Urls
import dev.lumen.note.core.capture.WebModule
import dev.lumen.note.core.design.TimeFormat
import dev.lumen.note.core.schedule.CaptureStatistics
import dev.lumen.note.core.model.CaptureInput
import dev.lumen.note.core.model.CaptureState
import dev.lumen.note.core.model.CaptureTarget
import dev.lumen.note.core.model.ContentModule
import dev.lumen.note.core.model.FeedEntry
import dev.lumen.note.core.model.FeedEntryDraft
import dev.lumen.note.core.model.FeedRepository
import dev.lumen.note.core.model.FeedSource
import dev.lumen.note.core.model.Ids
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemCounts
import dev.lumen.note.core.model.GroupJoin
import dev.lumen.note.core.model.GroupVineInfo
import dev.lumen.note.core.model.ItemGroup
import dev.lumen.note.core.model.ItemGroupRepository
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.core.model.ItemRepository
import dev.lumen.note.core.model.ModuleRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/**
 * P2 采集层的验收测试（判据见 [[D-001]] 里程碑表 P2）。
 *
 * 这一层是纯逻辑（不碰 Android），所以用普通 JVM 单测而不是 Robolectric：
 * 跑得快，失败时的堆栈也短。真正的界面行为在 TimelineScreen 里，那部分**无设备验不了**。
 *
 * 三类必须覆盖：① UrlDetector 判定表；② CaptureService 写库带 traceId；③ ModuleRegistry 约束。
 */
class CaptureLayerTest {

    // ------------------------------------------------------- ① UrlDetector

    @Test
    fun `显式 http 与 https 被判成链接`() {
        listOf(
            "https://example.com/article",
            "http://example.com",
            "https://a.b.c/path?q=1#frag",
        ).forEach { raw ->
            val result = UrlDetector.detect(raw)
            assertTrue("应当判成链接：$raw，实际 $result", result is UrlDetector.Result.AsLink)
            assertEquals(raw, (result as UrlDetector.Result.AsLink).input.url)
        }
    }

    @Test
    fun `裸域名与普通文本都当便签`() {
        listOf(
            "example.com",
            "看这个：example.com/a",
            "v1.2 发布了",
            "www.example.com",
            "这是一段普通的话",
        ).forEach { raw ->
            val result = UrlDetector.detect(raw)
            assertTrue("应当判成便签：$raw，实际 $result", result is UrlDetector.Result.AsText)
        }
    }

    /**
     * P7：含 URL 的文本不再把其余文字塞进 sharedText（那还是「一个文档」），
     * 而是判定成 `AsSplit` = 文字便签 + URL 条目两件。
     */
    @Test
    fun `含 URL 的文本拆成文字便签与 URL 条目两件`() {
        val raw = "先看这个 https://a.example/x 然后 https://b.example/y 也不错"
        val result = UrlDetector.detect(raw)
        assertTrue("应判成 AsSplit，实际 $result", result is UrlDetector.Result.AsSplit)
        val split = result as UrlDetector.Result.AsSplit
        val link = split.target as CaptureInput.Link
        assertEquals("https://a.example/x", link.url)
        assertTrue("其余文字（含第二个链接）应进文字便签", split.text.text.contains("https://b.example/y"))
        assertTrue(split.text.text.startsWith("先看这个"))
    }

    @Test
    fun `中文标点被当成链接终止符`() {
        val result = UrlDetector.detect("看这个 https://example.com/a，挺好的")
        assertTrue("有文字应判成 AsSplit，实际 $result", result is UrlDetector.Result.AsSplit)
        val split = result as UrlDetector.Result.AsSplit
        assertEquals("https://example.com/a", (split.target as CaptureInput.Link).url)
    }

    @Test
    fun `链接末尾的英文句读被割掉`() {
        listOf(
            "https://example.com/a." to "https://example.com/a",
            "(https://example.com/b)" to "https://example.com/b",
        ).forEach { (raw, expected) ->
            val result = UrlDetector.detect(raw)
            assertTrue("应当判成链接：$raw", result is UrlDetector.Result.AsLink)
            assertEquals(expected, (result as UrlDetector.Result.AsLink).input.url)
        }
    }

    @Test
    fun `空白输入返回 Empty`() {
        assertTrue(UrlDetector.detect("   ") is UrlDetector.Result.Empty)
        assertTrue(UrlDetector.detect("") is UrlDetector.Result.Empty)
        assertTrue(UrlDetector.detect("\n\t ") is UrlDetector.Result.Empty)
    }

    @Test
    fun `超长文本被拒绝而不是截断`() {
        val raw = "a".repeat(UrlDetector.MAX_TEXT_LENGTH + 1)
        val result = UrlDetector.detect(raw)
        assertTrue("超长必须拒绝", result is UrlDetector.Result.Rejected)
        assertTrue((result as UrlDetector.Result.Rejected).reason.contains("上限"))
    }

    @Test
    fun `超长链接被拒绝`() {
        val raw = "https://example.com/" + "a".repeat(UrlDetector.MAX_URL_LENGTH)
        val result = UrlDetector.detect(raw)
        assertTrue("超长链接必须拒绝", result is UrlDetector.Result.Rejected)
    }

    @Test
    fun `host 解析去 www 且小写`() {
        assertEquals("example.com", Urls.hostOf("https://www.example.com/a"))
        assertEquals("example.com", Urls.hostOf("HTTPS://Example.COM/a"))
        assertNull(Urls.hostOf("https://"))
        assertNull(Urls.hostOf("不是链接"))
        assertEquals("example.com", Urls.siteNameOf("https://example.com/a"))
    }

    // ---------------------------------------------------- ② CaptureService

    /** 内存假仓库：只实现本测试用得到的几个方法，其余抛异常以便「用错了立刻发现」。 */
    private class FakeItemRepository : ItemRepository {
        val stored = LinkedHashMap<String, Item>()

        override fun observeRecent(limit: Int): Flow<List<Item>> = flowOf(stored.values.toList())
        override fun observeByCategory(categoryId: String?, limit: Int): Flow<List<Item>> =
            flowOf(stored.values.filter { it.categoryId == categoryId })
        override fun observeRecycleBin(limit: Int): Flow<List<Item>> =
            flowOf(stored.values.filter { it.isDeleted })

        /**
         * 搜索口径照抄真实现：不搜已删除的，标题/正文/URL 三处命中。
         *
         * 这里刻意**不做通配符转义**——转义是 [dev.lumen.note.core.model.SearchPattern]
         * 的职责，它有自己的用例。假实现里再写一遍，等于在两处维护同一份逻辑，
         * 改一处漏一处时测试反而会绿（这正是 K16 警告的那类偏差）。
         */
        override fun search(rawQuery: String, limit: Int): Flow<List<Item>> {
            val q = rawQuery.trim()
            if (q.isEmpty()) return flowOf(emptyList())
            return flowOf(
                stored.values.filter { item ->
                    !item.isDeleted && (
                        item.title.contains(q, ignoreCase = true) ||
                            item.body.contains(q, ignoreCase = true) ||
                            item.url.orEmpty().contains(q, ignoreCase = true)
                        )
                }
            )
        }

        override fun observe(id: String): Flow<Item?> = flowOf(stored[id])
        override suspend fun find(id: String): Item? = stored[id]
        override suspend fun findByUrl(url: String): Item? =
            stored.values.firstOrNull { it.url == url && !it.isDeleted }

        override suspend fun insert(item: Item): Result<String> {
            if (stored.containsKey(item.id)) return Result.failure(IllegalStateException("主键冲突"))
            stored[item.id] = item
            return Result.success(item.id)
        }

        override suspend fun updateContent(id: String, title: String, body: String, now: Long): Result<Unit> {
            val old = stored[id] ?: return Result.failure(IllegalStateException("不存在"))
            stored[id] = old.copy(title = title, body = body, updatedAt = now)
            return Result.success(Unit)
        }

        override suspend fun moveToCategory(id: String, categoryId: String?, now: Long): Result<Unit> {
            val old = stored[id] ?: return Result.failure(IllegalStateException("不存在"))
            stored[id] = old.copy(categoryId = categoryId, updatedAt = now)
            return Result.success(Unit)
        }

        override suspend fun softDelete(id: String, now: Long): Result<Unit> {
            val old = stored[id] ?: return Result.failure(IllegalStateException("不存在"))
            stored[id] = old.copy(deletedAt = now, updatedAt = now)
            return Result.success(Unit)
        }

        override suspend fun restore(id: String, now: Long): Result<Unit> {
            val old = stored[id] ?: return Result.failure(IllegalStateException("不存在"))
            stored[id] = old.copy(deletedAt = null, updatedAt = now)
            return Result.success(Unit)
        }

        override suspend fun hardDelete(id: String): Result<Unit> =
            if (stored.remove(id) != null) Result.success(Unit)
            else Result.failure(IllegalStateException("不存在"))

        /** 清空回收站：只删软删的，返回条数。口径与真实现一致（先收集再删）。 */
        override suspend fun purgeRecycleBin(): Result<Int> {
            val ids = stored.values.filter { it.isDeleted }.map { it.id }
            ids.forEach { stored.remove(it) }
            return Result.success(ids.size)
        }

        /** P7：只删到期的软删条目（`deletedAt < cutoff`）。 */
        override suspend fun purgeRecycleBinOlderThan(cutoff: Long): Result<Int> {
            val ids = stored.values
                .filter { it.isDeleted && (it.deletedAt ?: Long.MAX_VALUE) < cutoff }
                .map { it.id }
            ids.forEach { stored.remove(it) }
            return Result.success(ids.size)
        }

        override suspend fun count(includeDeleted: Boolean): Int =
            if (includeDeleted) stored.size else stored.values.count { !it.isDeleted }

        /**
         * 计数口径必须与真实现一致：只数未删除的，按盒子分组，另给未分类与回收站。
         * 假仓库若在这里偷懒（比如不排除已删除），测试会绿但线上会错——
         * 所以这里照抄 ItemRepositoryImpl 的口径，而不是返回 0。
         */
        override fun observeCounts(): Flow<ItemCounts> {
            val alive = stored.values.filter { !it.isDeleted }
            return flowOf(
                ItemCounts(
                    byCategory = alive.filter { it.categoryId != null }
                        .groupingBy { it.categoryId!! }
                        .eachCount(),
                    uncategorized = alive.count { it.categoryId == null },
                    trash = stored.values.count { it.isDeleted },
                )
            )
        }

        // ---- P4 抓取回写 ----
        // 这四条在本套件里用不到（抓取由 FetchPipelineTest 用真 Room 验），
        // 但接口加了方法就必须实现，否则编译直接失败（K16）。
        // 实现口径仍照抄真实现：尤其在「updatedAt 不一致」时降级而不是覆盖。

        override suspend fun applyCapture(
            itemId: String,
            report: dev.lumen.note.core.model.CaptureReport,
            expectedUpdatedAt: Long,
            now: Long,
        ): dev.lumen.note.core.model.CaptureWrite {
            val old = stored[itemId] ?: return dev.lumen.note.core.model.CaptureWrite.ItemGone
            if (old.updatedAt != expectedUpdatedAt) {
                stored[itemId] = old.copy(
                    snapshotFile = report.snapshotFile,
                    snapshotSha256 = report.snapshotSha256,
                    capturedAt = report.capturedAt,
                    captureState = CaptureState.OK,
                    updatedAt = now,
                )
                return dev.lumen.note.core.model.CaptureWrite.FieldsOnly
            }
            stored[itemId] = old.copy(
                title = report.title,
                body = report.body,
                excerpt = report.excerpt,
                siteName = report.siteName,
                publishedAt = report.publishedAt,
                snapshotFile = report.snapshotFile,
                snapshotSha256 = report.snapshotSha256,
                capturedAt = report.capturedAt,
                captureState = CaptureState.OK,
                errorCode = null,
                errorMessage = null,
                updatedAt = now,
            )
            return dev.lumen.note.core.model.CaptureWrite.Written
        }

        override suspend fun markCaptureFailed(
            itemId: String,
            errorCode: String,
            errorMessage: String,
            now: Long,
        ): Result<Unit> {
            val old = stored[itemId] ?: return Result.failure(IllegalStateException("不存在"))
            stored[itemId] = old.copy(
                captureState = CaptureState.FAILED,
                errorCode = errorCode,
                errorMessage = errorMessage,
                updatedAt = now,
            )
            return Result.success(Unit)
        }

        override suspend fun markPending(itemId: String, now: Long): Result<Unit> {
            val old = stored[itemId] ?: return Result.failure(IllegalStateException("不存在"))
            stored[itemId] = old.copy(
                captureState = CaptureState.PENDING,
                errorCode = null,
                errorMessage = null,
                updatedAt = now,
            )
            return Result.success(Unit)
        }

        override suspend fun pendingForFetch(limit: Int): List<Item> =
            stored.values
                .filter { it.captureState == CaptureState.PENDING && !it.isDeleted }
                .sortedBy { it.createdAt }
                .take(limit)
    }

    /** P9：最小 FeedRepository 假实现（只验「登记为信源」这条链）。 */
    private class FakeFeedRepository : FeedRepository {
        val sources = linkedMapOf<String, FeedSource>()

        override fun observeSources() = flowOf(sources.values.toList())
        override fun observeEntries(sourceId: String) = flowOf(emptyList<FeedEntry>())
        override fun observeAllEntries() = flowOf(emptyList<FeedEntry>())
        override suspend fun findSource(id: String): FeedSource? = sources[id]
        override suspend fun findSourceByUrl(url: String): FeedSource? = sources.values.firstOrNull { it.url == url }
        override suspend fun findEntry(id: String): FeedEntry? = null
        override suspend fun insertSource(source: FeedSource): Result<String> {
            if (sources.values.any { it.url == source.url }) return Result.failure(IllegalStateException("dup"))
            sources[source.id] = source
            return Result.success(source.id)
        }
        override suspend fun applyParsed(sourceId: String, feedTitle: String, entries: List<FeedEntryDraft>, now: Long): Result<Int> = Result.success(0)
        override suspend fun markSourceFailed(sourceId: String, message: String, now: Long): Result<Unit> = Result.success(Unit)
        override suspend fun attachSnapshot(entryId: String, fileName: String, sha256: String, bytes: Long): Result<Unit> = Result.success(Unit)
        override suspend fun latestEntry(sourceId: String): FeedEntry? = null
        override suspend fun allEntries(sourceId: String): List<FeedEntry> = emptyList()
    }

    /** P10：记录式 ItemGroupRepository（只验「拆分后自动并组」这一条）。 */
    private class FakeGroupRepository : ItemGroupRepository {
        val joins = mutableListOf<Pair<List<String>, Long>>()
        override fun observeCounts() = flowOf(emptyMap<String, Int>())
        override fun observeRelatedItems(itemId: String) = flowOf(emptyList<Item>())
        override fun observeGroupOf(itemId: String) = flowOf<ItemGroup?>(null)
        override fun observeGroupMap() = flowOf(emptyMap<String, GroupVineInfo>())
        override suspend fun join(ids: Collection<String>, now: Long): Result<GroupJoin> {
            joins.add(ids.toList() to now)
            return Result.success(GroupJoin(groupId = "g1", members = ids.size, added = ids.size))
        }
        override suspend fun leave(itemId: String): Result<Unit> = Result.success(Unit)
    }

    private fun newService(
        repo: FakeItemRepository,
        defaultCategoryId: String? = null,
        now: Long = 1_700_000_000_000,
        feeds: FakeFeedRepository = FakeFeedRepository(),
        groups: FakeGroupRepository? = null,
    ): CaptureService = CaptureService(
        modules = ModuleRegistry(listOf(NoteModule(repo), RssModule(feeds), WebModule(repo))),
        items = repo,
        defaultCategoryId = { defaultCategoryId },
        now = { now },
        feeds = feeds,
        groups = groups,
    )

    @Test
    fun `便签写库后带非空 traceId 与时间戳`() = runTest {
        val repo = FakeItemRepository()
        val service = newService(repo)

        val result = service.submitText("今天看到一句话，值得记下来")
        assertTrue("应当保存成功，实际 $result", result is CaptureService.Result.Saved)

        val saved = repo.stored.values.single()
        assertEquals(ItemKind.NOTE, saved.kind)
        assertEquals(CaptureState.NONE, saved.captureState)
        assertEquals(1_700_000_000_000L, saved.createdAt)
        assertEquals("traceId 必须是 8 位", 8, saved.traceId.length)
        assertTrue("标题取首行", saved.title.startsWith("今天看到"))
    }

    @Test
    fun `链接写库后是 PENDING 占位行`() = runTest {
        val repo = FakeItemRepository()
        val service = newService(repo)

        val result = service.submitText("https://example.com/a")
        assertTrue(result is CaptureService.Result.Saved)

        val saved = repo.stored.values.single()
        assertEquals(ItemKind.WEB, saved.kind)
        assertEquals("P2 只写占位行，抓取在 P4", CaptureState.PENDING, saved.captureState)
        assertEquals("https://example.com/a", saved.url)
        assertEquals("example.com", saved.siteName)
        assertEquals("抓取前的标题用站点名", "example.com", saved.title)
    }

    @Test
    fun `同一链接第二次提交返回 Duplicate 且不新建`() = runTest {
        val repo = FakeItemRepository()
        val service = newService(repo)

        val first = service.submitText("https://example.com/dup")
        assertTrue(first is CaptureService.Result.Saved)
        val second = service.submitText("https://example.com/dup")
        assertTrue("第二次应当命中去重，实际 $second", second is CaptureService.Result.Duplicate)
        assertEquals("只应有一条", 1, repo.stored.size)
        assertEquals(
            (first as CaptureService.Result.Saved).itemId,
            (second as CaptureService.Result.Duplicate).itemId,
        )
    }

    @Test
    fun `同一段文字重复提交会各存一条`() = runTest {
        val repo = FakeItemRepository()
        val service = newService(repo)

        assertTrue(service.submitText("待办：买牛奶") is CaptureService.Result.Saved)
        assertTrue("文字不该去重", service.submitText("待办：买牛奶") is CaptureService.Result.Saved)
        assertEquals(2, repo.stored.size)
    }

    @Test
    fun `默认盒子被写进新条目`() = runTest {
        val repo = FakeItemRepository()
        val service = newService(repo, defaultCategoryId = "cat-42")

        assertTrue(service.submitText("落进默认盒子") is CaptureService.Result.Saved)
        assertEquals("cat-42", repo.stored.values.single().categoryId)
    }

    @Test
    fun `空输入返回 Empty 且不写库`() = runTest {
        val repo = FakeItemRepository()
        val service = newService(repo)

        assertTrue(service.submitText("   ") is CaptureService.Result.Empty)
        assertEquals(0, repo.stored.size)
    }

    @Test
    fun `submitNote 跳过判定，纯链接也当便签存`() = runTest {
        val repo = FakeItemRepository()
        val service = newService(repo)

        val result = service.submitNote("https://example.com/looks-like-link")
        assertTrue(result is CaptureService.Result.Saved)
        val saved = repo.stored.values.single()
        assertEquals("用户点了写便签，就不该被改成网页", ItemKind.NOTE, saved.kind)
        assertNull(saved.url)
    }

    @Test
    fun `被拒绝的输入返回 Failed 且不写库`() = runTest {
        val repo = FakeItemRepository()
        val service = newService(repo)

        val result = service.submitText("a".repeat(UrlDetector.MAX_TEXT_LENGTH + 1))
        assertTrue("超长应当返回 Failed，实际 $result", result is CaptureService.Result.Failed)
        assertEquals(0, repo.stored.size)
    }

    // --------------------------------------------------- ②b P7 拆分 / RSS / 鉴权

    @Test
    fun `含 URL 的输入拆成文字便签与 URL 条目两件`() = runTest {
        val repo = FakeItemRepository()
        val service = newService(repo)

        val result = service.submitText("看这个 https://example.com/split 很好")
        assertTrue("应 Saved，实际 $result", result is CaptureService.Result.Saved)
        val saved = result as CaptureService.Result.Saved
        assertNotNull("应另有一条文字便签", saved.noteId)
        assertEquals("两条：文字便签 + URL 条目", 2, repo.stored.size)

        val note = repo.stored.getValue(saved.noteId!!)
        assertEquals(ItemKind.NOTE, note.kind)
        assertTrue(note.body.contains("看这个"))
        assertTrue(note.body.contains("很好"))
        assertFalse("文字便签里不该还留着 URL", note.body.contains("https://example.com/split"))

        val link = repo.stored.getValue(saved.itemId)
        assertEquals(ItemKind.WEB, link.kind)
        assertEquals("https://example.com/split", link.url)
        assertNull("文字不再塞进 URL 条目的摘要", link.excerpt)
    }

    @Test
    fun `链接已存在时含 URL 输入仍会存下文字便签`() = runTest {
        val repo = FakeItemRepository()
        val service = newService(repo)

        assertTrue(service.submitText("https://example.com/dup2") is CaptureService.Result.Saved)
        val second = service.submitText("再记一句 https://example.com/dup2 好了")
        assertTrue("链接重了应 Duplicate，实际 $second", second is CaptureService.Result.Duplicate)
        val dup = second as CaptureService.Result.Duplicate
        assertNotNull("文字便签仍要新建", dup.noteId)
        assertEquals(2, repo.stored.size)
        assertEquals(ItemKind.NOTE, repo.stored.getValue(dup.noteId!!).kind)
    }

    @Test
    fun `纯链接输入不拆，仍只有一条`() = runTest {
        val repo = FakeItemRepository()
        val service = newService(repo)
        val result = service.submitText("https://example.com/only") as CaptureService.Result.Saved
        assertNull(result.noteId)
        assertEquals(1, repo.stored.size)
    }

    @Test
    fun `订阅地址走 RSS 模块并登记为信源，不进 items`() = runTest {
        val repo = FakeItemRepository()
        val feeds = FakeFeedRepository()
        val service = newService(repo, feeds = feeds)

        val result = service.submitText("https://example.com/feed")
        assertTrue("应 Saved，实际 $result", result is CaptureService.Result.Saved)
        assertTrue("P9：Saved.feed 必须为 true", (result as CaptureService.Result.Saved).feed)

        val source = feeds.sources.values.single()
        assertEquals("https://example.com/feed", source.url)
        assertEquals("P9：信源不写 items（防止整张条目列表变成一条订阅条目）", 0, repo.stored.size)
        assertTrue("信源应带上 sourceApp 之外的基本字段，createdAt/updatedAt", source.createdAt == 1_700_000_000_000L)

        val second = service.submitText("https://example.com/feed")
        assertTrue("同一个信源第二次提交应 Duplicate：$second", second is CaptureService.Result.Duplicate)
        assertEquals(1, feeds.sources.size)
    }

    @Test
    fun `停在盒子里新建：destination 让便签落进这个盒子`() = runTest {
        val repo = FakeItemRepository()
        val service = newService(repo)

        val result = service.submitText("在盒子里写的一条", destination = CaptureTarget("box-9"))
        assertTrue(result is CaptureService.Result.Saved)
        assertEquals("box-9", repo.stored.values.single().categoryId)
    }

    @Test
    fun `停在盒子里新建：拆出来的两条都落进这个盒子`() = runTest {
        val repo = FakeItemRepository()
        val service = newService(repo)

        val result = service.submitText("看这个 https://example.com/inbox 好了", destination = CaptureTarget("box-9"))
        assertTrue(result is CaptureService.Result.Saved)
        val saved = result as CaptureService.Result.Saved
        assertEquals(2, repo.stored.size)
        assertEquals("box-9", repo.stored.getValue(saved.itemId).categoryId)
        assertEquals("box-9", repo.stored.getValue(saved.noteId!!).categoryId)
    }

    @Test
    fun `含 URL 的拆分把两条并进同一个关联组`() = runTest {
        val repo = FakeItemRepository()
        val groups = FakeGroupRepository()
        val service = newService(repo, groups = groups)

        val result = service.submitText("看这个 https://example.com/related 好了")
        assertTrue(result is CaptureService.Result.Saved)
        val saved = result as CaptureService.Result.Saved
        assertEquals("只该调一次 join", 1, groups.joins.size)
        val (ids, _) = groups.joins.single()
        assertEquals(setOf(saved.itemId, saved.noteId), ids.toSet())
    }

    @Test
    fun `纯链接不拆时不会凭空建组`() = runTest {
        val repo = FakeItemRepository()
        val groups = FakeGroupRepository()
        val service = newService(repo, groups = groups)

        service.submitText("https://example.com/solo")
        assertTrue("没拆分就没有自动并组", groups.joins.isEmpty())
    }

    @Test
    fun `未知调用方被鉴权拒绝且不写库`() = runTest {
        val repo = FakeItemRepository()
        val service = newService(repo)

        val result = service.submitText("你好", caller = CaptureCaller.UNKNOWN)
        assertTrue("未知调用方应 Failed，实际 $result", result is CaptureService.Result.Failed)
        assertEquals(0, repo.stored.size)
    }

    @Test
    fun `统计面记账：成功一条记一笔`() = runTest {
        val repo = FakeItemRepository()
        val stats = CaptureStatistics()
        val service = CaptureService(
            modules = ModuleRegistry(listOf(NoteModule(repo), RssModule(FakeFeedRepository()), WebModule(repo))),
            items = repo,
            now = { 1_700_000_000_000 },
            statistics = stats,
        )
        service.submitText("随手记")

        assertEquals(1, stats.value.submitted)
        assertEquals(1, stats.value.saved)
    }

    @Test
    fun `生命周期停掉的模块不再被分派`() = runTest {
        val repo = FakeItemRepository()
        val service = CaptureService(
            modules = ModuleRegistry(listOf(NoteModule(repo), RssModule(FakeFeedRepository()), WebModule(repo))),
            items = repo,
            // 把便签模块「停掉」：文字就找不到能接的模块了。
            isModuleActive = { it != NoteModule.ID },
        )

        val result = service.submitText("只有便签能接的文字")
        assertTrue("停掉的模块不该再接内容，实际 $result", result is CaptureService.Result.Failed)
        assertEquals(0, repo.stored.size)
    }

    // --------------------------------------------------- ③ ModuleRegistry

    @Test
    fun `注册表拒绝重复 id`() {
        val repo = FakeItemRepository()
        val duplicate = object : ContentModule {
            override val id: String = NoteModule.ID
            override val displayName: String = "冒充便签"
            override val priority: Int = 99
            override fun canHandle(input: CaptureInput): Boolean = false
            override suspend fun create(input: CaptureInput, ctx: dev.lumen.note.core.model.CaptureContext): String =
                error("不该被调用")
        }

        val failure = runCatching { ModuleRegistry(listOf(NoteModule(repo), duplicate)) }
        assertTrue("重复 id 必须在该构造时就失败，而不是运行期静默覆盖", failure.isFailure)
        assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun `注册表按 priority 排序而不是书写顺序`() {
        val repo = FakeItemRepository()
        // 故意把优先级大的写在前
        val registry = ModuleRegistry<ContentModule>(listOf(WebModule(repo), NoteModule(repo)))
        assertEquals("便签必须先被问到", NoteModule.ID, registry.entries.first().id)
        assertEquals(2, registry.size)
        assertEquals(NoteModule.ID, registry.find(NoteModule.ID)?.id)
        assertNull(registry.find("不存在"))
    }

    @Test
    fun `注册表拒绝空 id`() {
        val blank = object : ContentModule {
            override val id: String = "   "
            override val displayName: String = "无名"
            override fun canHandle(input: CaptureInput): Boolean = false
            override suspend fun create(input: CaptureInput, ctx: dev.lumen.note.core.model.CaptureContext): String =
                error("不该被调用")
        }
        assertTrue(runCatching { ModuleRegistry(listOf(blank)) }.isFailure)
    }

    // ------------------------------------------------------- ④ TimeFormat

    @Test
    fun `今天与昨天与更早的标签`() {
        val zone = ZoneId.of("Asia/Shanghai")
        // 2026-12-23 13:00 本地时间
        val now = 1_766_480_400_000L
        val oneDay = 24 * 60 * 60 * 1000L

        assertEquals("今天", TimeFormat.dayLabel(now, now, zone))
        assertEquals("昨天", TimeFormat.dayLabel(now - oneDay, now, zone))
        val older = TimeFormat.dayLabel(now - 10 * oneDay, now, zone)
        assertTrue("更早应显示月日，实际 $older", older.contains("月") && older.contains("日"))
    }

    @Test
    fun `按天分组只合并相邻同日，保留原顺序`() {
        val zone = ZoneId.of("Asia/Shanghai")
        val now = 1_766_480_400_000L
        val oneDay = 24 * 60 * 60 * 1000L
        fun note(id: String, at: Long, pinned: Boolean = false) = Item(
            id = id,
            kind = ItemKind.NOTE,
            title = id,
            body = id,
            pinned = pinned,
            createdAt = at,
            traceId = "abcd1234",
        )

        val items = listOf(
            note("a", now),
            note("b", now - 1000),
            note("c", now - oneDay),
            note("d", now - 2000),
        )
        val groups = TimeFormat.groupByDay(items, now, zone)

        assertEquals("同一天出现两次就应是两组", 3, groups.size)
        assertEquals(listOf("a", "b"), groups[0].items.map { it.id })
        assertEquals(listOf("c"), groups[1].items.map { it.id })
        assertEquals(listOf("d"), groups[2].items.map { it.id })
        assertEquals("今天", groups[0].label)
        assertEquals("昨天", groups[1].label)
    }

    @Test
    fun `空列表分组为空`() {
        assertTrue(TimeFormat.groupByDay(emptyList(), 1_700_000_000_000L).isEmpty())
    }

    @Test
    fun `clock 输出两位数时和分`() {
        val zone = ZoneId.of("Asia/Shanghai")
        val text = TimeFormat.clock(1_766_480_400_000L, zone)
        assertEquals(5, text.length)
        assertEquals(':', text[2])
    }

    // ------------------------------------------------------------ Ids

    @Test
    fun `traceId 是 8 位十六进制`() {
        repeat(50) {
            val id = Ids.newTraceId()
            assertEquals(8, id.length)
            assertTrue(id.all { c -> c in "0123456789abcdef" })
        }
    }

    @Test
    fun `itemId 是 36 位小写 UUID 且单调递增`() {
        val ids = List(100) { Ids.newItemId() }
        ids.forEach { id ->
            assertEquals(36, id.length)
            assertTrue("必须是小写 UUID：$id", id.all { it in "0123456789abcdef-" })
        }
        val sorted = ids.sorted()
        assertEquals("UUIDv7 按字符串排序即按时间排序", ids, sorted)
        assertFalse("id 不能重复", ids.size != ids.toSet().size)
    }
}
