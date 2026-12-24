package dev.lumen.note.core.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Room 实体（[[D-005]] §3）。
 *
 * 与 `core/model` 的领域模型刻意分开：实体带注解、随 schema 迁移变化；
 * 领域模型是 UI 与模块看到的稳定契约。两者之间由 `Mappers.kt` 转换。
 *
 * 所有时间列都是 UTC 毫秒，命名统一 `…At`。
 */

@Entity(
    tableName = "items",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["categoryId"],
            // 删盒子不删东西：条目回到「未分类」。这条约束是 P3 的验收判据之一。
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["createdAt"]),
        Index(value = ["categoryId"]),
        Index(value = ["url"]),
        Index(value = ["captureState"]),
    ],
)
data class ItemEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val title: String,
    val body: String,
    val url: String? = null,
    val siteName: String? = null,
    val excerpt: String? = null,
    val snapshotFile: String? = null,
    val snapshotSha256: String? = null,
    val captureState: String,
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val categoryId: String? = null,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val deletedAt: Long? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val capturedAt: Long? = null,
    val publishedAt: Long? = null,
    val sourceApp: String? = null,
    val traceId: String,
)

@Entity(
    tableName = "categories",
    indices = [Index(value = ["name"], unique = true)],
)
data class CategoryEntity(
    @PrimaryKey val id: String,
    val name: String,
    val colorKey: String,
    val sortOrder: Int,
    val createdAt: Long,
)

@Entity(
    tableName = "capture_attempts",
    foreignKeys = [
        ForeignKey(
            entity = ItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["itemId"],
            // 条目彻底删除时，它的抓取记录一起走。软删除不触发（deletedAt 只是改列）。
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["itemId"]), Index(value = ["traceId"])],
)
data class CaptureAttemptEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val itemId: String,
    val traceId: String,
    val stage: String,
    val status: String,
    val message: String? = null,
    val httpStatus: Int? = null,
    val bytes: Long? = null,
    val startedAt: Long,
    val durationMs: Long = 0,
)

@Entity(
    tableName = "classifier_rules",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["categoryId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["categoryId"]), Index(value = ["priority"])],
)
data class ClassifierRuleEntity(
    @PrimaryKey val id: String,
    val matcher: String,
    val pattern: String,
    val categoryId: String,
    val priority: Int = 100,
    val enabled: Boolean = true,
    @ColumnInfo(defaultValue = "0") val createdAt: Long = 0,
)

// ------------------------------------------------ P9：订阅信源 / 关联文档

/**
 * 一个订阅信源（P9）。
 *
 * P7 把 RSS 地址当成 `items.kind='RSS'` 的一个条目：正文是整张条目列表，
 * 在时光流里和普通条目混在一起。P9 用户要求「把 rss 显示拆开，在二级菜单中单独列出部分，
 * 收到 rss 连接即默认作为信源录入」——所以信源有自己的表，**不再进 items**。
 *
 * `lastState` 取 [dev.lumen.note.core.model.FeedState] 的名字（字符串存库，理由同 ThemeMode）。
 */
@Entity(
    tableName = "feed_sources",
    indices = [Index(value = ["url"], unique = true)],
)
data class FeedSourceEntity(
    @PrimaryKey val id: String,
    val url: String,
    val title: String,
    val siteName: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val lastFetchedAt: Long? = null,
    val lastState: String = "PENDING",
    val lastError: String? = null,
)

/**
 * 订阅源里的一条（P9）。
 *
 * `(sourceId, link)` 唯一：同一篇文在 feed 里重复出现（翻页、重发）只留一条。
 * `position` 是 feed 原文里的次序（0 = 最新），「最新」与「往期」就按它分，
 * 不依赖各站点五花八门的时间格式（有些 feed 根本不写 pubDate）。
 * `snapshotFile` 非空 = 这条的「快照」已经抓下来了（P9：最新一条以盒子形式推快照）。
 */
@Entity(
    tableName = "feed_entries",
    foreignKeys = [
        ForeignKey(
            entity = FeedSourceEntity::class,
            parentColumns = ["id"],
            childColumns = ["sourceId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["sourceId"]),
        Index(value = ["sourceId", "link"], unique = true),
    ],
)
data class FeedEntryEntity(
    @PrimaryKey val id: String,
    val sourceId: String,
    val position: Int,
    val title: String,
    val link: String,
    val summary: String = "",
    val publishedAt: Long? = null,
    val fetchedAt: Long,
    val snapshotFile: String? = null,
    val snapshotSha256: String? = null,
    val snapshotBytes: Long? = null,
)

/**
 * 关联文档的「组」（P10）。
 *
 * P9 用 `item_relations` 存两两成对的**边**，用户随即指出：`a-b`、`b-c` 之后再 `c-a`
 * 必然成环（见 [[D-006]] K53）。边是图，图就要环检测；而用户的真实意图是
 * 「这几篇是一回事」——那是**集合**，不是图。所以改成组：
 *
 * - 组之间互不相交，**结构上不可能有环**，`join` 里没有一行环检测代码。
 * - 组是扁平的：**没有父子、不做嵌套**（理由见 `core/model/GroupModels.kt` 顶部）。
 */
@Entity(tableName = "item_groups")
data class ItemGroupEntity(
    @PrimaryKey val id: String,
    val createdAt: Long,
)

/**
 * 组与文档的成员关系（P10）。
 *
 * `itemId` 是**主键** = 一条文档最多属于一个组。这条约束就是「无环」的全部秘密：
 * 并组只是把人从旧组挪到新组，不会出现「同一篇同时挂在两个组下」的分叉，
 * 也就不可能绕回来闭合成环。
 *
 * 两条外键都 CASCADE：硬删文档 / 删组，成员行跟着走；软删除不触发（同 capture_attempts）。
 */
@Entity(
    tableName = "item_group_members",
    foreignKeys = [
        ForeignKey(
            entity = ItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["itemId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = ItemGroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["groupId"])],
)
data class ItemGroupMemberEntity(
    @PrimaryKey val itemId: String,
    val groupId: String,
    val joinedAt: Long,
)

// ------------------------------------------------ P11（1.1.0）：缓冲区 / 草稿 / 组锚点

/**
 * 剪切板缓冲区的一行（1.1.0，[[D-005]] §16.1）。
 *
 * **不进 `items`**：缓冲区不是资料库，也不进导出；用户显式点「存下」后才走
 * `CaptureService` 成为正式条目。`diggest` 是原文指纹，历史行（PROMOTED/DIMISSED）
 * 也留着只为了「同一段剪贴板不再反复冒出来」。
 */
@Entity(
    tableName = "buffer_entries",
    indices = [Index(value = ["state"]), Index(value = ["diggest"])],
)
data class BufferEntryEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val text: String,
    val url: String? = null,
    val sourceApp: String? = null,
    val state: String,
    val sensitive: Boolean,
    val diggest: String,
    val createdAt: Long,
)

/**
 * 便签草稿（1.1.0，[[D-005]] §16.6）：用户没写完就被杀/没电时的兜底。
 *
 * `key` = 已有便签的 itemId，或新便签的固定键（见 `NEW_DRAFT_KEY`）。
 * 正式保存成功后删行；不进时光流、不进导出、不进 LLM。
 */
@Entity(tableName = "note_drafts")
data class NoteDraftEntity(
    @PrimaryKey val draftKey: String,
    val body: String,
    val categoryId: String? = null,
    val updatedAt: Long,
)

/**
 * 关联组的「锚点」（1.1.0，[[D-005]] §16.4）：用户**第一个选定**的那篇文档。
 *
 * 用户拍板：「第一个文档，就是用户第一个选定的文档……比如说用户选定了 a，
 * 后来再次选定了 b 或 c 或 d，那么 a 就长出来的比较多」。
 * 用单独一张表而不是给 `item_groups` 加一列：本项目的 sqlite 方言没有 `ALTE TABLE`，
 * 另建表也是更诚实的 1:1 关系（组解散/锚点条目硬删时由外键 CASCADE 带走）。
 */
@Entity(
    tableName = "item_group_anchors",
    foreignKeys = [
        ForeignKey(
            entity = ItemGroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = ItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["itemId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ItemGroupAnchorEntity(
    @PrimaryKey val groupId: String,
    val itemId: String,
)
