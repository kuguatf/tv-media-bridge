package com.kuguatf.tvmediabridge.dav

import com.kuguatf.tvmediabridge.cloud.RemoteEntry
import fi.iki.elonen.NanoHTTPD
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 只读 WebDAV 处理器。落实 design.md「契约细节」的前 5 条：
 *
 * 1. PROPFIND 请求体由上层 [HttpServer] drain 干净（keep-alive 下一个请求不被污染）。
 * 2. 未捕获异常由上层兜成 500（不把连接重置甩给客户端）。
 * 3. 自定义响应头只用 ASCII（中文说明放 body）。
 * 4. HEAD 与 GET 的 Content-Length 一致（这里 302 直连，无实体头，天然满足）。
 * 5. Depth:0 只回自身一条，不多带子项。
 *
 * 只读语义：不处理 PUT/MKCOL/MOVE/COPY/DELETE/LOCK——收到就 405。
 */
class DavHandler(
    private val vfs: VirtualFs,
    private val davBasePath: String = "/dav/",
) {

    /** 入口：根据 HTTP method 分发。返回 NanoHTTPD Response。 */
    suspend fun handle(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val method = session.method
        val path = session.uri ?: "/"
        val depth = session.headers["depth"] ?: "infinity"

        return when (method) {
            NanoHTTPD.Method.OPTIONS -> options()
            NanoHTTPD.Method.PROPFIND -> propfind(path, depth)
            NanoHTTPD.Method.GET, NanoHTTPD.Method.HEAD -> getOrHead(session, path, method == NanoHTTPD.Method.HEAD)
            else -> NanoHTTPD.newFixedLengthResponse(
                NanoHTTPD.Response.Status.METHOD_NOT_ALLOWED,
                "text/plain; charset=utf-8",
                "method not allowed (read-only WebDAV)\n",
            )
        }
    }

    // ---- OPTIONS ----

    private fun options(): NanoHTTPD.Response {
        val res = NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "text/plain", "")
        res.addHeader("DAV", "1,2")
        res.addHeader("Allow", "OPTIONS, GET, HEAD, PROPFIND")
        res.addHeader("Content-Length", "0")
        return res
    }

    // ---- PROPFIND ----

    private suspend fun propfind(urlPath: String, depth: String): NanoHTTPD.Response {
        val davPath = DavPath.fromUrlPath(urlPath)

        // /dav/ 根目录
        if (davPath == null) {
            val entries = vfs.rootEntries()
            // Depth:0 根只有自己；Depth:1 根 + 挂载点列表
            val responses = if (depth == "0") {
                listOf(multistatusForEntry(urlPath, rootSelf()))
            } else {
                listOf(multistatusForEntry(urlPath, rootSelf())) + entries.map {
                    multistatusForEntry(davUrl(it.ref), it)
                }
            }
            return multistatus(responses)
        }

        // 列出子条目
        val listResult = vfs.list(davPath)
        when (listResult) {
            is VirtualFs.Result.Error -> {
                return when (listResult.error) {
                    is VirtualFs.LookupError.NotFound -> notFound(listResult.error.message)
                    is VirtualFs.LookupError.Upstream -> upstreamError(listResult.error.cause)
                }
            }
            is VirtualFs.Result.Ok -> {
                val selfUrl = davUrl(davPath.toUrlPath())
                // Depth:0 只回自身；Depth:1/inf 回自身 + 子项
                val selfEntry = RemoteEntry(
                    name = davPath.mount,
                    ref = davPath.innerPath.ifBlank { davPath.mount },
                    isDir = true,
                    size = 0,
                    modifiedAt = 0,
                )
                val responses = if (depth == "0") {
                    listOf(multistatusForEntry(selfUrl, selfEntry))
                } else {
                    listOf(multistatusForEntry(selfUrl, selfEntry)) + listResult.entries.map {
                        multistatusForEntry(davUrl(davPath.join(it.name)), it)
                    }
                }
                return multistatus(responses)
            }
        }
    }

    // ---- GET / HEAD ----

    private suspend fun getOrHead(session: NanoHTTPD.IHTTPSession, urlPath: String, isHead: Boolean): NanoHTTPD.Response {
        val davPath = DavPath.fromUrlPath(urlPath)
            ?: return NanoHTTPD.newFixedLengthResponse(
                NanoHTTPD.Response.Status.OK,
                "text/html; charset=utf-8",
                "<html><body>WebDAV root. Use a WebDAV client.</body></html>",
            )

        val statResult = vfs.stat(davPath)
        when (statResult) {
            is VirtualFs.Result.Error -> {
                return when (statResult.error) {
                    is VirtualFs.LookupError.NotFound -> notFound(statResult.error.message)
                    is VirtualFs.LookupError.Upstream -> upstreamError(statResult.error.cause)
                }
            }
            is VirtualFs.Result.Ok -> {
                val entry = statResult.entries.first()
                if (entry.isDir) {
                    // 目录 GET：Kodi 一般用 PROPFIND 列目录，但浏览器/裸 GET 也要能看
                    val body = buildString {
                        append("<html><body><h1>").append(escapeHtml(entry.name)).append("</h1><ul>")
                        // 列子项（Depth:1 的 GET 变体）
                        when (val list = vfs.list(davPath)) {
                            is VirtualFs.Result.Ok -> list.entries.forEach { e ->
                                val link = davUrl(davPath.join(e.name))
                                append("<li><a href=\"").append(link).append("\">")
                                append(escapeHtml(e.name)).append(if (e.isDir) "/" else "")
                                append("</a></li>")
                            }
                            else -> append("<li>(无法列目录)</li>")
                        }
                        append("</ul></body></html>")
                    }
                    val res = NanoHTTPD.newFixedLengthResponse(
                        NanoHTTPD.Response.Status.OK, "text/html; charset=utf-8", body,
                    )
                    if (isHead) res.addHeader("Content-Length", body.toByteArray(Charsets.UTF_8).size.toString())
                    return res
                } else {
                    // 文件：按 StreamTarget 类型分流（ADR 0002）。
                    // - Direct：302 给客户端直链，字节不过我们。
                    // - Proxied：服务端转发字节并透传 Range（M3，夸克这种必须带凭证的）。
                    val resolved = vfs.resolve(davPath)
                    when (resolved) {
                        is VirtualFs.ResolveResult.Error -> {
                            return when (resolved.error) {
                                is VirtualFs.LookupError.NotFound -> notFound(resolved.error.message)
                                is VirtualFs.LookupError.Upstream -> upstreamError(resolved.error.cause)
                            }
                        }
                        is VirtualFs.ResolveResult.Ok -> {
                            val target = resolved.target
                            return when (target) {
                                is com.kuguatf.tvmediabridge.cloud.StreamTarget.Direct -> {
                                    NanoHTTPD.newFixedLengthResponse(
                                        NanoHTTPD.Response.Status.REDIRECT, "text/plain", "redirecting\n",
                                    ).apply {
                                        addHeader("Location", target.url)
                                        addHeader("Content-Length", "0")
                                    }
                                }
                                is com.kuguatf.tvmediabridge.cloud.StreamTarget.Proxied -> {
                                    val range = session.headers["range"]
                                    StreamProxy.proxy(target, range, isHead)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ---- 207 Multistatus 生成 ----

    private fun multistatus(responses: List<String>): NanoHTTPD.Response {
        val body = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
            append("<d:multistatus xmlns:d=\"DAV:\">")
            responses.forEach { append(it) }
            append("</d:multistatus>")
        }
        return NanoHTTPD.newFixedLengthResponse(
            NanoHTTPD.Response.Status.MULTI_STATUS,
            "application/xml; charset=utf-8",
            body,
        )
    }

    private fun multistatusForEntry(href: String, entry: RemoteEntry): String {
        val isDir = entry.isDir
        return buildString {
            append("<d:response>")
            append("<d:href>").append(escapeXml(href)).append("</d:href>")
            append("<d:propstat><d:prop>")
            append("<d:displayname>").append(escapeXml(entry.name)).append("</d:displayname>")
            append("<d:resourcetype>").append(if (isDir) "<d:collection/>" else "").append("</d:resourcetype>")
            if (!isDir && entry.size > 0) {
                append("<d:getcontentlength>").append(entry.size).append("</d:getcontentlength>")
            }
            if (entry.modifiedAt > 0) {
                append("<d:getlastmodified>").append(httpDate(entry.modifiedAt)).append("</d:getlastmodified>")
            }
            append("</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>")
            append("</d:response>")
        }
    }

    private fun rootSelf(): RemoteEntry = RemoteEntry(
        name = "",
        ref = "",
        isDir = true,
        size = 0,
        modifiedAt = 0,
    )

    // ---- 错误体（ASCII，契约 3：不放中文进自定义头） ----

    private fun notFound(message: String): NanoHTTPD.Response {
        // body 可以中文，但我们用英文错误码 + 简短中文，保证 latin-1 头不炸
        return NanoHTTPD.newFixedLengthResponse(
            NanoHTTPD.Response.Status.NOT_FOUND,
            "text/plain; charset=utf-8",
            "404 Not Found: $message\n",
        )
    }

    private fun upstreamError(cause: Throwable): NanoHTTPD.Response {
        // 503 可诊断错误体（ADR 0001：Cookie 过期要可诊断，不假装空目录）。
        // NanoHTTPD 2.3.1 没有 502 枚举值，用 503 表达「上游网盘暂时不可用」。
        return NanoHTTPD.newFixedLengthResponse(
            NanoHTTPD.Response.Status.SERVICE_UNAVAILABLE,
            "text/plain; charset=utf-8",
            "503 Upstream unavailable: ${cause::class.java.simpleName}: ${cause.message}\n",
        )
    }

    // ---- 工具 ----

    /** 把虚拟 ref 转成 /dav/... URL（中文 URL 编码）。 */
    private fun davUrl(ref: String): String {
        val parts = ref.trim('/').split('/').filter { it.isNotEmpty() }
        val encoded = parts.joinToString("/") { URLEncoder.encode(it, "UTF-8") }
        return davBasePath + encoded
    }

    private fun DavPath.toUrlPath(): String = if (innerPath.isBlank()) mount else "$mount/$innerPath"

    private fun DavPath.join(childName: String): String =
        if (innerPath.isBlank()) childName else "$innerPath/$childName"

    private fun httpDate(epochMillis: Long): String =
        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("GMT") }
            .format(Date(epochMillis))

    private fun escapeXml(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun escapeHtml(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
