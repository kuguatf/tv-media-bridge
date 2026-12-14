package com.kuguatf.tvmediabridge.cloud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Base64
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 通用 WebDAV 源（坚果云/群晖/Nextcloud 这类标准 WebDAV）。
 *
 * - 列目录：`PROPFIND Depth:1`，解析 207 multistatus。
 * - 文件目标：**直连模式**——把 Basic Auth 拼进直链 URL，让播放器自己拉，
 *   字节不经过我们（ADR 0002 的默认分支）。
 *
 * 注意：对外暴露的文件名必须是**解码后的原始 UTF-8**（spec 用户故事 12），
 * 不能是 `%E5%A4%A7` 这种转义形式。
 */
class WebDavProvider(
    private val baseUrl: String,           // 如 https://dav.jianguoyun.com/dav/
    private val username: String,
    private val password: String,
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 20_000,
) : CloudProvider {

    private val authHeader: String =
        "Basic " + Base64.getEncoder().encodeToString("$username:$password".toByteArray(Charsets.UTF_8))

    override suspend fun list(folderRef: String): List<RemoteEntry> = withContext(Dispatchers.IO) {
        val url = resolveUrl(folderRef)
        val doc = propfind(url, depth = "1")
        // Depth:1 会回自身一条，列子项时去掉。根的 folderRef="0"，但 wsgidav 返回的
        // 根 href="/" 算出来 ref 是 ""，所以「根」特判：ref 为空也去掉。
        parseMultistatus(doc, baseUrl = url)
            .filter { it.ref != folderRef && it.ref.isNotBlank() }
    }

    override suspend fun stat(ref: String): RemoteEntry = withContext(Dispatchers.IO) {
        val url = resolveUrl(ref)
        val doc = propfind(url, depth = "0")
        parseMultistatus(doc, baseUrl = url).firstOrNull()
            ?: throw IllegalStateException("404: $ref")
    }

    override suspend fun resolve(ref: String): StreamTarget {
        // 直连：Basic Auth 嵌进 URL，302 给播放器。坚果云直链支持 Range，所以默认直连即可。
        val decoded = URL(baseUrl)
        val directUrl = "${decoded.protocol}://$username:$password@${decoded.host}" +
            (if (decoded.port != -1 && decoded.port != decoded.defaultPort) ":${decoded.port}" else "") +
            decoded.path.trimEnd('/') + "/" + ref.trim('/')
        return StreamTarget.Direct(url = directUrl)
    }

    // ---- 内部 ----

    /** folderRef "0" → baseUrl；其它 → baseUrl + 相对路径（URL 编码）。 */
    private fun resolveUrl(folderRef: String): String {
        if (folderRef == "0" || folderRef.isBlank()) return baseUrl.trimEnd('/') + "/"
        val parts = folderRef.trim('/').split('/')
        val encoded = parts.joinToString("/") { URLEncoder.encode(it, "UTF-8") }
        return baseUrl.trimEnd('/') + "/" + encoded + "/"
    }

    private fun propfind(url: String, depth: String): Document {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            // HttpURLConnection.setRequestMethod 白名单了 HTTP 方法，PROPFIND 不在其中。
            // 用反射改私有 method 字段——WebDAV 客户端的标准 workaround。
            runCatching {
                val field = HttpURLConnection::class.java.getDeclaredField("method")
                field.isAccessible = true
                field.set(this, "PROPFIND")
            }.getOrElse {
                // 兜底：Android 上字段名可能不同，直接抛
                throw IllegalStateException("cannot set PROPFIND method via reflection", it)
            }
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            instanceFollowRedirects = false
            setRequestProperty("Authorization", authHeader)
            setRequestProperty("Depth", depth)
            setRequestProperty("Content-Type", "application/xml; charset=utf-8")
            doOutput = true
        }
        // 最小 propfind body：请求 displayname / getcontentlength / getlastmodified / resourcetype
        val body = """
            <?xml version="1.0" encoding="utf-8"?>
            <d:propfind xmlns:d="DAV:">
              <d:prop>
                <d:displayname/>
                <d:getcontentlength/>
                <d:getlastmodified/>
                <d:resourcetype/>
              </d:prop>
            </d:propfind>
        """.trimIndent()
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            ?: throw IllegalStateException("PROPFIND $code for $url")
        return stream.use { parseXml(it.readBytes()) }
    }

    private fun parseXml(bytes: ByteArray): Document {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        // 防 XXE：不同 XML parser 实现支持的 feature 不同，逐个 try，失败就跳过。
        // Android 内置 parser 不支持 disallow-doctype-decl，所以必须容错。
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        factory.setExpandEntityReferences(false)
        return factory.newDocumentBuilder().parse(bytes.inputStream())
    }

    /** 解析 207 multistatus，返回所有 response 条目。 */
    private fun parseMultistatus(doc: Document, baseUrl: String): List<RemoteEntry> {
        val out = ArrayList<RemoteEntry>()
        val responses = doc.getElementsByTagNameNS("DAV:", "response")
        for (i in 0 until responses.length) {
            val resp = responses.item(i) as? Element ?: continue
            val href = resp.getElementsByTagNameNS("DAV:", "href").item(0)?.textContent?.trim()
                ?: continue
            val prop = resp.getElementsByTagNameNS("DAV:", "prop").item(0) as? Element ?: continue

            val name = prop.getElementsByTagNameNS("DAV:", "displayname").item(0)?.textContent
                ?.takeIf { it.isNotBlank() }
                ?: href.substringAfterLast('/').decodeUrlComponent().ifBlank { href }

            val isDir = prop.getElementsByTagNameNS("DAV:", "resourcetype")
                .item(0)?.childNodes?.let { nodes ->
                    (0 until nodes.length).any { nodes.item(it).nodeType == Element.ELEMENT_NODE && nodes.item(it).localName == "collection" }
                } == true

            val size = prop.getElementsByTagNameNS("DAV:", "getcontentlength").item(0)
                ?.textContent?.trim()?.toLongOrNull() ?: 0L

            val modified = prop.getElementsByTagNameNS("DAV:", "getlastmodified").item(0)
                ?.textContent?.let { parseHttpDate(it) } ?: 0L

            // ref 是「相对 baseUrl 的路径」，不解码（URL 编码形态保留，resolve 时再用）
            val ref = hrefToRef(href, baseUrl)
            out.add(RemoteEntry(name = name, ref = ref, isDir = isDir, size = size, modifiedAt = modified))
        }
        return out
    }

    /** href 形如 https://host/dav/path/dir/ 或相对路径 /path/dir/ → 相对 ref "path/dir"。 */
    private fun hrefToRef(href: String, baseUrl: String): String {
        val basePath = URL(baseUrl).path.trim('/')
        // wsgidav 等服务器返回相对 href（"/电视剧/"），没有 protocol，不能直接 URL(href)。
        val hrefPath = if (href.contains("://")) {
            URL(href).path
        } else {
            // 相对路径：直接当 path
            if (href.startsWith("/")) href.substring(1) else href
        }
        val stripped = if (basePath.isNotEmpty() && hrefPath.startsWith("$basePath/")) {
            hrefPath.removePrefix("$basePath/")
        } else {
            hrefPath.trim('/')
        }
        return stripped.trim('/')
    }

    private fun parseHttpDate(value: String): Long = runCatching {
        java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("GMT") }
            .parse(value)?.time ?: 0L
    }.getOrDefault(0L)

    private fun String.decodeUrlComponent(): String =
        runCatching { java.net.URLDecoder.decode(this, "UTF-8") }.getOrDefault(this)

    // ByteArrayOutputStream 占位（保留 imports 以免 lint 未用）
    @Suppress("unused")
    private fun drain(conn: HttpURLConnection) {
        val buf = ByteArrayOutputStream()
        conn.inputStream?.use { it.copyTo(buf) }
    }
}
