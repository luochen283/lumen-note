package dev.lumen.note

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.lumen.note.core.data.CategoryRepositoryImpl
import dev.lumen.note.core.data.ItemRepositoryImpl
import dev.lumen.note.core.data.PrefsStore
import dev.lumen.note.core.data.ShiguangDatabase
import dev.lumen.note.core.data.SnapshotStore
import dev.lumen.note.core.model.BoxColors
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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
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
 * P3 分类层的验收测试（判据见 [[D-001]] 里程碑表 P3）。
 *
 * 四类必须有，缺一不算通过：
 * ① 移入盒子后 **重新订阅** Flow 仍在（证明真落库，不是只在内存里改）；
 * ② 删盒子后条目 `categoryId` 变 null 且条目本身还在；
 * ③ 计数只数未删除的条目；
 * ④ 重名 / 超 30 字 / 空白名被拒。
 *
 * 用**真 Room 内存库**而不是假仓库：P3 的核心是「拖进盒子后重启还在」，
 * 而「重启还在」这件事只能由真数据库证明——假仓库只会证明假仓库自己记得。
 * 这也是与 CaptureLayerTest 的分工：那边验纯逻辑，这边验持久化。
 *
 * **本文件证明不了拖拽手感**（落点跟手程度、HapticFeedback 时机、长按阈值）。
 * 它证明的是「拖拽最终调用的那个方法把 categoryId 写对了」。
 * 手感属于未验证（无设备），交付说明里不许写成「拖拽已验证」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CategoryLayerTest {

    private lateinit var db: ShiguangDatabase
    private lateinit var items: ItemRepository
    private lateinit var categories: CategoryRepository
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ShiguangDatabase::class.java)
            // 测试线程直接查库；正式代码里没有这个开关（见 ShiguangDatabase.open）。
            .allowMainThreadQueries()
            .build()
        tempDir = Files.createTempDirectory("shiguang-category-test").toFile()
        items = ItemRepositoryImpl(db, SnapshotStore(File(tempDir, "snapshots")))
        categories = CategoryRepositoryImpl(db)
    }

    @After
    fun tearDown() {
        db.close()
        tempDir.deleteRecursively()
    }

    private fun newNote(
        title: String = "标题",
        categoryId: String? = null,
        createdAt: Long = 1_700_000_000_000,
    ): Item = Item(
        id = Ids.newItemId(),
        kind = ItemKind.NOTE,
        title = title,
        body = title,
        categoryId = categoryId,
        createdAt = createdAt,
        traceId = "abcd1234",
    )

    // ------------------------------------------- ① 移入盒子后重新订阅仍在

    @Test
    fun `移入盒子后重新订阅仍在`() = runTest {
        val box = categories.create("灵感", null, 1_000).getOrThrow()
        val note = newNote()
        items.insert(note).getOrThrow()
        assertNull("前置条件：刚插入时未分类", items.find(note.id)?.categoryId)

        assertTrue(items.moveToCategory(note.id, box.id, now = 2_000).isSuccess)

        // 重新订阅（等价于「退出页面再进来」）：能查到才算真落库。
        val inBox = items.observeByCategory(box.id).first()
        assertEquals(1, inBox.size)
        assertEquals(note.id, inBox.single().id)
        assertEquals(box.id, inBox.single().categoryId)

        // 未分类里应当看不到它了。
        assertEquals(0, items.observeByCategory(null).first().size)
    }

    @Test
    fun `移回未分类后盒子与未分类都正确`() = runTest {
        val box = categories.create("待读", null, 1_000).getOrThrow()
        val note = newNote()
        items.insert(note).getOrThrow()
        items.moveToCategory(note.id, box.id, 2_000).getOrThrow()

        assertTrue(items.moveToCategory(note.id, null, now = 3_000).isSuccess)

        assertNull(items.find(note.id)?.categoryId)
        assertEquals(0, items.observeByCategory(box.id).first().size)
        assertEquals(1, items.observeByCategory(null).first().size)
    }

    @Test
    fun `移入不存在的条目返回失败而不是抛异常`() = runTest {
        val ghost = Ids.newItemId()
        val result = items.moveToCategory(ghost, null, now = 1_000)
        assertTrue("受影响行数为 0 必须变成 Result.failure", result.isFailure)
    }

    // --------------------------------- ② 删盒子后条目回未分类且条目仍在

    @Test
    fun `删盒子后条目回到未分类且条目仍在`() = runTest {
        val box = categories.create("收藏", null, 1_000).getOrThrow()
        val note = newNote()
        items.insert(note).getOrThrow()
        items.moveToCategory(note.id, box.id, 2_000).getOrThrow()
        assertEquals(1, items.observeByCategory(box.id).first().size)

        assertTrue(categories.delete(box.id).isSuccess)

        val after = items.find(note.id)
        assertNotNull("删盒子不能把条目一起删掉", after)
        assertNull("外键 ON DELETE SET NULL 没生效", after!!.categoryId)
        assertEquals(1, items.observeByCategory(null).first().size)
        assertEquals("盒子本身应消失", 0, categories.all().size)
    }

    // ------------------------------------------------- ③ 计数只算未删除

    @Test
    fun `计数只算未删除条目`() = runTest {
        val box = categories.create("灵感", null, 1_000).getOrThrow()
        val a = newNote(title = "盒内一", categoryId = box.id)
        val b = newNote(title = "盒内二", categoryId = box.id)
        val c = newNote(title = "未分类")
        listOf(a, b, c).forEach { items.insert(it).getOrThrow() }

        items.softDelete(b.id, now = 2_000).getOrThrow()

        val counts = items.observeCounts().first()
        assertEquals("盒内删掉一条后应只剩 1", 1, counts.byCategory[box.id] ?: 0)
        assertEquals(1, counts.uncategorized)
        assertEquals("回收站单独计数", 1, counts.trash)
        assertEquals("未删除总数不含回收站", 2, counts.aliveTotal)
    }

    @Test
    fun `空盒子不出现在计数里但取值为零`() = runTest {
        val empty = categories.create("空盒", null, 1_000).getOrThrow()
        items.insert(newNote()).getOrThrow()

        val counts = items.observeCounts().first()
        assertNull("空盒子不该出现在 map 里", counts.byCategory[empty.id])
        assertEquals("但 of() 要给出 0，界面不必自己判空", 0, counts.of(empty.id))
        assertEquals(1, counts.of(null))
    }

    @Test
    fun `彻底删除后计数同步减少`() = runTest {
        val box = categories.create("灵感", null, 1_000).getOrThrow()
        val note = newNote(categoryId = box.id)
        items.insert(note).getOrThrow()
        assertEquals(1, items.observeCounts().first().byCategory[box.id])

        items.hardDelete(note.id).getOrThrow()

        val counts = items.observeCounts().first()
        assertEquals(0, counts.byCategory[box.id] ?: 0)
        assertEquals(0, counts.trash)
        assertEquals(0, counts.aliveTotal)
    }

    // --------------------------------------------------- ④ 名字校验

    @Test
    fun `空白名与超长名与重名都被拒`() = runTest {
        categories.create("灵感", null, 1_000).getOrThrow()

        assertTrue("空白名必须拒绝", categories.create("   ", null, 2_000).isFailure)
        assertTrue(
            "超过 ${CategoryRepository.MAX_NAME_LENGTH} 字必须拒绝",
            categories.create("盒".repeat(CategoryRepository.MAX_NAME_LENGTH + 1), null, 3_000).isFailure,
        )
        assertTrue("重名必须拒绝", categories.create("灵感", null, 4_000).isFailure)
        assertTrue("去空格后重名也算重名", categories.create("  灵感  ", null, 5_000).isFailure)

        assertEquals(1, categories.all().size)
    }

    @Test
    fun `改名与改色的边界`() = runTest {
        val box = categories.create("灵感", null, 1_000).getOrThrow()
        val other = categories.create("待读", null, 2_000).getOrThrow()

        assertTrue("改成自己原来的名字不算重名", categories.rename(box.id, "灵感").isSuccess)
        assertTrue("改成别人的名字算重名", categories.rename(box.id, "待读").isFailure)
        assertTrue(categories.rename(box.id, "想法").isSuccess)
        assertEquals("想法", categories.find(box.id)?.name)
        assertEquals("待读", categories.find(other.id)?.name)

        assertTrue(categories.recolor(box.id, "nonsense-key").isSuccess)
        assertTrue(
            "非法色键必须回落白名单里的值，不能把脏值写进库",
            categories.find(box.id)!!.colorKey in BoxColors.KEYS,
        )
    }

    @Test
    fun `种子盒子只种一次`() = runTest {
        assertEquals(3, categories.ensureSeeded(now = 1_000))
        assertEquals(0, categories.ensureSeeded(now = 2_000))
        assertEquals(CategoryRepository.SEED_NAMES, categories.all().map { it.name })
    }

    /**
     * `ensureSeeded` 的口径就是「表非空就不种」，不是「种过一次就不种」。
     *
     * 这条用例最初被我写成「删光后应当仍是 0 个」，跑出来是 3 —— **错的是断言，不是实现**。
     * 把真实口径钉在这里，是为了让下一个人知道：**防复活不能靠 ensureSeeded**，
     * 它只看表里当前有没有行。真正的防线在 `AppContainer.bootstrap` 的 `firstLaunchDone`，
     * 由下一条用例覆盖。
     */
    @Test
    fun `ensureSeeded 只看表是否为空，删光后会重新补种`() = runTest {
        categories.ensureSeeded(now = 1_000)
        categories.all().forEach { categories.delete(it.id).getOrThrow() }
        assertEquals(0, categories.all().size)

        assertEquals("表空了就会重新种满", 3, categories.ensureSeeded(now = 2_000))
        assertEquals(3, categories.all().size)
    }

    /**
     * 真正的防复活：`bootstrapCategories` 用 DataStore 的 `firstLaunchDone` 记住「已经种过了」。
     *
     * 直接调顶层函数 `bootstrapCategories`，而不是再造一个 `AppContainer`：
     * DataStore 对**同一个文件只允许一个实例**，第二个实例会直接抛异常，
     * 那样验的是框架限制，不是我们的幂等逻辑。所以这里塞临时文件 DataStore + 内存库。
     *
     * 但 DataStore 必须是真的：要验的正是「跨两次调用，状态有没有落盘被记住」，
     * 假实现只能证明假实现自己记得。
     */
    @Test
    fun `bootstrap 只补种一次，删光盒子后不再复活`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = scope,
            produceFile = { File(tempDir, "prefs/prefs.preferences_pb").apply { parentFile?.mkdirs() } },
        )
        try {
            val prefs = PrefsStore(dataStore)

            bootstrapCategories(prefs, categories, now = { 1_000L })
            assertEquals(CategoryRepository.SEED_NAMES, categories.all().map { it.name })
            assertTrue(
                "首次补种成功后必须置位，否则每次冷启动都会重种",
                prefs.flow.first().firstLaunchDone,
            )

            // 用户把三个盒子全删掉。
            categories.all().forEach { categories.delete(it.id).getOrThrow() }
            assertEquals(0, categories.all().size)

            // 再来一次：因为 firstLaunchDone 已置位，不该复活。
            bootstrapCategories(prefs, categories, now = { 2_000L })
            assertEquals(
                "删光后复活说明幂等靠错了东西（不能只看 categories 表是否为空）",
                0,
                categories.all().size,
            )
        } finally {
            scope.cancel()
        }
    }
}
