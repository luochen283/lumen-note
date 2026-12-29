# 安全口径与落地对照（SAFETY）

> [[D-005]] §7 是**口径**，这一页逐条落到「代码在哪、哪条测试钉住、哪些其实没验」。
> 判据：**没有测试也没有实测的，一律标「未验证」，不写成「已保证」**。
> 本轮（2026-12-23，P5 收尾）逐条对照过一遍，发现的差距写在各表「状态」列与 §5。

---

## 1. 内存（RAM）

| 风险 | 措施与落点 | 证据 | 状态 |
|---|---|---|---|
| 大响应 OOM | `PageFetcher.readCapped`：8 KiB 缓冲边读边计数，超 4 MiB 立刻断开；声明的 `Content-Length` 超限直接拒，不按它 `ByteArray(size)` 预分配 | `FetchPipelineTest`：`超过 4 MiB 的响应被拒绝且不留快照` | 已测 |
| 大文本入库 | 抓取正文 ≤ 1 MiB 字符（`Extractor.MAX_BODY_CHARS` / `CaptureReport.MAX_BODY_CHARS`）；**便签 ≤ 200k 字符**（`NoteModule.MAX_BODY_CHARS`，P5 补）；快捷捕获/分享文本 ≤ 64k（`UrlDetector.MAX_TEXT_LENGTH`） | `CaptureLayerTest`：`超长文本被拒绝而不是截断`；`P5LayerTest`：`便签正文超过 200k 被拒绝且不落库`、`便签正文恰好到上限可以保存` | 已测 |
| 排版吃内存 | `ShiguangMarkdown` 截断到 200k 并在界面写明「内容过长，已截断预览（共 N 字）」 | 无专门用例 | **未单独测** |
| 列表全量加载 | `ItemRepository.DEFAULT_LIMIT = 300`，仓库层再夹到 1000（`ItemRepositoryImpl.clampLimit`）；`PENDING_FETCH_LIMIT = 20`；`ExportService.EXPORT_ITEM_LIMIT = 5000` 并标 `truncated` | `P5LayerTest`：`条目超过导出上限时截断并显式标记`；300/1000 夹紧无专门用例 | 部分已测 |
| 远程图片 | 快照 `<img>` 只留 URL 不下载；WebView `blockNetworkLoads = true`；Markdown 依赖树里**没有 coil**（2026-12-23 `:app:dependencies --configuration debugRuntimeClasspath` 核对，只有 `org.jetbrains:markdown`） | 依赖树输出；WebView 配置无运行期用例 | 部分已测 |
| 快照单文件 | `SnapshotStore.MAX_SNAPSHOT_BYTES = 4 MiB`，按 UTF-8 字节算 | `SnapshotStoreTest`：`超过 4 MiB 的快照被拒绝且不落盘` | 已测 |
| 资源泄漏 | `Response`/`InputStream` 都在 `.use {}` 里；WebView 在 `DisposableEffect.onDispose` 里 `stopLoading` → 从父 View 移除 → `destroy`；`AppContainer` 只持 `applicationContext`，ViewModel 不持 Context | 无运行期泄漏检测 | **未验证（无 LeakCanary）** |
| Native | **项目自己没写任何 JNI/NDK 源码**；但 APK 里有依赖带的 2 个 `.so` × 4 个 ABI：`libandroidx.graphics.path.so`、`libdatastore_shared_counter.so`（`aapt2 dump badging` 的 `native-code` 报 4 个 ABI，APK 内 `lib/` 逐个核过） | 2026-12-23 实测 | 已核对；旧口径「包里没有 native 代码」**不成立**，见 §5 |
| 调试期兜底 | [[D-005]] §7.1 写的 debug 开 `StrictMode` + LeakCanary（仅 debugImplementation）**没有实现**；实际只有 logcat + CrashLog | 无 | **未实现** |

---

## 2. 存储

| 风险 | 措施与落点 | 证据 | 状态 |
|---|---|---|---|
| 云备份带走数据 | `android:allowBackup="false"` + `fullBackupContent="false"` + `dataExtractionRules`（API 31+ 的 cloud-backup 与 device-transfer 都排除 root/file/database/sharedpref/external） | `AndroidManifest.xml`、`res/xml/data_extraction_rules.xml` | 配置已核对；未在设备上验证备份行为 |
| 导出越权 | SAF `ACTION_CREATE_DOCUMENT`（`SettingsScreen`），不申请存储权限；写入用 `"wt"` 截断，避免旧文件更长时留尾 | 合并清单无存储权限（`aapt2 dump permissions`）；`"wt"` 无专门用例 | 部分已测 |
| SQL 注入 / 通配符误用 | 全部 Room `@Query` 绑定参数；搜索 `LIKE` 的 `%`/`_`/`\` 由纯函数 `SearchPattern` 转义、SQL 负责 `ESCAPE '\'` | `P5LayerTest`：`真库搜索把百分号当字面量而不是通配符`、`真库搜索把下划线当字面量而不是单字符通配`、`反斜杠先于通配符被转义` | 已测（ESCAPE 摘掉即红） |
| 路径穿越 | 快照文件名只由通过白名单正则（36 位小写 UUID）的 `itemId` 拼，不通过就不产生任何文件 | `SnapshotStoreTest`：`非法 itemId 一律拒绝且不产生文件` | 已测 |
| 半截文件被当快照 | `.tmp` → `flush` + `fd.sync` → sha256 → `ATOMIC_MOVE`；失败删 `.tmp`；不支持原子换名才退回普通替换 | `SnapshotStoreTest`：`写入成功后只剩正式文件，没有 tmp 残留` | 已测 |
| 快照被篡改/损坏 | 读时按 `items.snapshotSha256` 校验，不符即失败并提示「可能已损坏」，不静默展示 | `SnapshotStoreTest`：`sha256 不符时读取失败` | 已测 |
| 磁盘被快照撑满 | 单文件 ≤ 4 MiB；总量配额 200 MiB（`SnapshotStore.QUOTA_BYTES`），超配额按 `capturedAt` 最旧优先删文件、**不删 DB 行** | `SnapshotStoreTest`：`超配额时按最旧优先删，最新的一份保留`、`未超配额时不删任何文件` | 已测（配额数值待用户确认，[[D-006]] Q3） |
| 删不干净 / 留孤儿 | 硬删：先删 DB 行再删文件；清空回收站：先取 id → 删行 → 删文件（快了崩溃也不会出现「行在文件没了」）；抓取期间被硬删由管线删孤儿快照 | `DataLayerTest`：`彻底删除条目会连带删掉抓取记录`；`P5LayerTest`：`清空回收站同时删行与快照文件且不动正常条目`；`FetchPipelineTest`：`抓取期间条目被删时清理孤儿快照` | 已测 |
| 崩溃日志写爆盘 | `filesDir/crash` 单文件 256 KiB（超出截断并写明原文长度）、最多 8 个，按 mtime 淘汰 | `P0SkeletonTest`：`崩溃日志目录可写且能读回`；上限无专门用例 | 部分已测 |
| 备份截断 | 导出 > 5000 条时 `truncated = true`，界面提示「已达上限，超出部分未包含」 | `P5LayerTest`：`条目超过导出上限时截断并显式标记` | 已测 |
| 日志/崩溃泄漏内容 | 错误文案不含堆栈与 URL query；崩溃文件只在私有目录；日志不写正文全文 | 代码位置：`FetchErrorCode` 注释与实现、`CrashLog.write` | 无专门用例 |

---

## 3. 读写并发

| 风险 | 措施与落点 | 证据 | 状态 |
|---|---|---|---|
| 同一条目并发写 | `ItemRepositoryImpl` / `CategoryRepositoryImpl` 各持一把 `Mutex`，所有写方法 `withLock` | 代码位置；无并发压测 | 部分已测（逻辑有，用例无） |
| 查重与插入之间的竞态 | 「先 `countByName` 再 `insert`」「先 `maxSortOrder` 再 `insert`」都在锁内 | `CategoryLayerTest`：`同名被拒`、`改名的边界` | 已测（串行场景） |
| 抓取覆盖用户编辑 | `applyCapture` 带 `expectedUpdatedAt` 条件；行数为 0 时**再查一次行还在不在**，在 → 只认领快照（`FieldsOnly`），不在 → `ItemGone` 并让调用方删快照 | `FetchPipelineTest`：`用户先改过时只认领快照不覆盖正文`、`抓取期间条目被删时清理孤儿快照` | 已测 |
| 写方法抛异常炸 UI | 仓库写方法一律返回 `Result`，受影响行数为 0 即失败；模块异常由 `CaptureService.submit` 捕获并落日志 | `CaptureLayerTest`：`被拒绝的输入返回 Failed 且不写库`；`CategoryLayerTest`：`移入不存在的条目返回失败而不是抛异常` | 已测 |
| 读取时序 | `collectAsStateWithLifecycle`；盒子计数用一次 `combine` 给出，避免中间帧 | 代码位置；无界面时序用例 | 部分已测 |
| 进程被杀遗留 `PENDING` | `tasks` outbox 持久化 PENDING 行 + WorkManager 唤醒；`Application.onCreate` 调 `IngestionRouter.reschedulePending`（上限 20 条/次） | 代码位置；无设备验证 | **未验证（无设备）** |

---

## 4. 权限与组件暴露

**合并后的清单是唯一的判据**，每次加带 Manifest 的依赖都必须重跑（`aapt2 dump permissions` + 合并清单 + badging），把结果回写 [[D-005]] §7.4，**不允许「文档一套、包里一套」**。

- 权限（release 与 debug 实测一致）：`INTERNET`（自声明）+ WorkManager 的 `WAKE_LOCK` / `ACCESS_NETWORK_STATE` / `RECEIVE_BOOT_COMPLETED` / `FOREGROUND_SERVICE` + androidx.core 的 `dev.lumen.note.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`（signature 级，收紧动态接收器）。全部 normal 级、安装即授予；**没有**存储权限、`QUERY_ALL_PACKAGES`、`POST_NOTIFICATIONS`。
- 组件（合并清单实测）：**release 9 个、debug 11 个；`exported=true` 分别 4 个与 6 个**。详表与「为什么不能摘掉 `SystemJobService`」见 [[D-005]] §7.4。debug 多出的 `PreviewActivity` / `ComponentActivity` 来自 `debugImplementation` 的 `ui-tooling`、`ui-test-manifest`，release 包已核对不含。
- 自守边界：不注册自有 `ContentProvider` / 后台 `Service`；不申请存储权限；`usesCleartextTraffic="false"` 且抓取前还会单独拦 `http://` 并给 `CLEARTEXT_BLOCKED` 文案（`PageFetcher`），不让它变成笼统的 UNKNOWN。
- 清单注释里的旧话（「除 MainActivity 外所有组件 exported=false」）已在本轮改掉，`AndroidManifest.xml` 顶部注释现在指向 [[D-005]] §7.4。

---

## 5. 本轮对照发现的三处「口径 > 实现」（已处理或已登记）

1. **便签正文 200k 上限没有落点**：[[D-005]] §7.1 写了 200k，但只有 `submitText` 的 64k 在 `UrlDetector` 里；便签编辑器的 `submitNote` 绕过了 `UrlDetector`，编辑已有便签的 `updateContent` 也不经过模块 → 几 MB 的正文能直接进库。**已修**：`NoteModule.MAX_BODY_CHARS = 200_000` 在 `create` 里 `require`；`NoteEditorViewModel` 的 `save`/`saveIfChanged` 走 `rejectIfTooLong`；两条用例 + 边界值（200k 恰好可存）。记录见 [[D-006]] K26。
2. **「不引 NDK/JNI，没有 native 代码」说得太满**：我们没写 native，但 APK 里有依赖带的 2 个 `.so`（见 §1）。**已改口径**：[[D-005]] §7.1 注明「项目无 JNI 源码；依赖带入 2 个 `.so`，4 个 ABI」。
3. **可观测性承诺（§9）只落实了一部分**：没有 `ShiguangLog` 门面、没有内存环形缓冲、没有 `diagnostics/log-YYYYMMDD.txt`；实际是 4 个 logcat tag + `capture_attempts`（本轮补了详情页「抓取记录」）+ `crash/`。**已改口径**并写进 [`docs/DEBUGGING.md`](DEBUGGING.md) §1。

**未实现、已明说的**：StrictMode / LeakCanary；每日诊断日志轮转；`QUOTA_EXCEEDED` 的产出路径（枚举在、没人落码）；WebView 性能（`blockNetworkLoads` 会拦住图片，离线快照的图片全部是破图，这是取舍）。
