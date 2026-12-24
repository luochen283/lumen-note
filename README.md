# 拾光（Shiguang）

把网上随手捡到的文字和链接丢进一个地方，自动盖时间戳，之后再分类。

本地优先的 Android 收集器：便签 + 网页快照，单一入口「时光流」，盒子（分类）拖拽或列表归类，莫兰迪配色，无账号无云同步。

**当前状态：1.1.0 已出包（P0–P11 已交付）。P11 = 缓冲区（划词菜单 / 剪贴板，注册制只收 Text / web）、左→右返回手势、拖出删除兔子、组锚点与爬山虎、门 / 黑板 / 纸面颗粒 / 字号、Jina Reader 回退本地 + Markdown 快照、草稿。247 用例 0 失败 · lint 0 error / 4 warnings · debug + 签名 release 双包。真机有效 60 项待有设备时执行——没有真机/模拟器，界面行为一律标「未验证」。**

主交付物：

- `dist/shiguang-1.1.0-release.apk`——**已签名，正式包**，4,307,573 B / `48a7f0ef1d68eccebcf0c465ed1249ac5d39ab356c8dfbde1c28e45c7787c9f4`
- `dist/shiguang-1.1.0-debug.apk`——抓日志用，44,345,441 B / `fd8248029889f51dc4243e3ce012cdc6f324b34fb0fa00de3dcdfc9d2a2e3d5c`
- `dist/shiguang-P11.zip`——源码 + APK + 清单，字节可复现

> 签名 keystore 在工程外 `..\shiguang-signing\shiguang-release.jks`（口令只在同目录 `signing.properties`，**不进 git**）。证书 SHA-256 = `C5:3A:6F:D0:…:D3:26`；**换 keystore 等于换了一个应用**，0.1.0 装机用户将无法覆盖升级。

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
