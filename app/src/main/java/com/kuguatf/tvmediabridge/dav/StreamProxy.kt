package com.kuguatf.tvmediabridge.dav

import com.kuguatf.tvmediabridge.cloud.StreamTarget
import fi.iki.elonen.NanoHTTPD
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 代理流转发（M3 核心）。把 [StreamTarget.Proxied] 的字节拉到我们这边，再吐给客户端，
 * 并**透传 Range**——这是「4K 片源拖动进度条不卡死、不断流」的实现关键
 * （design.md M3 验收 + 已知风险：夸克直链不保证 Range，必须我们代理）。
 *
 * 契约（design.md 契约细节 4、spec 用户故事 6/7/8）：
 * - HEAD 与 GET 的 Content-Length 一致：HEAD 只回头不回体，长度用上游总长度。
 * - Range 请求：我们把 Range 透传给上游，拿 206 原样回吐（Content-Range 也透传）。
 * - 区间非法：上游回 416，我们原样回吐。
 *
 * 注意：上游 Range 行为未实测的网盘（如夸克）若回 200（忽略 Range），我们也按 200 吐，
 * 客户端会自行从头播——不会卡死。真要精确拖动需上游支持 Range，那是挂载点实测的事。
 */
object StreamProxy {

    /**
     * @param target Proxied 目标
     * @param rangeHeader 客户端请求的 `Range` 头（可能为 null = 全量）
     * @param isHead 是否 HEAD 请求（不回实体体）
     */
    fun proxy(target: StreamTarget.Proxied, rangeHeader: String?, isHead: Boolean): NanoHTTPD.Response {
        val conn = (URL(target.url).openConnection() as HttpURLConnection).apply {
            requestMethod = if (isHead) "HEAD" else "GET"
            connectTimeout = 10_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            // 透传 target.headers（如 UA/Cookie）
            target.headers.forEach { (k, v) -> setRequestProperty(k, v) }
            // 透传客户端 Range
            if (rangeHeader != null) setRequestProperty("Range", rangeHeader)
        }

        val code = conn.responseCode
        // 上游错误：透传状态码 + 简短错误体
        if (code !in 200..299) {
            return NanoHTTPD.newFixedLengthResponse(
                NanoHTTPD.Response.Status.lookup(code) ?: NanoHTTPD.Response.Status.INTERNAL_ERROR,
                "application/octet-stream",
                "",
            ).apply {
                addHeader("Content-Length", "0")
            }
        }

        val contentType = conn.contentType ?: "application/octet-stream"
        val contentLength = conn.getHeaderField("Content-Length") ?: "-1"
        val contentRange = conn.getHeaderField("Content-Range")

        // HEAD：只回头，不回体（契约 4：HEAD/GET 的 Content-Length 一致）
        if (isHead) {
            return NanoHTTPD.newFixedLengthResponse(
                statusFor(code, contentRange), contentType, "",
            ).apply {
                addHeader("Content-Length", contentLength)
                if (contentRange != null) addHeader("Content-Range", contentRange)
                addHeader("Accept-Ranges", "bytes")
            }
        }

        // GET：流式转发上游字节
        val stream: InputStream? = conn.inputStream
        return NanoHTTPD.newFixedLengthResponse(
            statusFor(code, contentRange), contentType, stream, contentLength.toLongOrNull() ?: 0L,
        ).apply {
            if (contentRange != null) addHeader("Content-Range", contentRange)
            addHeader("Accept-Ranges", "bytes")
        }
    }

    /** 上游 206 → 我们也 206；否则 200。 */
    private fun statusFor(code: Int, contentRange: String?): NanoHTTPD.Response.Status =
        if (code == 206 || contentRange != null) NanoHTTPD.Response.Status.PARTIAL_CONTENT
        else NanoHTTPD.Response.Status.OK
}
