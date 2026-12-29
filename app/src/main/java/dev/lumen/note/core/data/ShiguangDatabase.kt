package dev.lumen.note.core.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.lumen.note.core.model.Ids

/**
 * 数据库定义（[[D-005]] §3）。
 *
 * 三条设置是刻意的，改之前先读理由：
 *
 * 1. `exportSchema = true` + ksp 的 `room.schemaLocation`：schema JSON 落到 `app/schemas/`，
 *    它是迁移审阅的唯一基线。关掉它等于以后只能靠猜写迁移。
 * 2. **不开 `fallbackToDestructiveMigration`**（[[D-005]] §3.5）：它会静默清库，
 *    与「本地优先、东西不许丢」直接冲突。宁可启动报错让人看见，也不能悄悄删数据。
 * 3. 外键由 Room 在 `onOpen` 里执行 `PRAGMA foreign_keys = ON`（有 FK 定义时自动），
 *    不手写 pragma；`DataLayerTest` 用 SET NULL 用例来证明它真的生效了。
 */
@Database(
    entities = [
        ItemEntity::class,
        CategoryEntity::class,
        CaptureAttemptEntity::class,
        ClassifierRuleEntity::class,
        FeedSourceEntity::class,
        FeedEntryEntity::class,
        ItemGroupEntity::class,
        ItemGroupMemberEntity::class,
        // P11（1.1.0）：缓冲区 / 草稿 / 组锚点
        BufferEntryEntity::class,
        NoteDraftEntity::class,
        ItemGroupAnchorEntity::class,
        // 2.0（B1）：导入作业 / 导入批次
        ImportJobEntity::class,
        ImportBatchEntity::class,
        // 2.0（B4）：任务 outbox
        TaskEntity::class,
    ],
    version = 5,
    exportSchema = true,
)
abstract class ShiguangDatabase : RoomDatabase() {

    abstract fun itemDao(): ItemDao

    abstract fun categoryDao(): CategoryDao

    abstract fun captureAttemptDao(): CaptureAttemptDao

    abstract fun classifierRuleDao(): ClassifierRuleDao

    abstract fun feedDao(): FeedDao

    abstract fun itemGroupDao(): ItemGroupDao

    abstract fun bufferDao(): BufferDao

    abstract fun draftDao(): DraftDao

    abstract fun importJobDao(): ImportJobDao

    abstract fun importBatchDao(): ImportBatchDao

    abstract fun taskDao(): TaskDao

    companion object {
        const val NAME = "shiguang.db"

        /**
         * v1 → v2（P9）：新增 `feed_sources` / `feed_entries` / `item_relations` 三张表。
         *
         * 这段**保留不动**：0.1.0 的 P9 调试包已经装到用户机器上，
         * v1 → v3 与 v2 → v3 两条升级路径都必须还能走。
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `feed_sources` (" +
                        "`id` TEXT NOT NULL, `url` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                        "`siteName` TEXT, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                        "`lastFetchedAt` INTEGER, `lastState` TEXT NOT NULL, `lastError` TEXT, " +
                        "PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_feed_sources_url` ON `feed_sources` (`url`)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `feed_entries` (" +
                        "`id` TEXT NOT NULL, `sourceId` TEXT NOT NULL, `position` INTEGER NOT NULL, " +
                        "`title` TEXT NOT NULL, `link` TEXT NOT NULL, `summary` TEXT NOT NULL, " +
                        "`publishedAt` INTEGER, `fetchedAt` INTEGER NOT NULL, `snapshotFile` TEXT, " +
                        "`snapshotSha256` TEXT, `snapshotBytes` INTEGER, PRIMARY KEY(`id`), " +
                        "FOREIGN KEY(`sourceId`) REFERENCES `feed_sources`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_feed_entries_sourceId` ON `feed_entries` (`sourceId`)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_feed_entries_sourceId_link` " +
                        "ON `feed_entries` (`sourceId`, `link`)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `item_relations` (" +
                        "`aId` TEXT NOT NULL, `bId` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "`source` TEXT NOT NULL, PRIMARY KEY(`aId`, `bId`), " +
                        "FOREIGN KEY(`aId`) REFERENCES `items`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                        "FOREIGN KEY(`bId`) REFERENCES `items`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_item_relations_aId` ON `item_relations` (`aId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_item_relations_bId` ON `item_relations` (`bId`)"
                )
            }
        }

        /**
         * v2 → v3（1.0.0）：关联文档从**边**（`item_relations`）改成**组**
         * （`item_groups` + `item_group_members`）。
         *
         * 为什么改：边是图，图就得做环检测；用户举的 `a-b`、`b-c`、`c-a` 说明
         * 「只连锚点」只是不打环，语义上 b 与 c 并不互认（[[D-006]] K53）。
         * 组是集合：`itemId` 是主键 → 一条最多属于一个组 → **结构上没有环**。
         *
         * **老数据不能丢**：把 v2 的边图按连通分量转成组（并查集在内存里跑，
         * P9 的边最多几百条，一次读全表没有压力）。转完才 DROP 旧表。
         */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `item_groups` (" +
                        "`id` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `item_group_members` (" +
                        "`itemId` TEXT NOT NULL, `groupId` TEXT NOT NULL, `joinedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`itemId`), " +
                        "FOREIGN KEY(`itemId`) REFERENCES `items`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                        "FOREIGN KEY(`groupId`) REFERENCES `item_groups`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_item_group_members_groupId` " +
                        "ON `item_group_members` (`groupId`)"
                )

                val pairs = mutableListOf<Pair<String, String>>()
                db.query("SELECT aId, bId FROM item_relations").use { c ->
                    while (c.moveToNext()) pairs += c.getString(0) to c.getString(1)
                }

                val parent = HashMap<String, String>()
                fun find(x: String): String {
                    var cur = x
                    while (true) {
                        val p = parent[cur] ?: return cur
                        if (p == cur) return cur
                        cur = p
                    }
                }
                for ((a, b) in pairs) {
                    val ra = find(a)
                    val rb = find(b)
                    if (ra != rb) parent[ra] = rb
                }

                val now = System.currentTimeMillis()
                val nodes = pairs.flatMap { listOf(it.first, it.second) }.distinct()
                for ((_, members) in nodes.groupBy { find(it) }) {
                    if (members.size < 2) continue
                    val groupId = Ids.newItemId()
                    db.execSQL(
                        "INSERT INTO item_groups (id, createdAt) VALUES (?, ?)",
                        arrayOf<Any>(groupId, now),
                    )
                    for (m in members) {
                        db.execSQL(
                            "INSERT OR REPLACE INTO item_group_members (itemId, groupId, joinedAt) " +
                                "VALUES (?, ?, ?)",
                            arrayOf<Any>(m, groupId, now),
                        )
                    }
                }
                db.execSQL("DROP TABLE IF EXISTS `item_relations`")
            }
        }

        /**
         * v3 → v4（1.1.0）：新增 `buffer_entries`（剪贴板缓冲区）、`note_drafts`（便签草稿）、
         * `item_group_anchors`（关联组的「第一个选定的文档」）。
         *
         * 老组也要有锚点：按 joinedAt 最早的成员回填——那正是当初并组时第一个选定的那篇
         * （P10 的 join 把整批成员写进同一毫秒的 joinedAt，所以并列时取表里先出现的）。
         * 老数据一律不动（不删、不改列），三条新表是纯增量。
         */
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `buffer_entries` (" +
                        "`id` TEXT NOT NULL, `kind` TEXT NOT NULL, `text` TEXT NOT NULL, `url` TEXT, " +
                        "`sourceApp` TEXT, `state` TEXT NOT NULL, `sensitive` INTEGER NOT NULL, " +
                        "`diggest` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_buffer_entries_state` ON `buffer_entries` (`state`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_buffer_entries_diggest` ON `buffer_entries` (`diggest`)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `note_drafts` (" +
                        "`draftKey` TEXT NOT NULL, `body` TEXT NOT NULL, `categoryId` TEXT, " +
                        "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`draftKey`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `item_group_anchors` (" +
                        "`groupId` TEXT NOT NULL, `itemId` TEXT NOT NULL, PRIMARY KEY(`groupId`), " +
                        "FOREIGN KEY(`groupId`) REFERENCES `item_groups`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                        "FOREIGN KEY(`itemId`) REFERENCES `items`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )

                // 老组回填锚点：按 joinedAt 最早取第一个成员。
                val firstOf = HashMap<String, String>()
                db.query(
                    "SELECT groupId, itemId FROM item_group_members ORDER BY joinedAt ASC"
                ).use { c ->
                    while (c.moveToNext()) {
                        val g = c.getString(0)
                        val m = c.getString(1)
                        if (firstOf[g] == null) firstOf[g] = m
                    }
                }
                for ((g, m) in firstOf) {
                    db.execSQL(
                        "INSERT OR REPLACE INTO item_group_anchors (groupId, itemId) VALUES (?, ?)",
                        arrayOf<Any>(g, m),
                    )
                }
            }
        }

        /**
         * v4 → v5（2.0）：新增 `import_jobs` / `import_batches`（B1 导入断点续作）
         * 与 `tasks`（B4 任务 outbox）。
         *
         * 纯增量三张空表，老数据一个字节不动（不删、不改列）。没有回填：
         * 导入作业与任务队列在 v4 时代根本不存在。
         */
        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `import_jobs` (" +
                        "`id` TEXT NOT NULL, `uri` TEXT NOT NULL, `sha256` TEXT NOT NULL, " +
                        "`schema` INTEGER NOT NULL, `total` INTEGER NOT NULL, `done` INTEGER NOT NULL, " +
                        "`status` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `import_batches` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `jobId` TEXT NOT NULL, " +
                        "`batchIndex` INTEGER NOT NULL, `rowCount` INTEGER NOT NULL, " +
                        "`committedAt` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`jobId`) REFERENCES `import_jobs`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_import_batches_jobId` " +
                        "ON `import_batches` (`jobId`)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `tasks` (" +
                        "`id` TEXT NOT NULL, `kind` TEXT NOT NULL, `payload` TEXT NOT NULL, " +
                        "`dedupeKey` TEXT NOT NULL, `status` TEXT NOT NULL, `attempts` INTEGER NOT NULL, " +
                        "`nextAt` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_tasks_dedupeKey` ON `tasks` (`dedupeKey`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_tasks_status_nextAt` ON `tasks` (`status`, `nextAt`)"
                )
            }
        }

        /**
         * 打开正式库。
         *
         * 不加 `allowMainThreadQueries`：主线程读写一旦被放行，StrictMode 也就形同虚设，
         * 而且「偶发卡顿」的来源会变得无法排查（[[D-005]] §7.1）。
         */
        fun open(context: Context): ShiguangDatabase = Room
            .databaseBuilder(context.applicationContext, ShiguangDatabase::class.java, NAME)
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
            .build()
    }
}
