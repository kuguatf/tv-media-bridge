# 电视端媒体桥

跑在 Android TV 盒子上的常驻服务 App：把网盘挂成 **WebDAV**，把多个 m3u 订阅聚合成**一条播放清单**，供电视上其它播放器 App（Kodi、VLC、影视仓等）直接消费。App 本身不播放。

一个端口，四个前缀：

| 路径 | 用途 |
|---|---|
| `/` | 状态页（服务是否在跑、地址、二维码） |
| `/admin` | 管理页（手机/电脑浏览器，唯一配置入口） |
| `/dav/**` | 只读 WebDAV，`/dav/<挂载点>/...` |
| `/playlist/all.m3u` | 聚合清单 |

- `minSdk 26` / `targetSdk 34`，Kotlin + Coroutines + kotlinx.serialization + NanoHTTPD，`foregroundServiceType="specialUse"`
- 网盘：通用 WebDAV + 夸克（浏览器 Cookie）

## 文档

- [`docs/spec.md`](docs/spec.md) — 规格（问题、方案、用户故事、实现与测试决定）
- [`docs/design.md`](docs/design.md) — 架构定稿（模块边界、接口、里程碑、契约细节、风险）
- [`docs/adr/`](docs/adr) — 决策记录
- [`GLOSSARY.md`](GLOSSARY.md) — 术语表（写代码、写文档都沿用这里的词）

## 验证方式

设计里的协议契约（WebDAV 子集、`Range`、频道去重、快照降级）在落地前用一个一次性 Python 原型跑过，发现并修掉了四个跨层缺陷（`PROPFIND` body 未读干净、`#EXTINF` 名字解析、去重键退化为空、`tvg-id`/名字两套命名空间）。结论已写进 `docs/design.md` 的「契约细节」与 ADR 0005，原型本身是一次性代码，不随仓库维护。
