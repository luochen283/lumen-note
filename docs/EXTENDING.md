# 扩展指南（EXTENDING）

> 回答一件事：**加一种新的内容类型要碰哪几个文件、哪几处会被编译器拦住**。
> 接口定义在 `core/model/Registry.kt`，装配点只有 `AppContainer.kt` 的 `captureModules`。
> 这一页用「图片」做例子，并写清「注册制省掉的是什么、省不掉的是什么」。

---

## 1. 扩展点长什么样（现状，不是设想）

```kotlin
// core/model/Registry.kt
interface ContentModule : RegistryEntry {          // id / priority 来自 RegistryEntry
    val displayName: String
    fun canHandle(input: CaptureInput): Boolean
    suspend fun create(input: CaptureInput, ctx: CaptureContext): String   // 返回新条目 id
}

interface Classifier : RegistryEntry {
    suspend fun classify(item: Item): CategorySuggestion?   // 返回 null = 不表态
}

class ModuleRegistry<T : RegistryEntry>(modules: List<T>)   // 构造时校验 id 唯一、非空，按 priority 稳定排序
```

`CaptureContext` 只给模块三样东西：`now`、`traceId`、`categoryId`，以及 `newItemId()`。**不给整库**。

**现状（2026-12-23，别误会）**：
- 已注册的模块只有 `NoteModule`（`priority = 0`）与 `WebModule`（`priority = 10`）。
- `Classifier` 接口与 `classifier_rules` 表都在，但 **V1 没有注册任何分类器、也没有调用点**：`CaptureService` 不调 `classify`。自动分类是「留了注册点」，不是「已经能用」。
- 注册表是**编译期**的：不用反射、不动态加载 Dex（[[D-006]] F6）。加类型 = 新建类 + 在 `AppContainer` 的 list 里加一行；代价是**必须重新出包**，好处是「为什么这条走了那个模块」永远可复现。

---

## 2. 最小示例：图片模块

### 步 1　加输入类型（`core/model/CaptureInput.kt`）

`CaptureInput` 是 `sealed interface`，子类必须同包。**只收 `String` 的 URI，不收 `android.net.Uri`**——`core/model` 是纯 Kotlin，不依赖 Android（依赖方向见 [[D-005]] §2）。

```kotlin
data class Image(
    val uri: String,                    // content://… 或 file://…
    val caption: String? = null,
    override val sourceApp: String? = null,
) : CaptureInput
```

### 步 2　加内容类型枚举（`core/model/Models.kt`）

```kotlin
enum class ItemKind { NOTE, WEB, IMAGE }
```

`when (item.kind)` 是穷尽的，编译器会立刻把 `core/design/ItemRow.kt` 的
`previewOf` / `kindLabel` 两处标红——照着补 `ItemKind.IMAGE -> "图片"` 与预览文本即可。
`ItemDetailScreen` 里用的是条件 `when { ... }`，编译器不会提醒，**要自己去看**：
详情页目前只按 `NOTE`/`WEB` 分支决定渲染 Markdown 还是抓取状态，图片要有自己的分支。

### 步 3　写模块（`core/capture/ImageModule.kt`）

```kotlin
package dev.lumen.note.core.capture

import dev.lumen.note.core.model.*

class ImageModule(private val items: ItemRepository) : ContentModule {
    override val id = "image"
    override val displayName = "图片"
    override val priority = 20                  // 便签 0 / 网页 10 / 图片 20

    override fun canHandle(input: CaptureInput): Boolean = input is CaptureInput.Image

    override suspend fun create(input: CaptureInput, ctx: CaptureContext): String {
        val image = input as? CaptureInput.Image
            ?: error("ImageModule 只接受 Image 输入，收到 ${input::class.simpleName}")
        require(image.uri.length <= 2048) { "图片地址过长" }
        val id = ctx.newItemId()
        items.insert(
            Item(
                id = id,
                kind = ItemKind.IMAGE,
                title = image.caption?.take(80)?.ifBlank { "图片" } ?: "图片",
                body = image.caption.orEmpty(),
                url = image.uri,                 // 见下方「取舍」
                captureState = CaptureState.NONE, // 没有抓取概念
                categoryId = ctx.categoryId,
                createdAt = ctx.now,
                updatedAt = ctx.now,
                sourceApp = image.sourceApp,
                traceId = ctx.traceId,
            )
        ).getOrThrow()
        return id
    }
}
```

**取舍（不想清楚会返工）**：
- `Item` 没有媒体字段。最小做法是把 URI 放 `url`（`WebModule` 的去重只对 `CaptureInput.Link` 生效，不会误伤）；但导出 JSON 与详情页会把 `url` 当网页链接展示，所以详情页的 kind 分支必须一并改。
- **图片本身没有被复制进私有目录**：`content://` 的读权限在进程重启或文件被删后会失效。要长期可用，得在拿到 URI 时 `takePersistableUriPermission` 并把字节拷进 `filesDir/images/`（按 `SnapshotStore` 的规矩：白名单 id、`.tmp` → 原子换名、单文件上限、配额）。**这一步不写，笔记里就只是一串 URI。**
- 显示缩略图通常要引入图片加载库（如 Coil）——那是**新依赖**，要过 [[D-005]] §7.4 的清单审计（`aapt2 dump permissions` + 合并清单回写）并确认没有网络加载路径。

### 步 4　注册（`app/AppContainer.kt`，唯一一行）

```kotlin
val captureModules: ModuleRegistry<ContentModule> by lazy {
    ModuleRegistry(
        listOf(
            NoteModule(itemRepository),
            WebModule(itemRepository),
            ImageModule(itemRepository),   // ← 新增
        )
    )
}
```

排序由各模块自己的 `priority` 决定，不靠 list 的书写顺序；`priority` 只在**两个模块都能处理同一输入**时才影响结果（如便签优先于网页，避免纯文本被当成链接）。

### 步 5　入口（这一步最容易被漏掉）

**注册表不会让新类型凭空出现。** `CaptureService.submitText` 只经 `UrlDetector` 产出 `Text`/`Link`，永远不会产出 `Image`。至少要改一处入口：
- 应用内：在 `QuickCaptureSheet` 或盒子页加一个动作，构造 `CaptureInput.Image(...)` 后调 `captureService.submit(input)`（**不要绕过 `CaptureService`** 直接 `items.insert`，否则 traceId、默认盒子、去重这些逻辑就少一份实现）。
- 系统分享：当前 `MainActivity` 只接 `ACTION_SEND` + `text/plain`；图片要加 `image/*` 的 intent-filter 并在 `handleShareIntent` 里读 `Intent.EXTRA_STREAM`。加 Manifest 要重跑清单审计。

### 步 6　测试（不写就不算完成）

照 `CaptureLayerTest` 的假仓库风格加两条：
1. `ImageModule.canHandle(Image) == true` 且 `submit(Image(...))` 返回 `Saved`、`items` 里那条 `kind == IMAGE`、`traceId` 非空；
2. 未注册 Image 模块时 `submit(Image)` 返回 `Failed("没有模块能处理这种内容")`——这条证明「路由真的查注册表」，而不是硬编码。
`ModuleRegistry` 拒绝重复 id / 空 id / 按 priority 排序，已有用例（`CaptureLayerTest` 三条），新模块不用重复测。

跑 `:app:testDebugUnitTest --rerun --no-build-cache`，核对 XML 内部时间戳（[[D-001]] §7）。

---

## 3. 分类器（`Classifier`）怎么接

接口在，但**没有调用点**。要启用自动分类，至少三处：
1. 写一个 `Classifier` 实现（读 `classifier_rules`：`matcher` 是 `HOST_SUFFIX` / `KEYWORD` / `URL_CONTAINS`，`pattern` ≤ 200 字）；
2. 在 `AppContainer` 里建第二个 `ModuleRegistry<Classifier>`；
3. 在 `CaptureService.submit` 写库之后（或新建条目的 `categoryId` 为 null 时）调用，命中就 `moveToCategory`——并想清楚「用户手工分过类的条目还要不要自动改」；建议**只在 `categoryId == null` 时自动填**，否则会把手动分类冲掉。

这是设计（[[D-005]] §6）里的扩展点，**不是 V1 的功能**；做它要新开里程碑，不要顺手塞进某个修复。

---

## 4. 做完了别忘

- `docs/04-设计口径.md` §6 的注册表示例已写死两种模块，加类型后回写；
- 新增依赖 → 重跑权限/组件审计并回写 [[D-005]] §7.4（[[D-006]] K21 那类「文档一套包里一套」就是这么来的）；
- 新坑/岔路补进 [[D-006]]（四段式：现象 → 路径 → 根因 → 落点）；
- 改完 `docs/00` 断点状态，跑 `python meta/tools/index_docs.py --all` 与 `--refs`（退出码都 0 才算完成）。
