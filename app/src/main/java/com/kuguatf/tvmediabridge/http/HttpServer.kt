package com.kuguatf.tvmediabridge.http

import com.kuguatf.tvmediabridge.dav.DavHandler
import com.kuguatf.tvmediabridge.playlist.PlaylistRepository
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
    private val adminPage: () -> String = { "" },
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

        // /dav/** 走 WebDAV 处理器（M2）。认证可关（config.webdavAuthEnabled）。
        if (path == "/dav" || path.startsWith("/dav/")) {
            val handler = davHandler ?: return text(Response.Status.NOT_FOUND, "webdav not configured\n")
            if (davAuthEnabled && !authorized(session)) return unauthorized()
            return runBlocking { handler.handle(session) }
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
                else -> html(adminPage())
            }

            "/admin/api/config" -> when {
                !authorized(session) -> unauthorized()
                method != Method.POST -> methodNotAllowed()
                else -> {
                    // 表单参数由 NanoHTTPD 解析进 session.parms
                    val params = session.parms ?: emptyMap()
                    json("""{"ok":true,"message":"${escape(saveConfig(params))}"}""")
                }
            }

            "/admin/refresh" -> when {
                !authorized(session) -> unauthorized()
                method != Method.GET && method != Method.POST -> methodNotAllowed()
                else -> json("""{"ok":true,"message":"${escape(onRefresh())}"}""")
            }

            else -> text(Response.Status.NOT_FOUND, "not found\n")
        }
    }

    /**
     * 快照永远是「上一次成功的结果」，所以这里不返回 503、不返回空清单（ADR 0006）。
     * X-Snapshot-Age 让客户端和管理页都能看出清单有多旧。
     */
    private fun playlist(): Response {
        val body = repository.snapshotBytes() ?: "#EXTM3U\n".toByteArray(StandardCharsets.UTF_8)
        val ageSeconds = if (repository.lastSuccessAt == 0L) {
            -1L
        } else {
            (System.currentTimeMillis() - repository.lastSuccessAt) / 1000L
        }
        return newFixedLengthResponse(
            Response.Status.OK,
            "audio/x-mpegurl; charset=utf-8",
            ByteArrayInputStream(body),
            body.size.toLong(),
        ).apply {
            addHeader("X-Snapshot-Age", ageSeconds.toString())
            addHeader("X-Channel-Count", repository.channelCount.toString())
            addHeader("Cache-Control", "no-store")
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

    private companion object {
        const val MAX_DRAIN_BYTES = 1 shl 20
    }
}
