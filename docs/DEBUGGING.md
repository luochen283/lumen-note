# 排查手册（DEBUGGING）

> 回答四件事：这条记录卡在哪、错误码是什么意思、怎么把库拉下来看、哪些「证据」其实不算证据。
> [[D-005]] §9 是可观测性的**口径**；这一页写的是**实际落地的样子**，两者对不上的地方在 §1 末尾逐条列出。

---

## 1. 现在到底有哪些观测手段

| 手段 | 落在哪 | 怎么用 | 能回答什么 |
|---|---|---|---|
| logcat | tag 四个：`Shiguang`（启动/补排/剪贴板进缓冲区结果/划词与分享入库结果）· `Shiguang/Capture`（提交/入队失败）· `Shiguang/Net`（Worker、重试、Worker 异常）· `Shiguang/Crash`（崩溃落盘） | `adb logcat -s Shiguang Shiguang/Capture Shiguang/Net Shiguang/Crash` | 这一次请求失败了没有、Worker 有没有跑、重试到第几次、缓冲区拿到了什么结果（只记结果不记原文） |
| `capture_attempts` 表 | 每次抓取每个阶段一行；**详情页「抓取记录」区块**（P5 补）直接读它 | 详情页往下滑：标题下是「追踪 id：xxxxxxxx」，下面是阶段行（新的在前） | 卡在哪个阶段、HTTP 几、多少字节、耗时、降级写还是失败 |
| 崩溃文件 | `filesDir/crash/crash-<yyyyMMdd-HHmmss>-<Exception>.txt` | 设置 → 诊断（显示最近一次的前 2000 字）；或 adb 拉 `files/crash` | 上次闪退的死因（logcat 缓冲区会滚，这个不会） |
| 导出 JSON | 设置 → 导出（SAF） | 每个 `items[].traceId` 都在 | 离线查 traceId、核对条目是否真的进库 |
| adb 拉库 | `databases/shiguang.db`（+ `-wal`/`-shm`） | 见 §4，**只有 debug 包能用 `run-as`** | 任意 SQL：按 traceId 查 attempt、按 title 查条目 |

**上限（决定「看不到」时先排除什么）**：崩溃文件最多 8 个、单文件 256 KiB（超出截断，截断会写明原文长度）；logcat 会滚动；详情页只显示该条目的 attempt，不显示全库。

**口径修正（写代码时没做，别去找）**：[[D-005]] §9 原稿写的是 `ShiguangLog` 日志门面 + 内存环形缓冲（≤200 条）+ 落盘 `diagnostics/log-YYYYMMDD.txt`，tag 形如 `Shiguang.<Area>`。**实际没有这个门面**：用的是 `android.util.Log`，tag 分隔符是 `/` 不是 `.`，没有每日文本日志，崩溃在 `crash/` 不在 `diagnostics/`，也没有「设置→诊断日志」的实时环形列表（诊断区只有最近一次崩溃）。要补的话按 [[D-005]] §9 落地并回来改这一节。

---

## 2. 从 traceId 到「卡在哪」

**traceId = 8 位小写十六进制**（`Ids.newTraceId()`，`SecureRandom`）。在 `CaptureService.submit` 生成，写进 `items.traceId`，之后每条 `capture_attempts.traceId` 都用同一个。

> 一个 traceId 对应的是一条**条目**的抓取生涯，不是一次 Worker 运行：详情页点「重试」时沿用 `item.traceId`；要分清是哪一次运行，看 attempt 行的 `startedAt`（新的在前）。链接重复（`Duplicate`）不新建也不覆盖 traceId。

三处能找到它：① 详情页「抓取记录」标题下的「追踪 id」；② logcat 的 `trace=xxxxxxxx`；③ 导出 JSON。

**阶段怎么读**（`AttemptStage` / `AttemptStatus`）：

| 阶段 | 什么时候出现 | 正常形态 |
|---|---|---|
| `ENQUEUED` | 链接写完、`IngestionRouter.enqueueWeb` 写一行（同时落一条 `tasks` 行） | `OK` |
| `FETCH_START` | **只有取页失败**才出现（带错误码与耗时） | `FAILED` |
| `FETCH_HTTP` | 取页成功，或 1.1.0 的 Jina 失败回落 | `OK`：Jina 路径（message `Jina · HTTP n`）或本地路径（`HTTP n`，有 Jina 时带 `· 本地`）；`DEGRADED`：Jina 失败后回落（message 含 Jina 错误码/HTTP，然后**还会有下一条 FETCH_HTTP/OK**） |
| `EXTRACT` | 抽取结束 | `OK`，或 `DEGRADED`（readability 抽不出正文、降级成 `body.text()`），或 `FAILED` |
| `SNAPSHOT` | 快照写盘 | `OK`（message 是 `sha256 <前 12 位>`），或 `FAILED` |
| `SAVE` | 回写 DB | `OK`、`DEGRADED`（抓取期间用户改过条目，只认领快照不覆盖标题/正文）、`FAILED`（条目已被删） |

**成功的一次**（无 Jina 或 Jina 第一次就成功）是 `ENQUEUED → FETCH_HTTP/OK → EXTRACT → SNAPSHOT → SAVE` 五行，**没有 `FETCH_START`**——这不是漏记，是口径（同一 stage 出现两行会让「走到哪一步」要靠数行数）。**Jina 失败回落时**多一条 `FETCH_HTTP/DEGRADED`（Jina 错误码/HTTP），随后才是本地 `FETCH_HTTP/OK`：看到同 stage 两行时先辨认 `DEGRADED` 这条，这是回退链的正常形态。失败时最后一行就是失败点。

**排查顺序**（按记录为空/不全时依次问）：

1. **连 `ENQUEUED` 都没有** → 入队失败：看 `Shiguang/Capture` 的「入队抓取失败 trace=…」；或条目是 `Duplicate` 走的是返回原条目（不新建、不重抓）。此时 UI 仍显示「待抓取」是抓取失败被吞了（`onLinkSaved` 的失败不影响已保存）。
2. **只有 `ENQUEUED`** → Worker 没跑或没轮到：约束是 `NetworkType.CONNECTED`；冷启动时 `Shiguang` 会打「补排待抓取 N 条」（`IngestionRouter.reschedulePending`，上限 20 条/次）；`adb shell dumpsys jobscheduler | findstr dev.lumen.note` 看有没有排上；另可看 `tasks` 表该行是否仍 `PENDING`。
3. **有 `FETCH_START/FAILED`** → 按 §3 查错误码。
4. **有 `EXTRACT/FAILED`** → message 里是异常类名或「正文为空」，对应 `EXTRACT_FAILED` / `EMPTY_DOCUMENT`。
5. **有 `SNAPSHOT/FAILED`** → `TOO_LARGE`（快照 > 4 MiB）或 `DISK_FULL`（写盘异常）。
6. **有 `SAVE/DEGRADED`** → 用户先改过，正文没被覆盖，快照认领了。
7. **`SAVE/FAILED`「条目已被删除，快照已清理」** → 抓取期间条目被硬删（`ItemGone`），正常路径，不是 bug。
8. **详情页有「查看快照」但点开说「快照文件已被清理」** → 配额 LRU 删了文件、DB 行还在（`prune` 只删文件）。可回详情页「重试」重抓；**不会**有 attempt 行记录这次清理。

---

## 3. 错误码表

`FetchErrorCode`（`core/web/FetchErrorCode.kt`）。`name` 直接落 `items.errorCode` 与 attempt 的 message，**不要改名**（历史库里会出现两套码）；加码只能往后加。`userMessage` 是不暴露堆栈与 URL query 的一句话。

| 错误码 | 用户看到的话 | 出现在 | 自动重试 | 先查什么 |
|---|---|---|---|---|
| `BAD_SCHEME` | 只支持 http / https 链接 | `FETCH_START/FAILED` | 否 | 输入是不是 `ftp:`、`file:` 等 |
| `CLEARTEXT_BLOCKED` | 这个链接是 http 明文，暂不支持；可以换成 https 再存 | `FETCH_START/FAILED` | 否 | 换 https；`usesCleartextTraffic=false` 是刻意的 |
| `INVALID_URL` | 这个链接的格式不对 | `FETCH_START/FAILED`；**URL 为空时不写 attempt**（`runFor` 提前返回） | 否 | URL 是否编码非法、端口非法 |
| `TIMEOUT` | 打开这个页面超时了 | `FETCH_START/FAILED` | 是（30s 起指数退避，总 3 次） | 网络/代理；message 里是 `SocketTimeoutException` 等 |
| `TOO_MANY_REDIRECTS` | 这个链接跳转太多次，停不下来 | `FETCH_START/FAILED` | 否 | 超过 5 跳被拦截器掐断 |
| `TOO_LARGE` | 页面太大了，超过了 4 MB | `FETCH_START/FAILED`（响应体 > 4 MiB）或 `SNAPSHOT/FAILED`（快照 > 4 MiB） | 否 | 看 stage 区分是哪一种 |
| `UNSUPPORTED_TYPE` | 这个地址不是网页（不是 HTML） | `FETCH_START/FAILED` | 否 | 响应头 Content-Type；缺省头是被放行的；**P8 起 `text/xml` / `*+xml` 已放行**（§13.2） |
| `HTTP_ERROR` | 网站返回了一个错误 | `FETCH_START/FAILED`（带 `httpStatus`） | **仅 5xx** | 4xx 多半是链接失效/反爬 |
| `EMPTY_DOCUMENT` | 页面是空的，没取到内容 | `FETCH_START/FAILED`（响应体空/无 body）或 `EXTRACT/FAILED`（正文空） | 否 | 是不是 JS 渲染页 |
| `EXTRACT_FAILED` | 取到了页面，但读不出正文 | `EXTRACT/FAILED` | 否 | message 是抽取库的异常类名 |
| `DISK_FULL` | 手机存储空间不够了 | `SNAPSHOT/FAILED` | 否 | 磁盘真的满了；字节数 ≤ 4 MiB 却写失败 |
| `QUOTA_EXCEEDED` | 快照占用的空间到上限了 | **没有写入路径** | 否 | 只定义了枚举，代码里没人产出它；超配额时 `prune` 静默删旧文件。要启用得先写产出点 |
| `UNKNOWN` | 抓取失败了，具体原因见诊断日志 | `FETCH_START/FAILED` | 是 | message 里是异常类名 + 详情 |
| `HTTP_FORBIDDEN` | 网站拒绝了这个请求：可能要登录，或者被它的反爬拦了 | `FETCH_START/FAILED`（401/403/429） | 否 | 被反爬 / 要登录 / 短时间请求太多；UA 已改桌面 Chrome UA（P6） |
| `TLS_ERROR` | 和网站的安全连接没建立起来；如果开着代理或抓包工具的 HTTPS 解密，先关掉再试 | `FETCH_START/FAILED` | 否 | message 是 `SSLException` 家族；最常见是代理的 HTTPS 解密、抓包工具、公司网关自签证书 |
| `PROXY_ERROR` | 代理没能把这次请求送出去；检查代理规则，或者换个节点 | `FETCH_START/FAILED` | 是 | 本次请求**走了代理**（`NetFailures.usesProxy`）：规则拦域名、端口没人听、节点挂了 |
| `NETWORK_UNAVAILABLE` | 现在连不上网；检查一下网络或代理是不是正常 | `FETCH_START/FAILED` | 是 | 直连也连不上（没网、飞行模式、DNS）；Clash 的 tun 模式也算这类 |

**P6 追加的四个码怎么归类**：`NetFailures.classify(error, usingProxy)` 把 `IOException` 分成 §3 的后四条（判断顺序：SSL → SocketTimeout → UnknownHost/Connect → NoRoute → 其余 `UNKNOWN`）。`usingProxy` 来自 `NetFailures.usesProxy(client.proxy, client.proxySelector, url)`——只看 `client.proxy` 会漏掉系统代理（`ProxySelector`）。同一个 `ConnectException`，走了代理是 `PROXY_ERROR`，直连是 `NETWORK_UNAVAILABLE`。**UA**：`PageFetcher.USER_AGENT` 已是桌面 Chrome UA（P6 改，不再有 `Shiguang` 字样）。

`Readability` 的降级不算失败：`EXTRACT/DEGRADED`，正文来自 `document.body().text()`，值得留意但条目可用。`SAVE/DEGRADED` 也不算失败（用户改动优先）。

**重试判定在 `FetchRetry`**：`attemptsSoFar + 1 >= MAX_ATTEMPTS`（3）→ GiveUp；否则看 `Outcome.Failed.retryable`（`TIMEOUT`/`UNKNOWN`/`PROXY_ERROR`/`NETWORK_UNAVAILABLE` 恒真、`HTTP_ERROR` 仅在 5xx）。WorkManager **没有**内建次数上限（[[D-006]] K19），这条判定不能删。

---

## 4. 把库拉下来看（仅 debug 包）

debug 包 `android:debuggable=true`，可用 `run-as`；**release 包不可调试**（即使已签名），`run-as` 会拒，只能看导出 JSON 与 logcat。

```powershell
$pkg = "dev.lumen.note"
adb exec-out run-as $pkg cat databases/shiguang.db     > shiguang.db
adb exec-out run-as $pkg cat databases/shiguang.db-wal > shiguang.db-wal
adb exec-out run-as $pkg cat databases/shiguang.db-shm > shiguang.db-shm
adb exec-out run-as $pkg ls -l files/snapshots
adb exec-out run-as $pkg ls -l files/crash
```

**`-wal` 一定要一起拷**：库是 WAL 模式，最近写入可能只在 WAL 里，只拷主库会看到旧数据。拷完用 Python 查（列名是实体里的大小写混合名，`capture_attempts` 的 `message` / `httpStatus` / `bytes` 可直接按名取）：

```python
import sqlite3
con = sqlite3.connect("shiguang.db")
for row in con.execute(
    "SELECT id, stage, status, message, httpStatus, bytes, startedAt, durationMs "
    "FROM capture_attempts WHERE traceId = ? ORDER BY startedAt", ("abcd1234",)
):
    print(row)
```

---

## 5. 常见现象 → 定位路径

| 现象 | 先看 | 判据 |
|---|---|---|
| 列表一直是「待抓取」 | attempts 有几行 | 没有 `ENQUEUED` = 入队失败；只有 `ENQUEUED` = Worker 没跑（网络约束/调度）；有 `FETCH_*` = 看错误码 |
| 详情页「这条没抓下来」 | 错误码 + attempts 最后一行 | `errorCode` 与 `attempts` 最后一行 code 应一致；不一致说明有更晚的写入，查是谁写的 |
| 导出「成功」但条数少了 | 导出提示文案 | 达上限（5000 条）时提示写明「已达上限，超出部分未包含」并标 `truncated`；没有这句才是问题 |
| 点快照说「校验没通过」 | 文件是否被外部改过 | `SnapshotStore.read` 用 `snapshotSha256` 比对，不符即失败；重抓可重建 |
| 导出文件解析不了 | 写入方式 | 用的是 `"wt"` 截断写；旧文件更长时不会留尾（否则就是这里退化了） |
| 应用装不上 | 装的是哪个包、签名对不对 | `INSTALL_PARSE_FAILED_NO_CERTIFICATES` = 拿了未签名的 release 包（0.1.0 时代）；`INSTALL_FAILED_UPDATE_INCOMPATIBLE` = debug 与 release 签名不同，先 `adb uninstall dev.lumen.note`（清数据）。1.3.0 验机装 `dist/shiguang-1.3.0-release.apk`（已签名），要日志装 `dist/shiguang-1.3.0-debug.apk`；1.0.0/1.1.0/1.2.0 release → 1.3.0 release 同签名可覆盖装（1.0.0→1.1.0/1.2.0/1.3.0 走 v3→v4） |
| 便签没保存 | 草稿表与进程退出方式 | **1.1.0 起有草稿层**：`note_drafts` 每键入一次写一行；重开编辑器会提示「已恢复上次没写完的草稿」。若仍丢：看是否在「最后一次写盘之前」被杀（如实接受的边界，[[D-005]] §16.6）；正式保存后检查对应 `note_drafts` 行是否删除 |
| 标题/正文没被抓取覆盖 | attempts 有没有 `SAVE/DEGRADED` | 有 = 抓取期间用户改过，这是保护不是失败 |
| 输入含链接却只有一条 | `items.kind` / `Result.noteId` | P7 起应是**两条**（文字便签 + URL 条目，§12.2）；只有一条 = 走回旧 `AsLink` 了 |
| 页面不大却报 `TOO_LARGE` | 设置 → 存储「单快照上限」 | `SnapshotLimits.maxBytes` 被改小（默认 4 MiB）；`SnapshotStore.write(maxBytes)` 与 `FetchPipeline` 的判据都读它 |
| 回收站条目自己少了 | logcat 搜「回收站自动清理」 | P7 的 30 天自动清理（`autoPurgeRecycleBin`，`deletedAt < now-30d`，启动扫一次）——不是丢数据 |
| 订阅地址被当成网页（旧） | ~~`items.kind` 应是 `RSS`~~ | **P9 已改**：信源不进 `items`，看「订阅」页的 `feed_sources`（§14.1）；时光流没有这条是正常的 |
| 订阅 XML 地址报「这个地址不是网页（不是 HTML）」 | 响应头 Content-Type 是不是 `text/xml` | P8 已修：`PageFetcher.isXml` 放行 `text/xml` / `*+xml`，XML 用 `Parser.xmlParser()`（§13.2）——订阅刷新走的还是同一条 `PageFetcher`（§14.1） |
| 返回后**第二次**点左上角铃铛直接白屏 | NavHost 转场是否 None、onBack 有没有 `popBackIfOn` | P8 已修：默认转场里上一屏「返回」与铃铛同位置重叠 → 二次 pop → 回退栈空（§13.3）；`P8UiTest` 钉住 |
| 返回时光流时玻璃门菜单自己开着半屏 | 抽屉 close 是否等完才导航 | P8：`scope.launch { drawerState.close(); onOpenAxis() }`；`P8UiTest` 断言返回后抽屉关着（§13.3） |
| 订阅页没有新信源 / 信源一直 PENDING 或 FAILED | `feed_sources.lastState` / `lastError`，logcat `Shiguang/Net` | 订阅刷新**不写 `capture_attempts`**（它的 itemId FK 到 items，信源不是 items 行，K52）→ 只能看 `feed_sources.lastState/lastError`；2.0 起统一走 `IngestionRouter.enqueueFeed`（`tasks` 行 kind=FETCH、contentType=rss.feed）→ `TaskWorker`（唯一名 `task-fetch`、CONNECTED、退避 30s×2^(n−1)、3 次后 DEAD） |
| 订阅的「最新」不是最新那条 | `feed_entries.position` | `position` 0 = 最新，每次刷新重排（K48）；`digestFeed` 按 position 不看 pubDate |
| 在盒子里新建的便签跑到「未归类」 | `TimelineViewModel.captureTargetFor(filter)` → `destination` → `CaptureService.categoryIdOf` | P9 修：Box→`CaptureTarget(filter.id)`，Uncategorized→显式 `CaptureTarget(null)`，All→null（走 `defaultCategoryId`）；查 `CaptureLayerTest`/`P9LayerTest.captureTargetFor` |
| 拆分后没有藤蔓 / 「关联 N 篇」不出现 / 锚点不重 | `item_group_members` 有人吗；`TimelineUiState.linkCounts` 是否 combine 进来；`item_group_anchors` 有没有行 | **P10 起是组不是边**：自动 `CaptureService.submitSplit` → `groups.join([noteId, linkId])`；手动从顶栏「多选」选条目 → `joinItems`；角标 = 组内人数 − 1（对称）；**1.1.0 锚点**在 `item_group_anchors`，`join` 取选定顺序第一篇，`leave` 顺位；`TimelineUiState.groupVines` 是否带出看 `observeGroupMap`（[[D-005]] §16.4） |
| 选了三条关联，第三次提示「已在同一组」 | 是不是 `added=0 && merged=0` | 这是**正常幂等**，不是失败：三条已经同组，`join` 没有可加可并的人。用户担心的「a-b、b-c、再 c-a 成环」在组模型下不存在（K53） |
| 详情页点「关联文档」跳走后，返回一次就回到列表（不是退回上一篇） | `ShiguangNavHost.onOpenRelated` 的 `popUpTo` | P10 有意为之：`popUpTo(Routes.DETAIL){inclusive=true}` **替换**当前详情页，详情栈恒 1 层（[[D-005]] §15.5）；想线性回退是旧行为，已否决 |
| 装 1.1.0/1.2.0/1.3.0 后旧数据丢了 | 是不是 `adb uninstall` 过、签名是否一致 | `INSTALL_FAILED_UPDATE_INCOMPATIBLE` 只能靠卸载绕过，**卸载会清数据**。v3→v4（`MIGRATION_3_4`）可在真机用「先 1.0.0 release 再 `adb install -r` 1.1.0/1.2.0/1.3.0 release」验证（[[D-008]] 第 64 项，**未执行**）；v2→v3 仍只有 Robolectric 证据（K57）。**1.2.0/1.3.0 的 Room schema 仍 v4，没有新迁移**；1.1.0/1.2.0→1.3.0 不应丢数据 |
| 详情/列表出现「读取快照失败」或校验不符 | `items.snapshotFile` 后缀、文件是否存在 | 1.1.0 网页新快照是 `.md`；`SnapshotScreen` 按 `snapshotFile` 传 `fileName`。没传文件名的调用会按 `.md` 优先、`.html` 兜底（K56）。旧 `.html` 仍由 WebView 渲染 |
| 网页抓取卡很久后才有结果 / 记了一条 `FETCH_HTTP DEGRADED` | Jina 是否可达（`r.jina.ai`）、网络/代理 | 1.1.0 默认先 Jina；失败会记 `DEGRADED` 再走本地（K/§16.7）。这是回退链不是失败；8s 连接超时是设计的上限，无 key/无开关是目前限制 |
| 复制了文字但缓冲区没东西 | 是否「回到应用」时有焦点；是否被敏感判定拦下 | Android 10+ 只在有焦点时能读，读一次 `ADDED/DUPLICATE/SENSITIVE/UNSUPPORTED/EMPTY` 记在 `Shiguang` logcat；**不读原文**。`buffer_entries` 表与 `countByDigest` 可核对。Android 12+ 的系统提示不是我们的弹窗 |
| 缓冲区点「存下」没成为条目 | 查 `CaptureCaller.BUFFER` 的结果与当前筛选盒子 | `TimelineViewModel.promoteBuffer` 走 `CaptureService.submitText(..., BUFFER)`，目标取 `captureTargetFor(filter.value)`；成功后才 `markPromoted`。导出 JSON 里**不会有** buffer/draft 表（这是口径，不是漏导） |
| 深色顶栏还是一只鸟 / 没有灯 | `DoorbellBar` 的 dark 判据是 `background.luminance() < 0.5` | 不是 `isSystemInDarkTheme()`：设置里显式 ThemeMode.DARK 才改 background；`stateDescription` 深色「深色·灯」/ 浅色「浅色·铃」 |
| 抽屉（玻璃门）关不掉 / 系统返回键退不出主页面 | `GLASS_DOOR_SCRIM_TAG` 遮罩是否存在；`drawerState.isOpen/targetValue`；`BackHandler(drawerOpenOrOpening)`；`swipeLeftTo` 是否挂在 `ModalDrawerSheet` | **P12 修**：`gesturesEnabled=false` 同时关掉库 Scrim 点击与 Escape（K62）；要显式遮罩 + 右→左滑 + 抽屉 `BackHandler`；回主页面先看抽屉是否被 `rememberDrawerState` 恢复成 Open（进时光流时已收回 Closed） |
| 二级页系统返回卡死 / 白屏 | `ShiguangNavHost` 是否给该目的地挂 `NavBackHandler`；`popBackFromSecondary` 是否在 TIMELINE 上不 pop；编辑器是否先 `saveIfChanged` | **P12**：NavHost 自带返回只在栈 >1 时处理（K63）；9 个二级目的地统一 `BackHandler`；不靠 route 参数化字面相等；测试用 `LocalActivity.current as ComponentActivity` 调 `onBackPressedDispatcher` |
| 标题/门牌还是无衬线或方框 | 打包字体是否进包：debug `res/font/lxgw_wenkai_tc_regular.ttf`、release `res/8G.ttf`；`ShiguangFonts.Display` 与 Theme 9 个 style；`R.font` 引用 | **P12 打包 LXGW WenKai TC Regular**（K64）；若 release 里找不到 `res/8G.ttf` = 没打包/被资源 shrink 或又被改名；单 Regular 必须 Normal，别请求 Bold；正文仍 Sans 是口径 |
| 门牌「拾光」被状态栏/刘海挡住 | `GlassDoorMenu` 是否 `statusBarsPadding()` + 16dp 顶距；门内是否可滚 | **P12 修**（K66）；系统字号放大是否裁切见真机第 69 项 |
| 深色壁灯还在晃 | `DoorbellBar` 的 shake 是否只在 dark=false 触发；sway/rotate 是否已删 | **P12**：灯只保留 `Motion.lampGlow` 3.8s 呼吸（用户反馈④）；还在晃可能是装了旧包（1.1.0）或 dark 判据错 |
| 兔子直接跳进树桩 / 时长还是 0.76s | `Motion.RabitMood` 与 `RABIT_TOTAL_MS`（1640）；`DeleteRabitOverlay` 是否按总时长循环；`RABIT_LEAP_MS` 是否只是别名 | **P12 三阶段**（K67）：RUN 620 → STUCK 600 → ENTER 420，先兔后桩遮挡前半；旧包/旧测试是 760ms 抛物线 |
| 列表滚动掉帧 / 档 3 卡顿 | 档 3 每卡约 27 片多层叶（K68）；`ItemRow` 覆盖层；`VineArt` 叶数/细脉 | 先减叶/细脉，别删语义与 testTag；真机第 71 项未验 |
| 屏幕半边阴阳屏 / 系统栏图标跟系统 | `MainActivity` 的 `lastThemeMode`、`Theme.kt` 的 `resolveDarkTheme`、`WindowThemeSync`；`themes.xml` 的 `windowBackground`；`enableEdgeToEdge` 按系统 | **P13 修可解释路径**（K70）：显式主题与系统相反时窗口底色/系统栏图标要按应用深浅；冷启动 starting window 仍浅色（已知限界）。**半边阴阳屏没有真机复现、未定位**，别写「已修好」；真机第 79 项 |
| 滚动/拖动卡顿，或怀疑「藤蔓在后台持续判定」 | `TimelineViewModel` 是否有 delay/timer；全 app 是否有 `PeriodicWorkRequest`/`AlarmManager`/`postDelayed`；`PaperGrain` 是否仍用 `drawWithCache`；门是否仍每次重组重烘 | **P13**：无后台轮询；`connectedToNextIds` 只在 UI 侧纯函数计算（`remember`）；`PaperGrain` 改 `Modifier.Node` + `ColorFilter`；门 `DoorInk` + `remember(ink)`/`key(dark)`；仍无 profiler/真机帧率证据（K69） |
| 乌鸦看不到 / 看起来像蓝色小鸟；访客太少 | `BirdVisit.PERIOD_MS` 是否 180000；`VISIT_BIRD_WIDTH_DP` 是否 30dp；贴图源是否 96×48；`CrowSprite` 是否重画 | **P13**：周期 5→3 分钟、显示 20→30dp、乌鸦重画；无 z-order 真 bug；「无乌鸦」主因是推断（旧贴图小 + 板岩蓝像蓝鸣禽），不是真机确认（K74） |
| 夜灯光晕被裁成方形 / 门牌太长 / 把手成黄条 / 门铃穿模 / 藤叶浮动 | `DoorArt` 的 haloLimit、`DoorPlaque` 高度、把手 `coerceIn(14dp,20dp)`/`≤58dp`、`drawHangingBell` 的舌/唇沿顺序、`VineArt` 叶柄连接 | **P13**：halo 限 64×52 画布；门牌 min 56dp、16/10sp、去吊绳挂钉；把手盾形背板；铃舌藏口/坠球过唇沿/唇沿最后画；藤叶经叶柄→短枝→主藤（K71/K72/K75）；观感待真机 |
| 兔子/树桩在屏幕边缘被裁 | `DeleteRabitOverlay.deleteStumpCenter` 的安全常量（侧 44/顶 62/底 24dp）与 `WindowInsets.safeDrawing`；STUCK 翻转是否 `cubicInOut` | **P13**（K73）：旧 clamp 只算 `stumpW/2+4dp`；窄屏退回可见区中心；真实刘海/手势条未验（第 77 项） |

---

## 6. 证据口径（别把假绿当验证）

- 测试证据必须是 `:app:testDebugUnitTest --rerun --no-build-cache`，且核对 XML 里的 `timestamp`（不是文件 mtime）；`BUILD SUCCESSFUL` 本身不算（[[D-006]] K17）。
- 改了断言才变绿的，必须做一次变异检验（把防线短路 → 该用例变红 → 恢复）。没有反例的「通过」记为未验证。
- 改了抑制/配置类文件（如 `lint.xml`），必须看到数字变化才算生效（[[D-006]] K24）。
- lint 的 4 条 warning 是依赖有新版本，不是「可升级」的许可（[[D-004]] §5 的版本组合是唯一验证过能出包的）。

---

## 7. 停止条件

1. **矛盾时以 DB 为准**：`capture_attempts` 是落盘的，logcat 会被滚掉。
2. **先复现再修**：没有复现路径就没有修复验证；修完必须留下「修前红、修后绿」的用例。
3. **一次只改一处**：尤其是依赖版本与安全相关配置，一起改会让失败原因分不清（[[D-003]]）。
4. 查到这里手册给不出下一步时，先把现象、traceId、attempts 三行追加进 [[D-006]] 的追踪路径（T 节），再继续。
