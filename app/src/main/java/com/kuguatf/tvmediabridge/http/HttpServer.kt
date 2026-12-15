package com.kuguatf.tvmediabridge.http

import com.kuguatf.tvmediabridge.cloud.yangshipin.YspApi
import com.kuguatf.tvmediabridge.cloud.yangshipin.YspChannels
import com.kuguatf.tvmediabridge.cloud.yangshipin.YspEpg
import com.kuguatf.tvmediabridge.dav.DavHandler
import com.kuguatf.tvmediabridge.playlist.PlaylistRepository
import com.kuguatf.tvmediabridge.util.NetworkAddresses
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64

/**
 * 唯一的 HTTP 入口。M1 只提供三个端点：状态页、聚合清单、管理接口。
 *
 * 两条 NanoHTTPD 的硬约束（见 design.md「契约细节」，原型里都复现过）：
 * 1. 请求体必须读干净，否则 keep-alive 下一个请求会被当成畸形请求行；
 * 2. 任何异常都要兜成 500，不能让客户端看到「连接被重置」。
 */
class HttpServer(
    private val listeningPort: Int,
    private val password: String,
    private val repository: PlaylistRepository,
    private val status: () -> StatusSnapshot,
    private val onRefresh: () -> String,
    private val davHandler: DavHandler? = null,
    private val davAuthEnabled: Boolean = true,
    private val adminPage: (String) -> String = { _ -> "" },
    private val saveConfig: (Map<String, String>) -> String = { "not implemented" },
) : NanoHTTPD(listeningPort) {

    fun port(): Int = listeningPort

    override fun serve(session: IHTTPSession): Response {
        drainRequestBody(session)
        return try {
            route(session)
        } catch (t: Throwable) {
            text(Response.Status.INTERNAL_ERROR, "internal error: ${t::class.java.simpleName}\n")
        }
    }

    private fun route(session: IHTTPSession): Response {
        val path = session.uri.orEmpty().ifEmpty { "/" }
        val method = session.method

        // /dav/log 查看请求日志（调试用，不需认证）
        if (path == "/dav/log") {
            return try {
                val content = synchronized(com.kuguatf.tvmediabridge.dav.DavHandler.davLog) {
                    com.kuguatf.tvmediabridge.dav.DavHandler.davLog.toString()
                }
                newFixedLengthResponse(Response.Status.OK, "text/plain; charset=utf-8", content)
            } catch (e: Exception) {
                newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", e.message ?: "error")
            }
        }

        // /dav/** 走 WebDAV 处理器（M2）。认证可关（config.webdavAuthEnabled）。
        if (path == "/dav" || path.startsWith("/dav/")) {
            val handler = davHandler ?: return text(Response.Status.NOT_FOUND, "webdav not configured\n")
            if (davAuthEnabled && !authorized(session)) return unauthorized()
            return runBlocking { handler.handle(session) }
        }

        // /ysp/<channelId>.m3u8 央视频内置源：拉清单 → 分片补全绝对路径 → 直接返回 m3u8
        if (path.startsWith("/ysp/")) {
            if (method != Method.GET && method != Method.HEAD) return methodNotAllowed()
            return yspProxy(path)
        }

        // /logo/<channelId> 台标代理：从央视频 CDN 拉取 → 302 重定向（缓存友好）
        if (path.startsWith("/logo/")) {
            if (method != Method.GET && method != Method.HEAD) return methodNotAllowed()
            return logoRedirect(path)
        }

        // /epg.xml 节目单：拉取所有内置央视频道 2 天的节目单，返回 XMLTV 格式
        if (path == "/epg.xml" || path == "/epg.xml.gz") {
            if (method != Method.GET && method != Method.HEAD) return methodNotAllowed()
            return epgXml()
        }

        return when (path) {
            "/", "/index.html" ->
                if (method == Method.GET) html(StatusPage.render(status())) else methodNotAllowed()

            "/playlist/all.m3u" ->
                if (method == Method.GET) playlist() else methodNotAllowed()

            "/admin/api/state" ->
                if (!authorized(session)) unauthorized()
                else if (method == Method.GET) json(stateJson()) else methodNotAllowed()

            "/admin", "/admin/" -> when {
                !authorized(session) -> unauthorized()
                method != Method.GET -> methodNotAllowed()
                else -> html(adminPage(session.queryParameterString ?: ""))
            }

            "/admin/api/config" -> when {
                !authorized(session) -> unauthorized()
                method != Method.GET && method != Method.POST -> methodNotAllowed()
                else -> {
                    // 用 GET query 参数（NanoHTTPD 2.3.1 POST form-urlencoded 有 bug）
                    val params = session.parms ?: emptyMap()
                    saveConfig(params)
                    newFixedLengthResponse(Response.Status.REDIRECT, "text/plain", "")
                        .apply { addHeader("Location", "/admin?saved=1") }
                }
            }

            "/admin/refresh" -> when {
                !authorized(session) -> unauthorized()
                method != Method.GET && method != Method.POST -> methodNotAllowed()
                else -> {
                    onRefresh()
                    newFixedLengthResponse(Response.Status.REDIRECT, "text/plain", "")
                        .apply { addHeader("Location", "/admin?refreshed=1") }
                }
            }

            else -> text(Response.Status.NOT_FOUND, "not found\n")
        }
    }

    /**
     * 快照永远是「上一次成功的结果」，所以这里不返回 503、不返回空清单（ADR 0006）。
     * X-Snapshot-Age 让客户端和管理页都能看出清单有多旧。
     */
    private fun playlist(): Response {
        val raw = repository.snapshotBytes() ?: "#EXTM3U\n".toByteArray(StandardCharsets.UTF_8)
        // 在 #EXTM3U 头里注入 x-tvg-url，指向我们的 /epg.xml 节目单端点
        val ip = NetworkAddresses.localIPv4().firstOrNull()
        val body = if (ip != null) {
            val epgUrl = "http://$ip:$listeningPort/epg.xml"
            val text = String(raw, Charsets.UTF_8)
            val modified = text.replaceFirst("#EXTM3U\n", "#EXTM3U x-tvg-url=\"$epgUrl\"\n")
            modified.toByteArray(Charsets.UTF_8)
        } else {
            raw
        }
        val ageSeconds = if (repository.lastSuccessAt == 0L) {
            -1L
        } else {
            (System.currentTimeMillis() - repository.lastSuccessAt) / 1000L
        }
        return newFixedLengthResponse(
            Response.Status.OK,
            "text/plain;charset=UTF-8",
            ByteArrayInputStream(body),
            body.size.toLong(),
        ).apply {
            addHeader("X-Snapshot-Age", ageSeconds.toString())
            addHeader("X-Channel-Count", repository.channelCount.toString())
            addHeader("Cache-Control", "no-store")
        }
    }

    /**
     * 央视频内置源端点：/ysp/<channelId>.m3u8
     *
     * 清单直出模式（对齐 akiralereal/iptv resolver.js）：
     * 1. 取票 → 主备容灾拉取真实 m3u8 清单（多码率取第一档）
     * 2. 把清单内的相对分片路径补全为真实 CDN 绝对路径
     * 3. 直接返回处理好的清单文本（Content-Type: application/vnd.apple.mpegurl）
     *
     * 分片由播放器直接从央视频 CDN 拉取，app 不代理分片——
     * 否则 app 与播放器共享同一出口 IP，app 每片多打一枪会吃掉播放器机会、触发 CDN 403。
     *
     * .m3u8 后缀：电视播放器靠 URL 扩展名判断 HLS，无扩展名会被当成普通流无法解码。
     */
    private fun yspProxy(path: String): Response {
        val id = path.removePrefix("/ysp/").trim('/').removeSuffix(".m3u8")
        val channel = YspChannels.byId(id)
            ?: return text(Response.Status.NOT_FOUND, "未知央视频道：$id\n")

        return try {
            val manifest = YspApi.fetchPlayManifest(channel)
            // 相对分片路径补全为真实 CDN 绝对路径，直接交给播放器
            val resolved = YspApi.resolveRelativePaths(manifest.text, manifest.baseUrl)
            val body = resolved.toByteArray(Charsets.UTF_8)
            newFixedLengthResponse(
                Response.Status.OK,
                "application/vnd.apple.mpegurl; charset=utf-8",
                ByteArrayInputStream(body),
                body.size.toLong(),
            ).apply {
                addHeader("Cache-Control", "no-store")
            }
        } catch (e: Exception) {
            text(Response.Status.INTERNAL_ERROR, "央视频取票失败：${e.message}\n")
        }
    }

    /**
     * 台标代理端点：/logo/<channelId>
     *
     * 302 重定向到央视频 CDN 的实际台标图片地址。用 302 而非直连缓存：
     * - 播放器只需记住一个稳定地址 /logo/cctv1
     * - CDN 地址变更时，我们只需更新映射表
     * - 302 让播放器自己缓存图片，减轻我们的带宽
     */
    private fun logoRedirect(path: String): Response {
        val id = path.removePrefix("/logo/").trim('/')
        val channel = YspChannels.byId(id)
            ?: return text(Response.Status.NOT_FOUND, "未知央视频道：$id\n")
        val logoUrl = YspChannels.logoFor(channel.livePid)
        if (logoUrl.isEmpty()) {
            return text(Response.Status.NOT_FOUND, "该频道无台标\n")
        }
        return newFixedLengthResponse(Response.Status.REDIRECT, "text/plain", "redirecting...")
            .apply {
                addHeader("Location", logoUrl)
                addHeader("Cache-Control", "public, max-age=86400")
            }
    }

    /**
     * /epg.xml：拉取所有内置央视频道 2 天的节目单，生成 XMLTV 格式。
     *
     * 注意：这是一个长耗时请求（63 频道 × 2 天 = 126 个 HTTP 请求），
     * 播放器会缓存结果，所以不需要频繁请求。
     */
    private fun epgXml(): Response {
        val xml = try {
            YspEpg.generateXmlTv()
        } catch (e: Exception) {
            // 至少返回空 XMLTV 壳
            """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE tv SYSTEM "xmltv.dtd">
<tv generator-info-name="tv-media-bridge">
  <channel id="cctv1"><display-name>CCTV1综合</display-name></channel>
</tv>
""".trimIndent()
        }
        val body = xml.toByteArray(Charsets.UTF_8)
        return newFixedLengthResponse(
            Response.Status.OK,
            "application/xml; charset=UTF-8",
            ByteArrayInputStream(body),
            body.size.toLong(),
        ).apply {
            addHeader("Cache-Control", "public, max-age=3600")
        }
    }

    private fun stateJson(): String {
        val ageMinutes = if (repository.lastSuccessAt == 0L) {
            -1L
        } else {
            (System.currentTimeMillis() - repository.lastSuccessAt) / 60_000L
        }
        return """
            {"running":true,"port":$listeningPort,
             "playlist":{"channels":${repository.channelCount},"lastSuccessAt":${repository.lastSuccessAt},"ageMinutes":$ageMinutes}}
        """.trimIndent().replace("\n", "")
    }

    private fun authorized(session: IHTTPSession): Boolean {
        val header = session.headers["authorization"] ?: return false
        if (!header.startsWith("Basic ", ignoreCase = true)) return false
        val decoded = runCatching {
            String(Base64.getDecoder().decode(header.substring(6).trim()), StandardCharsets.UTF_8)
        }.getOrNull() ?: return false
        val supplied = decoded.substringAfter(':', "")
        return MessageDigest.isEqual(
            supplied.toByteArray(StandardCharsets.UTF_8),
            password.toByteArray(StandardCharsets.UTF_8),
        )
    }

    private fun drainRequestBody(session: IHTTPSession) {
        val declared = session.headers["content-length"]?.toIntOrNull() ?: return
        if (declared <= 0) return
        val limit = minOf(declared, MAX_DRAIN_BYTES)
        val buffer = ByteArray(4096)
        var remaining = limit
        val input = session.inputStream
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size, remaining))
            if (read <= 0) break
            remaining -= read
        }
    }

    private fun html(body: String): Response =
        newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", body)
            .apply { addHeader("Cache-Control", "no-store") }

    private fun json(body: String): Response =
        newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", body)
            .apply { addHeader("Cache-Control", "no-store") }

    private fun text(status: Response.IStatus, body: String): Response =
        newFixedLengthResponse(status, "text/plain; charset=utf-8", body)

    private fun unauthorized(): Response =
        text(Response.Status.UNAUTHORIZED, "需要登录\n")
            .apply { addHeader("WWW-Authenticate", "Basic realm=\"tv-media-bridge\"") }

    private fun methodNotAllowed(): Response =
        text(Response.Status.METHOD_NOT_ALLOWED, "method not allowed\n")

    private fun escape(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")

    /** 解析 application/x-www-form-urlencoded 请求体。 */
    private fun parseFormBody(body: String): Map<String, String> {
        if (body.isBlank()) return emptyMap()
        return body.split("&").mapNotNull { pair ->
            val idx = pair.indexOf("=")
            if (idx <= 0) return@mapNotNull null
            val key = java.net.URLDecoder.decode(pair.substring(0, idx), "UTF-8")
            val value = java.net.URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
            key to value
        }.toMap()
    }

    private companion object {
        const val MAX_DRAIN_BYTES = 1 shl 20
    }
}
