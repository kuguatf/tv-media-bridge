# 电视端媒体桥 — 规格

状态：`ready-for-agent`

## Problem Statement

我在客厅电视上看片，片源在夸克网盘里，直播频道散在好几个 m3u 订阅里。电视上的播放器只认两种入口：一个 WebDAV 网络位置，或者一条 m3u 订阅地址。

于是每换一个播放器，我就要重新登录一次网盘、重新填一遍订阅地址；夸克的 Cookie 过期后，我得在电视上用遥控器一个字一个字地重贴。订阅源里同一个 CCTV-1 出现五次，我翻频道要翻三屏；某个源的线路挂了，频道就从列表里消失，我得自己去猜是哪一个源坏了。这些维护动作全在遥控器上完成，是整件事最痛的地方。

## Solution

在电视盒上装一个**没有主界面的常驻服务进程**，一次性配好，之后对电视上任何播放器都表现为两个标准入口：

- 一个 WebDAV 地址 `/dav/`，下面按**挂载点**列出网盘目录（`/dav/quark`、`/dav/jianGuoYun`），播放器「添加网络存储」就能浏览和播放，不需要安装任何客户端、不需要知道夸克的存在。
- 一条 m3u 地址 `/playlist/all.m3u`，内容是把全部**订阅源**合并去重后的**聚合清单**，播放器「添加订阅」就能看到全部频道，同一个频道最多保留 3 条冗余线路。

配置全部在**管理页**完成：用手机或电脑浏览器打开 `http://电视的IP:8080/admin`，粘贴 Cookie、填订阅地址、开关代理。电视端只有一个只读状态页，显示服务在不在跑、地址、二维码。

## User Stories

**网盘与 WebDAV**

1. 作为家庭用户，我想在管理页粘贴一次夸克 Cookie 就完成网盘接入，这样我不必在电视上输入任何东西。
2. 作为家庭用户，我想把网盘的某个子目录固定成一个**挂载点**，这样我不用每次从根目录一层层点进去。
3. 作为家庭用户，我想同时挂载多个网盘和同一网盘的多个目录，这样片和剧可以分开成不同目录。
4. 作为 Kodi 用户，我想把 `/dav/` 添加成 WebDAV 网络位置，这样我能在 Kodi 的文件管理器里像浏览本地盘一样浏览网盘。
5. 作为 Kodi 用户，我想点进两级以上目录都能正常列出，这样我不会遇到「第一层能看、第二层报错」。
6. 作为播放器，我想对同一个文件拿到稳定的 URL 和稳定的 `Content-Length`，这样我能正确显示进度条并支持拖动。
7. 作为播放器，我想在拖动进度条时拿到 `206` 和正确的 `Content-Range`，这样快进快退不会重头开始。
8. 作为播放器，我想在请求一个不存在的区间时拿到 `416`，这样我能自己回退到从头播放。
9. 作为家庭用户，我想让能直连的网盘走 302 直连、让夸克这种必须带凭证的走服务端代理，这样盒子不会被所有流量拖垮。
10. 作为家庭用户，我想给某个挂载点单独打开「强制代理」，这样真机上 4K 卡顿时我能立刻改配置而不是等改代码。
11. 作为家庭用户，我想 WebDAV 只读，这样播放器永远不会误删我网盘里的文件。
12. 作为家庭用户，我想中文文件名在播放器里正常显示，这样我不会看到一串 `%E5%A4%A7`。

**清单**

13. 作为家庭用户，我想填多个**订阅源**地址，这样我不必为了看不同频道在播放器里加好几条订阅。
14. 作为家庭用户，我想只暴露一条 `/playlist/all.m3u`，这样我只需在每台设备上填一次地址。
15. 作为家庭用户，我想同一个频道最多保留 3 条线路，这样单条源挂掉时我几乎无感。
16. 作为家庭用户，我想完全重复的地址被删掉，这样清单不会越用越长。
17. 作为家庭用户，我想频道顺序稳定（按源出现的顺序），这样我今天记住的位置明天还在。
18. 作为家庭用户，我想 `group-title` 和 `tvg-logo` 被保留，这样播放器里的分组和台标还在。
19. 作为家庭用户，我想频道名里带逗号、属性带括号也能被正确解析，这样我不会看到一片空白频道名。
20. 作为家庭用户，我想某个订阅源要求特定 `UA`/`Referer` 时能打开「经服务转发」，这样这类频道也能播。
21. 作为家庭用户，我想默认不转发直播流，这样盒子不会变成所有频道的唯一出口。

**管理与运维**

22. 作为家庭用户，我想用手机浏览器完成全部配置，这样我不必用遥控器打字。
23. 作为家庭用户，我想在状态页看到服务地址和一个二维码，这样我用手机扫码就能进管理页。
24. 作为家庭用户，我想在状态页看到「服务是否在运行」，这样 ROM 把进程杀掉时我能知道，而不是以为网盘挂了。
25. 作为家庭用户，我想在管理页看到每个挂载点的凭据状态（正常/失效），这样我知道该不该去重贴 Cookie。
26. 作为家庭用户，我想在管理页看到「清单上次成功刷新于 N 小时前」，这样清单陈旧时我能察觉。
27. 作为家庭用户，我想手动触发一次清单刷新，这样我加完源不用等定时任务。
28. 作为家庭用户，我想开机自启，这样断电恢复后不用手动点一次 App。
29. 作为首次安装的用户，我想被明确告知「需要手动启动一次才能常驻」，这样我不会以为自启坏了。
30. 作为家庭用户，我想管理页必须登录，这样邻居连上我的 Wi-Fi 也改不了配置。
31. 作为家庭用户，我想 WebDAV 认证可关，这样 Kodi 首次连接时不会因为我没填密码而失败得莫名其妙。

**故障**

32. 作为家庭用户，我想在夸克 Cookie 过期时，`/dav/quark` 返回可诊断的错误而不是空目录，这样我不会以为文件被我弄丢了。
33. 作为家庭用户，我想一个挂载点失效时 `/dav/` 根目录仍然列出它，这样其它网盘照常可用。
34. 作为家庭用户，我想所有订阅源同时挂掉时清单继续给上一次成功的快照，这样我还能看电视。
35. 作为家庭用户，我想某个源返回错误页（解析出 0 个频道）时不覆盖好快照，这样一次抽风不会毁掉我的清单。

## Implementation Decisions

**模块**（入库时按此划分，见 `docs/design.md`）：`service`（前台服务、开机自启、线程池）、`config`（单 JSON 读写）、`http`（NanoHTTPD 装配、路由、认证、错误体、`/admin` 页）、`dav`（只读 WebDAV 子集 + `Range` + 虚拟目录树）、`playlist`（拉取、解析、去重、快照、写出）、`cloud`（网盘抽象：通用 WebDAV 与夸克；`cloud/yangshipin` 为内置央视频源）。实际没有独立的 `admin/` 包——配置读写 API 在 `http/HttpServer` + `service/MediaBridgeService.saveConfigFromForm`。

**对外契约**：一个 HTTP server、一个端口（默认 8080）。当前实现的前缀见 [HttpServer.kt route()](../app/src/main/java/com/kuguatf/tvmediabridge/http/HttpServer.kt#L46-L116)：`/` 状态页（匿名）、`/admin/*`（必须认证）、`/dav/**`（认证可关）、`/playlist/all.m3u`（匿名）、`/ysp/<id>`（央视频内置源 302）、`/logo/<id>`（台标 302）、`/epg.xml`（XMLTV 节目单）。`/relay?u=` **从未实现**——订阅源 `relay` 字段只记录不生效（见 [Config.kt](../app/src/main/java/com/kuguatf/tvmediabridge/config/Config.kt#L11)）。

**网盘接口**只吐三种东西，直连与代理的差别不进入 provider：

```kotlin
sealed interface StreamTarget {
    data class Direct(val url: String, val headers: Map<String, String>) : StreamTarget
    data class Proxied(val url: String, val headers: Map<String, String>) : StreamTarget
}
interface CloudProvider {
    suspend fun list(folderRef: String): List<RemoteEntry>
    suspend fun stat(ref: String): RemoteEntry
    suspend fun resolve(ref: String): StreamTarget
}
```

`http` 层按挂载点配置把 `StreamTarget` 分流成 302 或字节转发，**对外 URL 与 `Content-Length` 在两种模式下必须一致**。

**协议硬约束**（八条，全部由原型复现过，见 `docs/design.md`「契约细节」）：`PROPFIND` 请求体必须读干净；未捕获异常兜成 `500`；响应头只能是 ASCII；`HEAD` 与 `GET` 的 `Content-Length` 一致；`Depth: 0` 只回自身一条；`#EXTINF` 按引号外第一个逗号切名字；去重键三段兜底不得为空；`tvg-id` 与名字必须两趟归并。

**频道身份归并**（原型产出的关键决定，比散文更精确，直接作为实现依据）：

```
第一趟：对每个同时具备 tvg_id 与名字的频道，记录 alias[normalize(name)] = tvg_id
第二趟：key = tvg_id ?? alias[normalize(name)] ?? normalize(name) ?? url
        同一 key 最多保留 3 条不同 URL；URL 完全重复直接丢弃
```

**清单降级**：解析出 ≥1 个频道才算刷新成功；成功即落地快照；失败继续供旧快照并记录「上次成功刷新时间」，不返回空清单、不返回 `503`。

**配置**：单个 JSON 文件（挂载点、凭据、订阅源、端口、代理开关、转发开关、密码），直接写目标文件（[Files.kt writeAtomically](../app/src/main/java/com/kuguatf/tvmediabridge/util/Files.kt#L6-L9)——不用临时文件+rename，兼容海信 TV 的文件系统缺陷）。

**常驻**：`foregroundServiceType="specialUse"`（`dataSync` 在 targetSdk 35 后有 24 小时累计 6 小时上限）；`BOOT_COMPLETED` 自启，但 Android 12+ 禁止后台启动前台服务，首装仍需手动启动一次并在 UI 中明说。

**HTTP 层**：NanoHTTPD 2.3.1，当前用默认 runner（每连接一线程）；`Range`/`206`/`Content-Range` 自行实现（见 [StreamProxy.kt](../app/src/main/java/com/kuguatf/tvmediabridge/dav/StreamProxy.kt)）。

## Testing Decisions

**什么算好测试**（设计意图）：只测对外可观察行为——HTTP 请求进去、状态码/头/体出来；纯函数输入输出。不断言内部方法调用、不 mock 自己的类、不为测试暴露私有状态。协议类断言尤其要按「真实客户端会怎么问」来写（同一个 keep-alive 连接连续多个请求、带 body 的 `PROPFIND`、带 `Range` 的 `GET`）。

**接缝一（未实现）：服务装配根。** 设计上从一个组装点注入假的 `CloudProvider` 与假 `HttpFetcher`，起真实 NanoHTTPD 在随机端口，用真实 HTTP 客户端打整条链路。覆盖目标：路由与认证、`PROPFIND`/`207`/`Depth`、`Range`→`206`、`416`、直连 302 与代理分流、单挂载点 `502` 隔离、根目录仍列出失效挂载点、清单快照降级。**当前代码里没有这套测试**——`app/src/test/` 下只有纯函数单测，HTTP 行为靠真机/手工 curl 验证。

**接缝二（已落地）：纯函数单测。** 现有 6 个测试文件（[test/](../app/src/test/java/com/kuguatf/tvmediabridge/)）：
- [ChannelIdentityTest.kt](../app/src/test/java/com/kuguatf/tvmediabridge/playlist/ChannelIdentityTest.kt) — `normalizeName` / `mergeChannels` 两趟归并，含「同键第 4 条被截断」「完全重复 URL 丢弃」等用例
- [M3uParserTest.kt](../app/src/test/java/com/kuguatf/tvmediabridge/playlist/M3uParserTest.kt) / [M3uWriterTest.kt](../app/src/test/java/com/kuguatf/tvmediabridge/playlist/M3uWriterTest.kt) — `#EXTINF` 解析与写出往返
- [YspApiTest.kt](../app/src/test/java/com/kuguatf/tvmediabridge/cloud/yangshipin/YspApiTest.kt) / [YspCKeyTest.kt](../app/src/test/java/com/kuguatf/tvmediabridge/cloud/yangshipin/YspCKeyTest.kt) / [YspChannelsTest.kt](../app/src/test/java/com/kuguatf/tvmediabridge/cloud/yangshipin/YspChannelsTest.kt) — 相对路径补全、TEA 签名、频道表

**先写测试的三处**（已完成）：`normalizeName`、`#EXTINF` 解析、频道身份归并。

**既有先例**：无，绿地项目。唯一可参照的是 `prototype/dav_m3u_prototype.py` 里的协议行为与边界用例。

## Out of Scope

- WebDAV 写入（`PUT`/`MKCOL`/`MOVE`/`COPY`/`DELETE`/`LOCK`）——只读挂载，上传走管理页
- DLNA/UPnP、SMB、NFS 端点
- 播放器功能本身（解码、播放、字幕、EPG 渲染）
- ~~EPG（xmltv）生成与节目单抓取；仅保留 `tvg-id` 透传~~ **已落地**：[YspEpg.kt](../app/src/main/java/com/kuguatf/tvmediabridge/cloud/yangshipin/YspEpg.kt) 从央视频 protobuf 接口拉今天+明天节目单，输出 XMLTV，m3u 头注入 `x-tvg-url`。
- 失效频道主动探测（持续占用 CPU，与低功耗常驻目标冲突）
- 夸克以外的国内网盘（百度、115、天翼、阿里）
- 多用户、多权限、访客账号
- 转码、转封装、字幕内嵌
- 上架 Google Play

## Further Notes

- 里程碑按 `docs/design.md` 的 M1–M4 推进，M1 的验收是「电视上 VLC 打开清单地址能出频道并播」，M2 的验收必须用 Kodi 真机点进两级目录（curl 测不出 `PROPFIND` body 那类问题）。
- ~~未决：`/dav` 的 Basic auth 默认开还是默认关。~~ **已决**：默认开（`webdavAuthEnabled=true`，见 [Config.kt](../app/src/main/java/com/kuguatf/tvmediabridge/config/Config.kt#L38)），管理页可关。
- 本机没有可用 JDK / Android SDK / 电视盒，构建与真机验收需要一个具备 Android 工具链的环境。
- 夸克直链的 `Range` 行为未实测；不支持则该挂载点必须强制代理模式。
- 夸克 Cookie 会周期性失效，「过期」是常态功能而非缺陷，管理页必须有显式的失效状态与一键更新。
