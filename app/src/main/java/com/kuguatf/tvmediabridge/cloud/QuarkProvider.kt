package com.kuguatf.tvmediabridge.cloud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 夸克网盘 provider（M3）。Cookie 鉴权 + web 接口。
 *
 * 接口参数来自真机抓包（2026-12）：
 * - 域名：drive-pc.quark.cn
 * - 列目录：GET /1/clouddrive/file/sort?...&pdir_fid=<fid>
 * - 文件类型判断：靠 "dir": true 字段（不是 file_type）
 *
 * 关键行为（spec 用户故事 32 / ADR 0001）：
 * - Cookie 过期/__puus 轮换失效时抛 [QuarkAuthException]，上层兜 503 带原因。
 * - [resolve] 返回 [StreamTarget.Proxied]：夸克直链带签名会过期，必须服务端转发。
 */
class QuarkProvider(
    private val cookie: String,
    private val rootFid: String = "5bafc313ca334e788572f156cd706b50",
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 20_000,
) : CloudProvider {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun list(folderRef: String): List<RemoteEntry> = withContext(Dispatchers.IO) {
        val fid = if (folderRef == "0" || folderRef.isBlank()) rootFid else folderRef
        val body = httpGet(
            "https://drive-pc.quark.cn/1/clouddrive/file/sort" +
                "?pr=ucpro&fr=pc&uc_param_str=" +
                "&pdir_fid=${urlEncode(fid)}" +
                "&_page=1&_size=100&_fetch_total=1&_fetch_sub_dirs=0" +
                "&_sort=file_type:asc,updated_at:desc&fetch_all_file=1&fetch_risk_file_name=1",
        )
        val obj = json.parseToJsonElement(body).jsonObject
        checkQuarkOk(obj)
        val items = obj["data"]?.jsonObject?.get("list") as? JsonArray ?: JsonArray(emptyList())
        items.map { el ->
            val o = el.jsonObject
            val fid2 = o["fid"]?.jsonPrimitive?.content ?: ""
            val name = o["file_name"]?.jsonPrimitive?.content ?: ""
            val isDir = o["dir"]?.jsonPrimitive?.content == "true"
            val size = o["size"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
            val updated = o["updated_at"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
            RemoteEntry(name = name, ref = fid2, isDir = isDir, size = size, modifiedAt = updated)
        }
    }

    override suspend fun stat(ref: String): RemoteEntry = withContext(Dispatchers.IO) {
        RemoteEntry(name = ref, ref = ref, isDir = false, size = 0, modifiedAt = 0)
    }

    override suspend fun resolve(ref: String): StreamTarget = withContext(Dispatchers.IO) {
        // 下载直链接口（待真机抓包确认，先用 file/download 占位）
        val body = httpGet(
            "https://drive-pc.quark.cn/1/clouddrive/file/download?pr=ucpro&fr=pc&uc_param_str=&fid=${urlEncode(ref)}",
        )
        val obj = json.parseToJsonElement(body).jsonObject
        checkQuarkOk(obj)
        val durl = obj["data"]?.jsonObject?.get("download_url")?.jsonPrimitive?.content
            ?: throw IllegalStateException("quark download: missing download_url (fid=$ref)")
        StreamTarget.Proxied(url = durl, headers = mapOf("Cookie" to cookie))
    }

    // ---- 内部 ----

    private fun httpGet(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            instanceFollowRedirects = false
            setRequestProperty("Cookie", cookie)
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Referer", "https://pan.quark.cn/")
            setRequestProperty("Accept", "application/json, text/plain, */*")
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        if (code == 401 || code == 403) {
            throw QuarkAuthException("quark auth failed (HTTP $code). Cookie 已轮换/过期，请重贴 Cookie。")
        }
        if (code !in 200..299) {
            throw IllegalStateException("quark http $code: ${text.take(200)}")
        }
        return text
    }

    private fun checkQuarkOk(obj: JsonObject) {
        val status = obj["status"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
        if (status != 200) {
            val message = obj["message"]?.jsonPrimitive?.content ?: "unknown"
            // 业务错误码 15000 通常是 Cookie 失效
            throw QuarkAuthException("quark 业务错误 status=$status: $message。Cookie 可能已轮换，请重贴。")
        }
    }

    private fun urlEncode(s: String): String = URLEncoder.encode(s, "UTF-8")

    companion object {
        private const val UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/157.0.0.0 Safari/537.36"
    }
}

/** 夸克凭据失效专用异常：上层兜成 503 并带「Cookie 过期」提示（spec 用户故事 32）。 */
class QuarkAuthException(message: String) : Exception(message)
