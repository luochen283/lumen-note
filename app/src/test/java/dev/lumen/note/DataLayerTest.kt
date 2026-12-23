package dev.lumen.note

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import dev.lumen.note.core.data.CaptureLogRepositoryImpl
import dev.lumen.note.core.data.CategoryRepositoryImpl
import dev.lumen.note.core.data.ClassifierRuleEntity
import dev.lumen.note.core.data.ItemRepositoryImpl
import dev.lumen.note.core.data.PrefsStore
import dev.lumen.note.core.data.ShiguangDatabase
import dev.lumen.note.core.data.SnapshotStore
import dev.lumen.note.core.data.ThemeMode
import dev.lumen.note.core.data.toEntity
import dev.lumen.note.core.model.AttemptStage
import dev.lumen.note.core.model.AttemptStatus
import dev.lumen.note.core.model.BoxColors
import dev.lumen.note.core.model.CaptureAttempt
import dev.lumen.note.core.model.CaptureLogRepository
import dev.lumen.note.core.model.CategoryRepository
import dev.lumen.note.core.model.Ids
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.ItemKind
import dev.lumen.note.core.model.ItemRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
 * P1 数据层的验收测试（判据见 [[D-001]] 里程碑表 P1）。
 *
 * 五类必须有，缺一不算通过：
 * ① 四张表 CRUD；② 删盒子后 `items.categoryId` 变 NULL（外键 SET NULL 真生效）；
 * ③ 事务回滚；④ 快照原子写（在 SnapshotStoreTest）；⑤ 配额 LRU（同上）。
 *
 * 用**内存库**而不是文件库：测试要能反复建删，且不该留垃圾；
 * 外键约束在内存库上同样生效（Room 在 open 时执行 `PRAGMA foreign_keys = ON`），
 * 所以 SET NULL 用例的结论对正式库同样成立——这一点由下面的用例本身证明，不靠注释。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DataLayerTest {

    private lateinit var db: ShiguangDatabase
    private lateinit var items: ItemRepository
    private lateinit var categories: CategoryRepository
    private lateinit var logs: CaptureLogRepository
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ShiguangDatabase::class.java)
            // 测试线程直接查库，免去为每条断言包一层 withContext。
            // 正式代码里没有这个开关（见 ShiguangDatabase.open）。
            .allowMainThreadQueries()
            .build()
        tempDir = Files.createTempDirectory("shiguang-data-test").toFile()
        items = ItemRepositoryImpl(db, SnapshotStore(File(tempDir, "snapshots")))
        categories = CategoryRepositoryImpl(db)
        logs = CaptureLogRepositoryImpl(db)
    }

    @After
    fun tearDown() {
        db.close()
        tempDir.deleteRecursively()
    }

    private fun newNote(
        id: String = Ids.newItemId(),
        categoryId: String? = null,
        title: String = "标题",
        createdAt: Long = 1_700_000_000_000,
    ): Item = Item(
        id = id,
        kind = ItemKind.NOTE,
        title = title,
        body = "正文",
        categoryId = categoryId,
        createdAt = createdAt,
        traceId = "abcd1234",
    )

    // ---------------------------------------------------------------- ① CRUD

    @Test
    fun `四张表都能增删改查`() = runTest {
        // categories
        val cat = categories.create("灵感", null, now = 1_000).getOrThrow()
        assertEquals("灵感", cat.name)
        assertTrue("颜色键必须落在 8 色白名单里", cat.colorKey in BoxColors.KEYS)
        assertEquals("灵感", categories.find(cat.id)?.name)

        // items：插入 → 查 → 改正文
        val note = newNote(categoryId = cat.id)
        assertTrue(items.insert(note).isSuccess)
        assertEquals("标题", items.find(note.id)?.title)
        assertTrue(items.updateContent(note.id, "新标题", "新正文", now = 2_000).isSuccess)
        val updated = items.find(note.id)!!
        assertEquals("新标题", updated.title)
        assertEquals("新正文", updated.body)
        assertEquals(2_000L, updated.updatedAt)

        // capture_attempts：只追加
        logs.append(
            CaptureAttempt(
                itemId = note.id,
                traceId = note.traceId,
                stage = AttemptStage.SAVE,
                status = AttemptStatus.OK,
                startedAt = 3_000,
            )
        )
        assertEquals(1, logs.countFor(note.id))
        assertEquals(AttemptStage.SAVE, logs.observeByItem(note.id).first().single().stage)

        // classifier_rules：没有仓库，直接走 DAO
        db.classifierRuleDao().insert(
            ClassifierRuleEntity(
                id = "rule-1",
                matcher = "HOST_SUFFIX",
                pattern = "sspai.com",
                categoryId = cat.id,
                priority = 10,
                enabled = true,
                createdAt = 1_000,
            )
        )
        assertEquals("rule-1", db.classifierRuleDao().enabled().single().id)

        // 盒子改名改色
        assertTrue(categories.rename(cat.id, "待读").isSuccess)
        assertEquals("待读", categories.find(cat.id)?.name)
        assertTrue(categories.recolor(cat.id, BoxColors.MIST).isSuccess)
        assertEquals(BoxColors.MIST, categories.find(cat.id)?.colorKey)
    }

    @Test
    fun `软删除进回收站，恢复后回到列表`() = runTest {
        val note = newNote()
        items.insert(note).getOrThrow()
        assertEquals(1, items.count())

        assertTrue(items.softDelete(note.id, now = 4_000).isSuccess)
        assertEquals("软删后不该出现在列表", 0, items.count())
        assertEquals("回收站应当能看到", 1, items.observeRecycleBin().first().size)
        assertNotNull("软删只改 deletedAt，行还在", items.find(note.id))

        assertTrue(items.restore(note.id, now = 5_000).isSuccess)
        assertEquals(1, items.count())
        assertEquals(0, items.observeRecycleBin().first().size)
    }

    @Test
    fun `重复插入同一 id 失败但不影响已有数据`() = runTest {
        val note = newNote()
        items.insert(note).getOrThrow()
        val again = items.insert(note.copy(title = "另一条"))
        assertTrue("主键冲突应当返回失败而不是抛出", again.isFailure)
        assertEquals("标题", items.find(note.id)?.title)
        assertEquals(1, items.count())
    }

    @Test
    fun `盒子重名被拒绝，同名改自己不算重名`() = runTest {
        val cat = categories.create("灵感", null, 1_000).getOrThrow()
        assertTrue("重名应当失败", categories.create("灵感", null, 2_000).isFailure)
        assertTrue("去空格后重名也应当失败", categories.create("  灵感  ", null, 3_000).isFailure)
        assertTrue("改成自己原来的名字不该报错", categories.rename(cat.id, "灵感").isSuccess)
        assertTrue("空白名应当失败", categories.rename(cat.id, "   ").isFailure)
        assertTrue(
            "超 30 字应当失败",
            categories.rename(cat.id, "库".repeat(CategoryRepository.MAX_NAME_LENGTH + 1)).isFailure,
        )
    }

    @Test
    fun `首次种子三个盒子且幂等`() = runTest {
        assertEquals(3, categories.ensureSeeded(now = 1_000))
        assertEquals(3, categories.all().size)
        assertEquals(0, categories.ensureSeeded(now = 2_000))
        assertEquals(CategoryRepository.SEED_NAMES, categories.all().map { it.name })
    }

    // ------------------------------------------------- ② 外键 SET NULL / CASCADE

    @Test
    fun `删盒子后条目回到未分类`() = runTest {
        val cat = categories.create("灵感", null, 1_000).getOrThrow()
        val note = newNote(categoryId = cat.id)
        items.insert(note).getOrThrow()
        assertEquals(1, items.observeByCategory(cat.id).first().size)

        assertTrue(categories.delete(cat.id).isSuccess)

        val after = items.find(note.id)!!
        assertNull("外键 ON DELETE SET NULL 没生效，条目变成了悬空分类", after.categoryId)
        assertEquals("条目本身不能被连带删掉", 1, items.count())
        assertEquals(1, items.observeByCategory(null).first().size)
    }

    @Test
    fun `彻底删除条目会连带删掉抓取记录`() = runTest {
        val note = newNote()
        items.insert(note).getOrThrow()
        logs.append(
            CaptureAttempt(
                itemId = note.id,
                traceId = note.traceId,
                stage = AttemptStage.ENQUEUED,
                status = AttemptStatus.OK,
                startedAt = 1_000,
            )
        )
        assertEquals(1, logs.countFor(note.id))

        assertTrue(items.hardDelete(note.id).isSuccess)

        assertEquals(0, logs.countFor(note.id))
        assertNull(items.find(note.id))
    }

    @Test
    fun `软删除不会连带删掉抓取记录`() = runTest {
        val note = newNote()
        items.insert(note).getOrThrow()
        logs.append(
            CaptureAttempt(
                itemId = note.id,
                traceId = note.traceId,
                stage = AttemptStage.SAVE,
                status = AttemptStatus.OK,
                startedAt = 1_000,
            )
        )
        items.softDelete(note.id, now = 2_000).getOrThrow()
        assertEquals("回收站里的条目仍应保留抓取记录", 1, logs.countFor(note.id))
    }

    // ---------------------------------------------------------------- ③ 事务

    @Test
    fun `事务中途失败会整体回滚`() = runTest {
        val survivor = newNote(title = "已存在")
        items.insert(survivor).getOrThrow()

        val doomed = newNote(title = "将被回滚")
        val failed = runCatching {
            db.withTransaction {
                db.itemDao().insert(doomed.toEntity())
                // 同一事务里再插一次 survivor：主键冲突，整个事务必须回滚
                db.itemDao().insert(survivor.toEntity())
            }
        }

        assertTrue("重复主键应当抛出", failed.isFailure)
        assertNull("事务回滚失败，doomed 残留了", items.find(doomed.id))
        assertEquals(1, items.count())
    }

    // ------------------------------------------------------------ 偏好（DataStore）

    @Test
    fun `偏好能写入并读回`() = runTest {
        val file = File(tempDir, "datastore/prefs.preferences_pb")
        file.parentFile?.mkdirs()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val store = PrefsStore(
                PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
            )
            val initial = store.flow.first()
            assertEquals(ThemeMode.SYSTEM, initial.themeMode)
            assertFalse(initial.firstLaunchDone)
            assertNull(initial.defaultCategoryId)

            store.setThemeMode(ThemeMode.DARK)
            store.setFirstLaunchDone()
            store.setDefaultCategoryId("cat-1")
            val after = store.flow.first()
            assertEquals(ThemeMode.DARK, after.themeMode)
            assertTrue(after.firstLaunchDone)
            assertEquals("cat-1", after.defaultCategoryId)

            // 传 null 必须真的删键，而不是写一个空串
            store.setDefaultCategoryId(null)
            assertNull(store.flow.first().defaultCategoryId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `未知主题值回落 SYSTEM`() {
        // 库里读到脏值时不能崩在启动路径上（见 ThemeMode.fromDb 的注释）
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromDb("PURPLE"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromDb(null))
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromDb("LIGHT"))
    }
}
