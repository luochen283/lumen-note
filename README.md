# 拾光（Shiguang）

把网上随手捡到的文字和链接丢进一个地方，自动盖时间戳，之后再分类。

本地优先的 Android 收集器：便签 + 网页快照，单一入口「时光流」，盒子（分类）拖拽或列表归类，莫兰迪配色，无账号无云同步。

**当前状态：1.6.0 已出包（P0–P16 已交付）。P16 修复 = 主界面内容区右→左滑恢复「唤起文档关联选择态」（`swipeHorizontal` 单检测器双向分派；顶栏「多选」保留为第二入口）——回应 1.5.0 真机「从右往左滑 无法正常唤起文档关联」。272 用例 0 失败 / 27 套件 · lint 0 error / 4 warnings · debug + 签名 release 双包。真机有效 87 项待真机执行——开发机侧没有真机/模拟器，本轮用户反馈来自其自装的 1.5.0，修复后的 1.6.0 界面/手势行为一律标「未验证」。**

主交付物：

- `dist/shiguang-1.6.0-release.apk`——**已签名，正式包**，15,718,272 B / `97c92e6285664ef75740199a96b8b0b326f886d43e152a5278ff5331dafa617b`
- `dist/shiguang-1.6.0-debug.apk`——抓日志用，55,461,453 B / `0ffe9c9f2c4ba1f69b07977526e15eed9107efa39bc244412e66ac289d7dc1a0`
- `dist/shiguang-P16.zip`——源码 + APK + 清单（已打包、verify 通过；包 sha/字节以文件自身为准，本文件在包内，不写死）
- `dist/SHA256SUMS.txt`——14 行（1.6.0 两包 + 旧 1.5.0 及更早十二包）

> 签名 keystore 在工程外 `..\shiguang-signing\shiguang-release.jks`（口令只在同目录 `signing.properties`，**不进 git**）。证书 SHA-256 = `C5:3A:6F:D0:…:D3:26`；**换 keystore 等于换了一个应用**，0.1.0 装机用户将无法覆盖升级。
>
> 字体：P12 起打包 LXGW WenKai TC Regular（SIL OFL 1.1，13,110,528 B），release 内资源压成 `res/8G.ttf`，授权全文在 `assets/fonts/ofl-lxgw-wenkai-tc.txt`；APK 较 1.1.0 增约 8 MB。P13 未改字体。P14 起门牌主字「拾光」改用 Ma Shan Zheng 手写体（ShiguangFonts.Hand，5,857,936 B，OFL 1.1，`assets/fonts/ofl-mashanzheng.txt`）；P15 起门板四入口（时光轴/订阅/盒子/设置）也用手写体直接写门板（四块黑板全拆）。P16 未改字体/主题/数据层（schema 仍 v4）。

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
