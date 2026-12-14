# 电视端媒体桥

跑在 Android TV 盒子上的常驻服务：把网盘挂成 **WebDAV**，把多个 m3u 订阅聚合成**一条播放清单**，供电视上其它播放器（Kodi、VLC、影视仓等）直接消费。App 自己不放视频。

当前进度：**M1（骨架可播）** — 服务进程、状态页、配置文件、聚合清单已就位；WebDAV 端点与网盘挂载属于 M2/M3，尚未实现。

## 构建

本机没有 JVM 与 Android SDK，因此**没有 gradle wrapper 的 jar**，需要先用有工具链的机器补齐：

```bash
# Android Studio 打开本目录即可，它会提示生成 Gradle wrapper；
# 或在已装 gradle 的机器上执行：
gradle wrapper --gradle-version 8.7
```

- JDK 17、Android SDK 34、`minSdk 26` / `targetSdk 34`
- 单元测试：`./gradlew :app:testDebugUnitTest`（纯函数测试，不需要设备）

## 现在能做什么

| 路径 | 说明 |
|---|---|
| `GET /` | 状态页：运行状态、可直接粘进播放器的地址、频道数、上次刷新、管理页密码 |
| `GET /playlist/all.m3u` | 聚合清单，UTF-8；响应头 `X-Snapshot-Age` 给快照年龄，`X-Channel-Count` 给频道数 |
| `GET /admin/api/state` | 需要 Basic 认证，返回 JSON 状态 |
| `GET/POST /admin/refresh` | 需要 Basic 认证，触发一次刷新（立即返回，结果看状态） |

认证用户名任意，密码是 `config.json` 里的 `password`；首次启动自动生成随机密码，显示在状态页。

## 配置文件

`filesDir/config.json`，首次启动自动创建：

```json
{
  "port": 8080,
  "password": "自动生成的随机密码",
  "webdavAuthEnabled": true,
  "autoStartOnBoot": true,
  "refreshIntervalMinutes": 360,
  "sources": [
    { "name": "主源", "url": "https://example.com/list.m3u" }
  ],
  "mounts": []
}
```

`sources` 是**订阅源**；`mounts` 是**挂载点**（M1 只占位，M2 起生效）。改完重启服务生效。

## 代码结构

```
app/src/main/java/com/kuguatf/tvmediabridge/
├── MainActivity.kt              电视端只读状态页
├── config/                      Config + ConfigStore（单 JSON，原子写入）
├── http/                        HttpServer（NanoHTTPD）+ StatusPage
├── playlist/                    M3uParser / ChannelIdentity / M3uWriter / Repository / Aggregator
├── service/                     MediaBridgeService（specialUse 前台服务）、BootReceiver
└── util/                        原子写入、局域网地址
```

清单侧的三个纯函数（`M3uParser.parse`、`normalizeName`、`mergeChannels`）承载了设计阶段用原型验证出来的四个跨层缺陷，改动前先看 `docs/design.md` 的「契约细节」与 `docs/adr/0005`。

## 文档

- [`docs/spec.md`](docs/spec.md) — 规格（问题、方案、用户故事、实现与测试决定）
- [`docs/design.md`](docs/design.md) — 架构定稿（模块、接口、M1–M4、契约细节、风险）
- [`docs/adr/`](docs/adr) — 七条决策记录
- [`GLOSSARY.md`](GLOSSARY.md) — 术语表：挂载点 / 订阅源 / 聚合清单 / 消费方 / 直连模式 / 代理模式

## M1 的已知缺口

- 管理页只有 JSON 接口，没有可点的 HTML 界面（M4）
- `/dav/**` 未实现（M2）
- 订阅源里的 `relay` 开关只记录不生效，`/relay` 未实现
- 状态页没有二维码（M4）
- 手动刷新是异步触发，`/admin/refresh` 立即返回「已触发」，结果需查状态
