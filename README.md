# 电视端媒体桥

跑在 Android TV 盒子上的常驻服务：内置央视频道 63 套，把多个 m3u 订阅聚合成**一条播放清单**，把网盘挂成**只读 WebDAV**。App 自己不放视频。

术语见 [GLOSSARY.md](GLOSSARY.md)；架构与决策见 [docs/](docs/spec.md)。

## Quick start

```bash
# 构建 + 装到电视盒子（序列号见 deploy.sh）
./deploy.sh tv

# 或装到模拟器
./deploy.sh emulator
```

1. 盒子上打开 App，电视右侧二维码 → 手机扫码进**管理页**（`http://盒子IP:8080/admin`）。
2. 管理页里填订阅源地址、挂载点凭据，保存后立即生效（端口/挂载点变更需重启服务）。
3. 在 Kodi / VLC / 影视仓里添加订阅：`http://盒子IP:8080/playlist/all.m3u`。
4. Kodi 添加 WebDAV 网络位置：`http://盒子IP:8080/dav/`。

认证：管理页与 `/dav` 用 Basic，用户名任意，密码是 `config.json` 里的 `password`（首次启动自动生成 12 位随机串，显示在状态页与电视界面）。

## 参考（引用真源，不抄值）

- 配置项与默认值：[Config.kt](app/src/main/java/com/kuguatf/tvmediabridge/config/Config.kt#L35-L43)
- HTTP 路由全表：[HttpServer.kt route()](app/src/main/java/com/kuguatf/tvmediabridge/http/HttpServer.kt#L46-L116)
- 央视频道表（63 个硬编码）：[YspChannels.kt](app/src/main/java/com/kuguatf/tvmediabridge/cloud/yangshipin/YspChannels.kt#L97-L170)
- 构建/部署命令：[deploy.sh](deploy.sh)、[ci.yml](.github/workflows/ci.yml)
- 测试：`./gradlew :app:testDebugUnitTest`（纯函数单测）

## 现状边界

已实现：内置央视频道（/ysp 动态取票 302）、EPG 节目单（/epg.xml，XMLTV）、只读 WebDAV（/dav，坚果云+夸克）、HTML 管理页、电视端状态页+二维码、开机自启。

未实现：`/relay` 转发端点（订阅源 `relay` 字段只记录不生效）。
