# 架构定稿

Android TV 盒子上的常驻**服务进程**，对外只暴露一个端口、四个路径前缀。不实现播放，只做「把网盘切成 WebDAV 目录」和「把多个订阅源揉成一条 m3u」。



* `minSdk 26` / `targetSdk 34`，`foregroundServiceType="specialUse"`

* Kotlin + Coroutines + kotlinx.serialization + NanoHTTPD

* 单 Gradle 模块，按功能分包；手工构造依赖，不用 DI 框架

## 对外契约



| 方法                                | 路径                  | 认证        | 说明                               |
| --------------------------------- | ------------------- | --------- | -------------------------------- |
| `GET`                             | `/`                 | 无         | 状态页：运行状态、IP、端口、随机密码、上次成功刷新时间、WebDAV/清单地址 |
| `*`                               | `/admin/*`          | Basic     | **管理页**：挂载点、凭据、订阅源、开关、手动刷新（HTML + JSON API） |
| `OPTIONS` `PROPFIND` `GET` `HEAD` | `/dav/**`           | Basic（可关） | 只读 WebDAV；`/dav/<挂载点>/...`       |
| `GET`                             | `/playlist/all.m3u` | 无         | **聚合清单**，`UTF-8`，失败时供快照；`x-tvg-url` 指向本机 `/epg.xml` |
| `GET/HEAD`                        | `/ysp/<id>`         | 无         | 内置央视频道：动态取票后 302 到真实 m3u8 |
| `GET/HEAD`                        | `/logo/<id>`        | 无         | 台标：302 到央视频 CDN（`max-age=86400`） |
| `GET/HEAD`                        | `/epg.xml`          | 无         | XMLTV 节目单（今天+明天，1h SWR 缓存） |

> `/relay?u=` **从未实现**：早期设计里"订阅源转发"的占位端点，当前代码无此路由，`relay` 配置字段只记录不生效。

## 模块边界



```
service/   MediaBridgeService   前台服务、BOOT_COMPLETED、通知、刷新循环
           BootReceiver         开机/更新/网络恢复自启
config/    ConfigStore          config.json 读写（直接写目标文件，兼容海信 TV）
http/      HttpServer           NanoHTTPD 装配、路由、Basic auth、错误体
           StatusPage           / 状态页 HTML
           AdminPage            /admin 管理页 HTML
dav/       DavHandler           PROPFIND/OPTIONS/GET/HEAD
           VirtualFs            挂载点 -> 目录树；单点失败不拖垮根
           StreamProxy          代理流转发 + Range 透传
playlist/  PlaylistAggregator   拉取、解析、去重、快照落地
           PlaylistRepository   快照存取（5MB 上限）
           M3uWriter            #EXTM3U 输出，保留 tvg-*
           ChannelIdentity      normalizeName / mergeChannels（两趟归并）
cloud/     CloudProvider        网盘抽象
           WebDavProvider       通用 WebDAV 源
           QuarkProvider        Cookie 凭据 + web 接口
           yangshipin/          YspApi（取票）/ YspChannels（63 频道表）
                                YspCKey（TEA 签名）/ YspEpg（XMLTV）
```

> 早期设计里的 `admin/ AdminApi` 包从未独立存在——配置读写 API 实际在 `http/HttpServer` + `service/MediaBridgeService.saveConfigFromForm`。

## 关键接口



```
sealed interface StreamTarget {
    data class Direct(val url: String, val headers: Map<String, String>) : StreamTarget
    data class Proxied(val url: String, val headers: Map<String, String>) : StreamTarget
}

interface CloudProvider {
    suspend fun list(folderRef: String): List<RemoteEntry>      // folderRef = "0" 或网盘目录 id
    suspend fun stat(ref: String): RemoteEntry
    suspend fun resolve(ref: String): StreamTarget               // 由挂载点配置决定 Direct / Proxied
}

data class RemoteEntry(
    val name: String,
    val ref: String,
    val isDir: Boolean,
    val size: Long,
    val modifiedAt: Instant,
)

interface PlaylistSource { val url: String; suspend fun fetch(): String }

data class Channel(
    val name: String,
    val url: String,
    val group: String?,
    val tvgId: String?,
    val tvgLogo: String?,
    val extraAttrs: Map<String, String>,
)
```

`CloudProvider` 只吐三种东西：列目录、单条元信息、可播放目标。**直连模式**与**代理模式**的差别不进入 provider，由 `http/` 层按挂载点配置在 `StreamTarget` 上做分流，保证对**消费方**的 URL 与 `Content-Length` 完全一致。

## 里程碑

**M1 骨架可播**

前台服务 + NanoHTTPD + 状态页 + `config.json` + `/playlist/all.m3u`（订阅源写死在配置里，无网盘）。验收：电视上 VLC 以网络串流打开清单地址，能出频道并播。

**M2 WebDAV 只读挂载**

`WebDavProvider` + `PROPFIND` + 直连模式。验收：Kodi 添加「WebDAV 网络位置」，浏览坚果云目录并播放，中文文件名正常。

**M3 夸克 + 代理模式**

`QuarkProvider`（Cookie）+ `Range`/`206` 透传 + 每挂载点「强制代理」开关。验收：4K 片源在电视上拖动进度条不卡死、不断流。

**M4 管理页与失败态**

`/admin` 全量配置、凭据状态灯、快照降级、`503`/`502` 错误体、随机密码、开机自启开关。验收：换一个从没配过的盒子，只用手机浏览器就能完成全部配置。

## 契约细节（原型验证后补，来自 `prototype/dav_m3u_prototype.py`）

这些是「看起来无所谓的实现细节，实际上决定用户能不能用」的部分，逐条都有原型里的复现：

**WebDAV 侧**

1. **`PROPFIND` 的请求体必须读干净再回响应**。Kodi/Windows 资源管理器会带 XML body 且复用连接；不读 body 的表现是「一级目录能列出，点进二级目录报错」——请求体被当成下一个请求行，连接被 400 掐掉。
2. **任何未捕获异常必须兜成 `500`**。异常直接抛出时客户端看到的是「连接被重置」（curl exit 52），比 500 更难诊断。
3. **自定义响应头只能是 ASCII**。`X-Reason: 凭据已失效` 会因为 latin-1 编码失败把整条响应打掉；中文说明放 body。
4. **`HEAD` 与后续 `GET` 的 `Content-Length` 必须一致**，直连与代理两种模式对外也必须一致，否则播放器判文件长度为 0、不给拖动。
5. **`PROPFIND` 返回 `Depth: 0` 时必须只回自身一条**，多回一条会让部分客户端把文件当目录。

**清单侧**

6. **`#EXTINF` 的名字要按「引号外的第一个逗号」切**。属性值里会有逗号，名字里也会有；按 `","` 切会得到空名字，而空名字会让去重键退化成空串，把互不相关的频道并成一条并截断。
7. **去重键三段兜底**：`tvg-id` → 名字别名表 → 规范化名字 → URL。任何一段都不得产生空键。
8. **`tvg-id` 与名字是两套命名空间，必须两趟归并**：先用「同时有 id 和名字」的频道建 `名字 → id` 别名表，再去给缺 id 的频道翻译。否则同一个频道（`CCTV-1` 带 `id=cctv1` 与 `CCTV1` 不带 id）会各占一个键，各自吃满 3 条线路，清单里出现 6 条重复。

## 已知风险



* **夸克改接口 / 风控**：Cookie 方案必然周期性失效，必须有显式状态与一键更新，不能让用户猜。

* **NanoHTTPD 线程模型**：当前用默认 runner（每连接一线程），4K 代理流会独占该线程；一旦发现管理页/清单请求被长流饿死，再考虑换成固定线程池 runner（具体大小未实测，未定）。

* **国产 ROM 后台清理**：不投入保活对抗，改为管理页真实反映「是否在运行」。

* **Kodi 兼容性**：`PROPFIND` 的 `Depth: 0/1`、`207` XML 命名空间、中文路径 URL 编码是最容易踩的三个坑，M2 优先验证。
* **直连模式的 302 目标必须支持 `Range`**：把播放器 302 到网盘直链后字节就不再经过我们，拖动能力完全取决于对端。原型里一个不支持 `Range` 的假 CDN 立刻让拖动失效——每个网盘直链的 `Range` 行为都要实测，不支持就必须退回**代理模式**。
* **curl 测不出来的东西**：`Content-Length`/`HEAD` 一致性、`PROPFIND` body、异常兜底这三处，手工单次请求全部能过，问题只在「真实播放器 + 同连接连续请求」下才现形。M2 验收必须上真机真客户端。