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
    companion object {
        /** 静态请求日志，HttpServer /dav/log 读取（调试用） */
        val davLog = StringBuilder()
    }

    /** 入口：根据 HTTP method 分发。返回 NanoHTTPD Response。 */
    suspend fun handle(session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val method = session.method
        val path = session.uri ?: "/"
        val depth = (session.headers["depth"] ?: "infinity").trim().lowercase()
        // 把请求写到静态日志（HttpServer /dav/log 读取）
        try {
            val line = "${java.util.Date()} $method $path Depth:$depth UA:${session.headers["user-agent"]}\n"
            synchronized(davLog) {
                davLog.append(line)
                // 只保留最近 500 行，防内存爆
                if (davLog.length > 50_000) {
                    davLog.delete(0, davLog.length - 40_000)
                }
            }
        } catch (_: Exception) {}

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

        // 关键：PROPFIND 要同时知道「这个 URL 是文件还是目录」。
        // 做法：list **父目录**（innerPath 去掉最后一段 fid），在返回的子项里匹配当前 fid，
        // 就能拿到 selfEntry 的真实 name/isDir/size；同时如果当前是目录，Depth:1 时再 list 它自己。
        val parentInnerPath = davPath.innerPath.trim('/').substringBeforeLast('/', "")
        val parentPath = if (parentInnerPath.isEmpty()) {
            // 当前是挂载点根（/dav/local），父目录就是它自身
            davPath
        } else {
            DavPath(mount = davPath.mount, innerPath = parentInnerPath)
        }
        val parentListResult = vfs.list(parentPath)
        when (parentListResult) {
            is VirtualFs.Result.Error -> {
                return when (parentListResult.error) {
                    is VirtualFs.LookupError.NotFound -> notFound(parentListResult.error.message)
                    is VirtualFs.LookupError.Upstream -> upstreamError(parentListResult.error.cause)
                }
            }
            is VirtualFs.Result.Ok -> {
                val selfUrl = davUrl(davPath.toUrlPath())
                val currentFid = davPath.innerPath.trim('/').substringAfterLast('/')
                // 在父目录子项里匹配当前 fid，拿到真实条目
                val selfEntry: RemoteEntry = parentListResult.entries.firstOrNull { it.ref == currentFid }
                    ?: RemoteEntry(
                        name = currentFid.ifBlank { davPath.mount },
                        ref = currentFid.ifBlank { davPath.mount },
                        // 匹配不到时，按扩展名猜：带常见媒体扩展名的当文件，否则当目录
                        isDir = !currentFid.contains('.'),
                        size = 0,
                        modifiedAt = 0,
                    )
                val responses = if (depth == "0" || !selfEntry.isDir) {
                    // Depth:0，或当前是文件：只回自身，不列子项
                    listOf(multistatusForEntry(selfUrl, selfEntry))
                } else {
                    // Depth:1 / infinity 且是目录：列它自己的子项
                    val children = vfs.list(davPath)
                    val childList = when (children) {
                        is VirtualFs.Result.Ok -> children.entries
                        else -> emptyList()
                    }
                    // DEBUG: 看 child.ref 到底是 fid 还是文件名
                    if (depth != "0") {
                        android.util.Log.d("DavHandler", "list($davPath) → ${childList.size} 项; 前3个: " +
                            childList.take(3).joinToString { "${it.name}(ref=${it.ref}, isDir=${it.isDir})" })
                    }
                    val baseResponses = mutableListOf(multistatusForEntry(selfUrl, selfEntry))
                    baseResponses += childList.map { child ->
                        // href 用文件名（URL编码）——和 AList 一致，爆米花按路径解析文件标题。
                        // VirtualFs.list()/resolve() 已支持逐层解析文件名路径（resolveFolderRef）。
                        val childPath = "${davPath.mount}/${davPath.join(child.name)}"
                        multistatusForEntry(davUrl(childPath), child)
                    }
                    // Depth:infinity：递归到足够深度，覆盖夸克典型布局
                    // /dav/local/影视分类/具体影视/季/视频文件（5 层）。
                    // 再深不递归，避免对网盘整棵树无限拉取。
                    if (depth == "infinity") {
                        collectRecursive(davPath, childList, baseResponses, remainingDepth = 4)
                    }
                    baseResponses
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
                                val childPath = "${davPath.mount}/${davPath.join(e.ref)}"
                                val link = davUrl(childPath)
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
                    // HEAD（isHead=true）：只返回元数据（Content-Length/Content-Type），
                    // 不调 resolve 拿播放直链——夸克免费账号对大文件 resolve 会抛 23018，
                    // 导致客户端导入时 HEAD 验证 503/500 而丢弃文件。
                    // 真 GET 才 resolve 拿流式 URL（ADR 0002）。
                    if (isHead) {
                        val res = NanoHTTPD.newFixedLengthResponse(
                            NanoHTTPD.Response.Status.OK,
                            contentTypeFor(entry.name) ?: "application/octet-stream",
                            "",
                        )
                        res.addHeader("Content-Length", entry.size.toString())
                        return res
                    }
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

    /**
     * 递归收集目录树，把每个条目追加到 [out]。
     * [remainingDepth] 是还要下钻的层数（0 = 不再下钻）。
     */
    private suspend fun collectRecursive(
        parent: DavPath,
        entries: List<RemoteEntry>,
        out: MutableList<String>,
        remainingDepth: Int,
    ) {
        if (remainingDepth <= 0) return
        for (entry in entries) {
            if (!entry.isDir) continue
            val childPath = DavPath(mount = parent.mount, innerPath = parent.join(entry.ref))
            val grandchildren = when (val g = vfs.list(childPath)) {
                is VirtualFs.Result.Ok -> g.entries
                else -> emptyList()
            }
            out += grandchildren.map { gc ->
                val gcUrlPath = "${childPath.mount}/${childPath.join(gc.name)}"
                multistatusForEntry(davUrl(gcUrlPath), gc)
            }
            collectRecursive(childPath, grandchildren, out, remainingDepth - 1)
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
        // WebDAV 规范：目录 href 必须带尾斜杠，否则严格客户端（如网易爆米花）会把它当文件，不再往下爬
        val hrefWithSlash = if (isDir && !href.endsWith("/")) "$href/" else href
        return buildString {
            append("<d:response>")
            append("<d:href>").append(escapeXml(hrefWithSlash)).append("</d:href>")
            append("<d:propstat><d:prop>")
            append("<d:displayname>").append(escapeXml(entry.name)).append("</d:displayname>")
            // 文件：自闭合空 resourcetype（标准写法），严格客户端才能正确识别为非 collection
            if (isDir) {
                append("<d:resourcetype><d:collection/></d:resourcetype>")
            } else {
                append("<d:resourcetype/>")
            }
            if (!isDir && entry.size > 0) {
                append("<d:getcontentlength>").append(entry.size).append("</d:getcontentlength>")
            }
            // 按扩展名补 getcontenttype：爆米花靠它判断是不是视频文件，缺失会被丢弃
            if (!isDir) {
                val ct = contentTypeFor(entry.name)
                if (ct != null) {
                    append("<d:getcontenttype>").append(escapeXml(ct)).append("</d:getcontenttype>")
                }
            }
            if (entry.modifiedAt > 0) {
                append("<d:getlastmodified>").append(httpDate(entry.modifiedAt)).append("</d:getlastmodified>")
            }
            // 补 getetag：爆米花请求里要这个属性，缺失可能被严格客户端丢弃
            append("<d:getetag>").append("\"").append(entry.ref.hashCode().toString(16)).append("\"</d:getetag>")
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

    /** 按文件名扩展名映射 MIME 类型。未知扩展名返回 null（不输出 getcontenttype）。 */
    private fun contentTypeFor(name: String): String? = when (name.substringAfterLast('.', "").lowercase()) {
        "mp4" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "avi" -> "video/x-msvideo"
        "mov" -> "video/quicktime"
        "ts" -> "video/mp2t"
        "flv" -> "video/x-flv"
        "pdf" -> "application/pdf"
        "png", "jpg", "jpeg" -> "image/${if (name.endsWith(".png", true)) "png" else "jpeg"}"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        else -> null
    }

    private fun escapeXml(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun escapeHtml(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
