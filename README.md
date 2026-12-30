# 拾光（Shiguang）

把网上随手捡到的文字和链接丢进一个地方，自动盖时间戳，之后再分类。

本地优先的 Android 收集器：便签 + 网页快照，单一入口「时光流」，盒子（分类）拖拽或列表归类，莫兰迪配色，无账号无云同步。

**当前状态：2.0.0 已构建出包（P17；已提交 d8ec787、未真机验证）。** 内容：B1 备份 v2（schema 2 + counts + sha256）与四阶段导入（`import_jobs` / `import_batches`）、B2 限额可配（单张 1–64 MB / 总量 16–4096 MB / quota≥max×4）、B3 鸟首屏 20–40s + 间隔 90–240s、B4 `Task` 统一 outbox 管线（`core/task/`，删旧 `FetchQueue` / `FetchSnapshotWorker` / `FeedRefreshWorker`）、F1 门板台阶、F2 爬山虎内收、F3 多选并入「拾光」二字、F4 兔子卡住姿态（12-29 已删，改多选删除）、F5 鸟翅膀两帧、F6 回收站与角标/藤蔓同源、F7 插画化 76dp 顶栏（`SpecimenJarArt` + `IllustratedTopBar`）。版本 **2.0.0 / versionCode 9**，Room schema 升到 **v5**（`MIGRATION_4_5`）。单测 **332 用例 / 33 套件 / 0 失败**，`lintDebug` 0 error / 5 warnings。**12-28 追改**：F1 门板底部 v18、F4 兔子 v5（128° 弓形，头在树洞里脚在外）、设置配额点行弹框、回收站隔离（docs/04 §22.4–22.5）。**12-29 三改**：删掉兔子拖出删除动画、改标准单选 / 多选删除（docs/04 §22.6）。真机有效项按 `docs/DEVICE_TEST.md` 为 96 项（1–20、24–30、32–100；2.0 新增 92–100，含 v4→v5 迁移）——开发机侧没有真机/模拟器，2.0 的界面/手势/迁移一律标「未验证」。

主交付物（2.0.0）：

- `dist/shiguang-2.0.0-release.apk`——**已签名，正式包**，15,882,108 B / `6edff56f2253066beb4a45348a1e21efddb0fcc0a5b44e0f42bbd95db7462b4f`
- `dist/shiguang-2.0.0-debug.apk`——抓日志用，56,541,021 B / `1f23a8727a08f2abba5966f77a6b6ecc8c43b8034dee0bc0bea147f2fbfc9a87`
- `dist/shiguang-P17.zip`——源码 + APK + 清单（已打包、verify 通过；包 sha/字节以文件自身为准，本文件在包内，不写死）
- `dist/SHA256SUMS.txt`——16 行（2.0.0 两包 + 1.6.0 两包 + 旧 1.5.0 及更早十二包）
- 旧 `dist/shiguang-1.6.0-release.apk` / `dist/shiguang-1.6.0-debug.apk`（15,718,272 B / 55,461,453 B）仍在，作上一版留存。

> 签名 keystore 在工程外 `..\shiguang-signing\shiguang-release.jks`（口令只在同目录 `signing.properties`，**不进 git**）。证书 SHA-256 = `C5:3A:6F:D0:…:D3:26`；**换 keystore 等于换了一个应用**，0.1.0 装机用户将无法覆盖升级。
>
> 字体：P12 起打包 LXGW WenKai TC Regular（SIL OFL 1.1，13,110,528 B），release 内资源压成 `res/8G.ttf`，授权全文在 `assets/fonts/ofl-lxgw-wenkai-tc.txt`；APK 较 1.1.0 增约 8 MB。P13 未改字体。P14 起门牌主字「拾光」改用 Ma Shan Zheng 手写体（ShiguangFonts.Hand，5,857,936 B，OFL 1.1，`assets/fonts/ofl-mashanzheng.txt`）；P15 起门板四入口（时光轴/订阅/盒子/设置）也用手写体直接写门板（四块黑板全拆）。P16 未改字体/主题/数据层。**2.0.0（P17）**：Room schema 升到 **v5**（`MIGRATION_4_5`：`import_jobs` / `import_batches` / `tasks`），字体未改。

## 从哪里读起

| 想知道 | 读 |
|---|---|
| 现在做到哪、下一步做什么 | [`docs/00-断点与续作入口.md`](docs/00-断点与续作入口.md) |
| 全部文档的登记表与阅读路线 | [`docs/DOCS-INDEX.md`](docs/DOCS-INDEX.md) |
| 设计口径（唯一权威） | [`docs/04-设计口径.md`](docs/04-设计口径.md) |
| 环境、依赖版本、坑 | [`docs/03-环境事实与可达性证据.md`](docs/03-环境事实与可达性证据.md) |
| 否决过哪些方案、为什么 | [`docs/05-坑与待决事项.md`](docs/05-坑与待决事项.md) |
| 抓取失败怎么排查 | [`docs/DEBUGGING.md`](docs/DEBUGGING.md) |
| 真机怎么验收 | [`docs/DEVICE_TEST.md`](docs/DEVICE_TEST.md) |
| 怎么加一种新内容类型 | [`docs/EXTENDING.md`](docs/EXTENDING.md) |
| 安全口径落在哪、哪些没验 | [`docs/SAFETY.md`](docs/SAFETY.md) |

## 文档制度

`meta/catalog.json` 是文档的唯一事实源，`docs/DOCS-INDEX.md` 由它渲染，**禁止手改**。

```bash
python meta/tools/index_docs.py           # 校验：0 = 目录与磁盘一致
python meta/tools/index_docs.py --all     # 刷新指纹并重渲染索引
python meta/tools/add_entry.py list       # 看全部条目
```

规则见 [`docs/01-文档管理制度.md`](docs/01-文档管理制度.md)。
