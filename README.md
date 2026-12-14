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

一次性原型在 `prototype/dav-m3u-contract-check` 分支，仅作取证，不进主分支。
