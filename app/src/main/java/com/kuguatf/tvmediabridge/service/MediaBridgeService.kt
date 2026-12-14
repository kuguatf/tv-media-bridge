package com.kuguatf.tvmediabridge.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.kuguatf.tvmediabridge.MainActivity
import com.kuguatf.tvmediabridge.cloud.QuarkProvider
import com.kuguatf.tvmediabridge.cloud.WebDavProvider
import com.kuguatf.tvmediabridge.config.Config
import com.kuguatf.tvmediabridge.config.ConfigStore
import com.kuguatf.tvmediabridge.config.MountConfig
import com.kuguatf.tvmediabridge.config.PlaylistSourceConfig
import com.kuguatf.tvmediabridge.dav.DavHandler
import com.kuguatf.tvmediabridge.dav.Mount
import com.kuguatf.tvmediabridge.dav.VirtualFs
import com.kuguatf.tvmediabridge.http.AdminPage
import com.kuguatf.tvmediabridge.http.HttpServer
import com.kuguatf.tvmediabridge.http.StatusSnapshot
import com.kuguatf.tvmediabridge.playlist.PlaylistAggregator
import com.kuguatf.tvmediabridge.playlist.PlaylistRepository
import com.kuguatf.tvmediabridge.playlist.RefreshResult
import com.kuguatf.tvmediabridge.playlist.UrlFetcher
import com.kuguatf.tvmediabridge.util.NetworkAddresses
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * **服务进程**：宿主 HTTP 端点与定时刷新，靠 `specialUse` 前台服务常驻（ADR 0003）。
 * 不用 `dataSync`：targetSdk 35 起它每 24 小时只能跑 6 小时。
 */
class MediaBridgeService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private lateinit var configStore: ConfigStore
    private lateinit var repository: PlaylistRepository
    private lateinit var aggregator: PlaylistAggregator

    private var server: HttpServer? = null
    private var refreshLoop: Job? = null

    override fun onCreate() {
        super.onCreate()
        configStore = ConfigStore(filesDir)
        repository = PlaylistRepository(filesDir)
        aggregator = PlaylistAggregator(UrlFetcher(), repository)
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification("正在启动…"))

        val config = configStore.load()
        BridgeState.sourceCount = config.sources.size
        BridgeState.channelCount = repository.channelCount
        BridgeState.lastSuccessAt = repository.lastSuccessAt

        startHttp(config)
        startRefreshLoop(config)

        if (intent?.action == ACTION_REFRESH) {
            triggerRefresh()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        refreshLoop?.cancel()
        server?.stop()
        server = null
        BridgeState.running = false
        BridgeState.lastMessage = "服务已停止"
        scope.cancel()
        super.onDestroy()
    }

    private fun startHttp(config: Config) {
        if (server != null) return

        // 组装 WebDAV 虚拟文件系统（M2/M3）：按 config.mounts 建 provider 绑定。
        val mounts = config.mounts.mapNotNull { mountConfig ->
            when (mountConfig.kind) {
                "webdav" -> {
                    if (mountConfig.url.isBlank()) return@mapNotNull null
                    Mount(
                        name = mountConfig.name,
                        provider = WebDavProvider(
                            baseUrl = mountConfig.url,
                            username = mountConfig.username,
                            password = mountConfig.password,
                        ),
                    )
                }
                "quark" -> {
                    if (mountConfig.cookie.isBlank()) return@mapNotNull null
                    Mount(
                        name = mountConfig.name,
                        provider = QuarkProvider(
                            cookie = mountConfig.cookie,
                            rootFid = mountConfig.rootRef,
                        ),
                    )
                }
                else -> null
            }
        }
        val davHandler = if (mounts.isNotEmpty()) DavHandler(VirtualFs(mounts)) else null

        val httpServer = HttpServer(
            listeningPort = config.port,
            password = config.password,
            repository = repository,
            status = { snapshot(config) },
            onRefresh = {
                triggerRefresh()
                "已触发刷新，稍后在状态里看结果"
            },
            davHandler = davHandler,
            davAuthEnabled = config.webdavAuthEnabled,
            adminPage = { renderAdminPage(config, mounts) },
            saveConfig = { params -> saveConfigFromForm(params) },
        )

        try {
            httpServer.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
            server = httpServer
            BridgeState.running = true
            BridgeState.port = config.port
            BridgeState.lastMessage = "服务已启动，端口 ${config.port}"
            updateNotification("运行中 · 端口 ${config.port}")
        } catch (error: Exception) {
            BridgeState.running = false
            BridgeState.lastMessage = "启动失败：${error.message}"
            updateNotification("启动失败：${error.message}")
        }
    }

    private fun startRefreshLoop(config: Config) {
        refreshLoop?.cancel()
        val intervalMs = config.refreshIntervalMinutes.coerceAtLeast(5) * 60_000L
        refreshLoop = scope.launch {
            refreshOnce()
            while (isActive) {
                delay(intervalMs)
                refreshOnce()
            }
        }
    }

    private fun triggerRefresh() {
        scope.launch { refreshOnce() }
    }

    private suspend fun refreshOnce() {
        val config = configStore.load()
        val result = aggregator.refresh(config.sources)
        applyResult(result)
    }

    private fun applyResult(result: RefreshResult) {
        BridgeState.channelCount = repository.channelCount
        BridgeState.lastSuccessAt = repository.lastSuccessAt
        BridgeState.sourceCount = configStore.load().sources.size
        BridgeState.lastMessage = result.message
        updateNotification(
            if (result.success) "运行中 · ${result.channels} 个频道" else "运行中 · 刷新失败，供旧快照",
        )
    }

    private fun snapshot(config: Config): StatusSnapshot = StatusSnapshot(
        port = config.port,
        password = config.password,
        channelCount = repository.channelCount,
        sourceCount = config.sources.size,
        lastSuccessAt = repository.lastSuccessAt,
        addresses = NetworkAddresses.localIPv4(),
        lastMessage = BridgeState.lastMessage,
    )

    /** 渲染管理页（M4）。凭据状态灯：不实时探测（避免阻塞页面），只标配置完整性。 */
    private fun renderAdminPage(config: Config, mounts: List<Mount>): String {
        val sourceViews = config.sources.map { AdminPage.SourceView(url = it.url, name = it.name) }
        val mountViews = config.mounts.map { mc ->
            AdminPage.MountView(
                name = mc.name,
                kind = mc.kind,
                url = mc.url,
                username = mc.username,
                password = mc.password,
                cookieMasked = maskSecret(mc.cookie),
            )
        }
        // 状态灯：mounts 列表里有对应名 = 配置完整可加载；没有 = 缺关键字段（空 url 或空 cookie）
        val statuses = config.mounts.map { mc ->
            val loaded = mounts.any { it.name == mc.name }
            AdminPage.MountStatus(
                name = mc.name,
                kind = mc.kind,
                healthy = loaded,
                message = if (loaded) "已配置" else "缺关键字段（url 或 cookie 为空）",
            )
        }
        return AdminPage.render(
            port = config.port,
            password = config.password,
            sources = sourceViews,
            mounts = mountViews,
            statuses = statuses,
            autoStartOnBoot = config.autoStartOnBoot,
            webdavAuthEnabled = config.webdavAuthEnabled,
            refreshIntervalMinutes = config.refreshIntervalMinutes,
            lastMessage = BridgeState.lastMessage,
            channelCount = repository.channelCount,
        )
    }

    /** 从管理页表单解析并保存配置（M4）。 */
    private fun saveConfigFromForm(params: Map<String, String>): String {
        val current = configStore.load()
        val port = params["port"]?.toIntOrNull() ?: current.port
        val password = params["password"]?.takeIf { it.isNotBlank() } ?: current.password
        val refreshInterval = params["refreshIntervalMinutes"]?.toIntOrNull() ?: current.refreshIntervalMinutes
        val autoStart = params.containsKey("autoStartOnBoot")
        val webdavAuth = params.containsKey("webdavAuthEnabled")

        // 订阅源：按 source_url_i 收集非空行
        val sources = mutableListOf<PlaylistSourceConfig>()
        var i = 0
        while (params.containsKey("source_url_$i")) {
            val url = params["source_url_$i"]?.trim().orEmpty()
            if (url.isNotBlank()) {
                sources.add(PlaylistSourceConfig(url = url, name = params["source_name_$i"]?.trim().orEmpty()))
            }
            i++
        }

        // 挂载点：按 mount_name_i 收集
        val mounts = mutableListOf<MountConfig>()
        i = 0
        while (params.containsKey("mount_name_$i")) {
            val name = params["mount_name_$i"]?.trim().orEmpty()
            if (name.isNotBlank()) {
                mounts.add(
                    MountConfig(
                        name = name,
                        kind = params["mount_kind_$i"] ?: "webdav",
                        url = params["mount_url_$i"]?.trim().orEmpty(),
                        username = params["mount_user_$i"]?.trim().orEmpty(),
                        password = params["mount_pass_$i"].orEmpty(), // 不脱敏回显的原样存
                        cookie = params["mount_cookie_$i"]?.trim().orEmpty(),
                    )
                )
            }
            i++
        }

        val updated = current.copy(
            port = port,
            password = password,
            refreshIntervalMinutes = refreshInterval,
            autoStartOnBoot = autoStart,
            webdavAuthEnabled = webdavAuth,
            sources = sources,
            mounts = mounts,
        )
        configStore.save(updated)
        BridgeState.lastMessage = "配置已保存"
        return "配置已保存。端口/挂载点变更需重启服务生效。"
    }

    /** 脱敏：只回显前 2 位 + ***。 */
    private fun maskSecret(s: String): String =
        if (s.length <= 2) "***" else s.take(2) + "***"

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "媒体桥服务",
            NotificationManager.IMPORTANCE_LOW,
        ).apply { description = "保持 WebDAV 与播放清单可用" }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("电视媒体桥")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    companion object {
        const val ACTION_REFRESH = "com.kuguatf.tvmediabridge.action.REFRESH"

        private const val CHANNEL_ID = "bridge"
        private const val NOTIFICATION_ID = 1001
    }
}
