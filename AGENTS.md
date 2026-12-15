# 电视媒体桥 · 导航

Android TV 应用，在电视盒子上跑 HTTP 服务，聚合央视频道、WebDAV、夸克网盘。

## 关键文件导航

### HTTP 服务
- [HttpServer.kt](app/src/main/java/com/kuguatf/tvmediabridge/http/HttpServer.kt) — NanoHTTPD 路由（`/`、`/playlist/all.m3u`、`/ysp/<id>`、`/logo/<id>`、`/epg.xml`、`/admin*`、`/dav/*`）
- [StatusPage.kt](app/src/main/java/com/kuguatf/tvmediabridge/http/StatusPage.kt) — `/` 状态页 HTML
- [AdminPage.kt](app/src/main/java/com/kuguatf/tvmediabridge/http/AdminPage.kt) — `/admin` 管理页 HTML

### 央视频（内置源）
- [YspApi.kt](app/src/main/java/com/kuguatf/tvmediabridge/cloud/yangshipin/YspApi.kt) — 取票 + 15min 缓存 + Semaphore(3)
- [YspChannels.kt](app/src/main/java/com/kuguatf/tvmediabridge/cloud/yangshipin/YspChannels.kt) — 63 频道硬编码表
- [YspCKey.kt](app/src/main/java/com/kuguatf/tvmediabridge/cloud/yangshipin/YspCKey.kt) — TEA 签名
- [YspEpg.kt](app/src/main/java/com/kuguatf/tvmediabridge/cloud/yangshipin/YspEpg.kt) — EPG 节目单（XMLTV，8 路并发，1h SWR 缓存）

### 网盘 / WebDAV
- [DavHandler.kt](app/src/main/java/com/kuguatf/tvmediabridge/dav/DavHandler.kt) — 只读 WebDAV（OPTIONS/PROPFIND/GET/HEAD）
- [VirtualFs.kt](app/src/main/java/com/kuguatf/tvmediabridge/dav/VirtualFs.kt) — 挂载点 → 目录树
- [StreamProxy.kt](app/src/main/java/com/kuguatf/tvmediabridge/dav/StreamProxy.kt) — 代理流转发 + Range 透传
- [WebDavProvider.kt](app/src/main/java/com/kuguatf/tvmediabridge/cloud/WebDavProvider.kt) — 通用 WebDAV
- [QuarkProvider.kt](app/src/main/java/com/kuguatf/tvmediabridge/cloud/QuarkProvider.kt) — 夸克 Cookie

### 服务生命周期
- [MediaBridgeService.kt](app/src/main/java/com/kuguatf/tvmediabridge/service/MediaBridgeService.kt) — 前台服务 + 端口启动 + 定时刷新 + 预取
- [BootReceiver.kt](app/src/main/java/com/kuguatf/tvmediabridge/service/BootReceiver.kt) — 开机自启 + 网络就绪重试
- [MainActivity.kt](app/src/main/java/com/kuguatf/tvmediabridge/MainActivity.kt) — 电视端界面（状态 + 二维码 + 启停按钮）

### 配置
- [Config.kt](app/src/main/java/com/kuguatf/tvmediabridge/config/Config.kt) — 数据类
- [ConfigStore.kt](app/src/main/java/com/kuguatf/tvmediabridge/config/ConfigStore.kt) — JSON 持久化（走 [Files.kt writeAtomically](app/src/main/java/com/kuguatf/tvmediabridge/util/Files.kt#L6-L9)：直接写目标文件，兼容海信 TV 的 rename/tmp 缺陷）

### 播放清单
- [PlaylistAggregator.kt](app/src/main/java/com/kuguatf/tvmediabridge/playlist/PlaylistAggregator.kt) — 聚合内置央视频道 + 订阅源
- [PlaylistRepository.kt](app/src/main/java/com/kuguatf/tvmediabridge/playlist/PlaylistRepository.kt) — 快照落地与恢复（5MB 上限）
- [ChannelIdentity.kt](app/src/main/java/com/kuguatf/tvmediabridge/playlist/ChannelIdentity.kt) — normalizeName + mergeChannels（两趟归并）
- [M3uWriter.kt](app/src/main/java/com/kuguatf/tvmediabridge/playlist/M3uWriter.kt) — m3u 输出

## 设备序列号

| 设备 | adb serial |
|---|---|
| 电视盒子 | `192.168.31.125:5555` |
| 模拟器 | `127.0.0.1:6555` |

## 构建 & 部署

```bash
# 构建
./gradlew :app:assembleDebug

# 装到电视
./deploy.sh tv

# 装到模拟器
./deploy.sh emulator
```

## 测试

```bash
./gradlew :app:testDebugUnitTest
```
