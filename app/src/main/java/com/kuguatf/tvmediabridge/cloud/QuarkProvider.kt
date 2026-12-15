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
        // 畸形数据：data 或 data.list 缺失时，抛错而不是静默返回空列表（避免把"接口坏了"伪装成"空目录"）
        val dataObj = obj["data"]?.jsonObject
            ?: throw IllegalStateException("quark list: missing data (fid=$fid)")
        val items = dataObj["list"] as? JsonArray
            ?: throw IllegalStateException("quark list: missing data.list (fid=$fid)")
        items.mapNotNull { el ->
            val o = el.jsonObject
            val fid2 = o["fid"]?.jsonPrimitive?.content
                ?: return@mapNotNull null  // 缺 fid 的坏条目跳过，不生成 ref="" 损坏项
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
        // 边界校验：空 ref 直接拦，不发请求（实测夸克会返 14001，但我们在系统边界就拦下）
        require(ref.isNotBlank()) { "quark resolve: ref must not be blank" }
        // 用播放接口而非下载接口：
        // - POST /1/clouddrive/file/download 免费账号有单文件大小限制（code=23018）
        // - POST /1/clouddrive/file/v2/play 返回转码后的流式 URL，带 Cookie 可直接拉流
        // 返回结构：data.video_list[0].video_info.url（super 清晰度）
        val body = httpPostJson(
            "https://drive-pc.quark.cn/1/clouddrive/file/v2/play?pr=ucpro&fr=pc&uc_param_str=",
            """{"fid":"$ref"}""",
        )
        val obj = json.parseToJsonElement(body).jsonObject
        checkQuarkOk(obj)
        // 畸形数据校验：video_list 必须存在且非空
        val dataObj = obj["data"]?.jsonObject
            ?: throw IllegalStateException("quark play: missing data (fid=$ref)")
        val videoList = dataObj["video_list"] as? JsonArray
            ?: throw IllegalStateException("quark play: missing video_list (fid=$ref)")
        val firstVideo = videoList.firstOrNull()?.jsonObject
            ?: throw QuarkBusinessException(400, 21005, "not video")
        val videoInfo = firstVideo["video_info"]?.jsonObject
            ?: throw IllegalStateException("quark play: missing video_info (fid=$ref)")
        val durl = videoInfo["url"]?.jsonPrimitive?.content
            ?: throw IllegalStateException("quark play: missing video_info.url (fid=$ref)")
        // 播放 URL 需要带 Cookie 才能访问（不带返回 412），走 Proxied 服务端转发
        StreamTarget.Proxied(url = durl, headers = mapOf("Cookie" to cookie))
    }

    // ---- 内部 ----

    private fun httpGet(url: String): String = request("GET", url, null)

    private fun httpPostJson(url: String, jsonBody: String): String = request("POST", url, jsonBody)

    /**
     * 统一的 HTTP 请求封装。做三件事：
     * 1. 错误分类：401/403 → Auth；5xx/429/超时 → Transient；其它非 2xx → 通用错误
     * 2. 读上限：MAX_BODY_BYTES 防畸形大响应打爆内存
     * 3. 超时包装：SocketTimeoutException → Transient（可退避重试）
     */
    private fun request(method: String, url: String, jsonBody: String?): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            instanceFollowRedirects = false
            if (jsonBody != null) doOutput = true
            setRequestProperty("Cookie", cookie)
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Referer", "https://pan.quark.cn/")
            setRequestProperty("Accept", "application/json, text/plain, */*")
            if (jsonBody != null) setRequestProperty("Content-Type", "application/json")
        }
        if (jsonBody != null) {
            conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
        }
        val code = try {
            conn.responseCode
        } catch (e: java.net.SocketTimeoutException) {
            throw QuarkTransientException("quark $method timeout after ${readTimeoutMs}ms", e)
        }
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        // 读上限：只读前 MAX_BODY_BYTES 字节，避免畸形大响应打爆内存
        // 注意：readNBytes 是 Java 9+ API，老 Android 不支持，用手动循环
        val text = stream?.use { s ->
            val buf = ByteArray(4096)
            val out = java.io.ByteArrayOutputStream()
            var remaining = MAX_BODY_BYTES
            while (remaining > 0) {
                val n = s.read(buf, 0, minOf(buf.size, remaining))
                if (n <= 0) break
                out.write(buf, 0, n)
                remaining -= n
            }
            out.toString(Charsets.UTF_8.name())
        } ?: ""
        return when {
            code == 401 || code == 403 ->
                throw QuarkAuthException("quark auth failed (HTTP $code). Cookie 已轮换/过期，请重贴 Cookie。")
            code == 429 ->
                throw QuarkTransientException("quark rate limited (HTTP 429)")
            code in 500..599 ->
                throw QuarkTransientException("quark upstream error (HTTP $code): ${text.take(200)}")
            code in 400..499 ->
                // 4xx 业务错误（如 400 "not video"）：让调用方自己 parse body 并经 checkQuarkOk 分类
                // 这里只把 body 返回，让上层 checkQuarkOk 识别 code 抛 QuarkBusinessException
                text
            else -> text
        }
    }

    private fun checkQuarkOk(obj: JsonObject) {
        val status = obj["status"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
        if (status == 200) return
        val code = obj["code"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
        val message = obj["message"]?.jsonPrimitive?.content ?: "unknown"
        // 只有 401/403 或 Cookie 失效类业务码才抛 QuarkAuthException
        // 实测业务码：14001=fid空, 21001=文件不存在, 21005=非视频, 23018=大小超限
        // 这些是调用方需要分支处理的错误，必须与 Auth 错误可区分
        val authCodes = setOf(15000, 401, 403)
        if (status in listOf(401, 403) || code in authCodes) {
            throw QuarkAuthException("quark auth failed status=$status code=$code: $message。Cookie 可能已轮换，请重贴。")
        }
        throw QuarkBusinessException(status, code, message)
    }

    private fun urlEncode(s: String): String = URLEncoder.encode(s, "UTF-8")

    companion object {
        private const val UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/157.0.0.0 Safari/537.36"
        /** 响应体读上限：JSON 错误页一般几 KB，1MB 足够且防畸形大响应打爆内存。 */
        private const val MAX_BODY_BYTES = 1 * 1024 * 1024
    }
}

/** 夸克凭据失效专用异常：上层兜成 503 并带「Cookie 过期」提示（spec 用户故事 32）。 */
class QuarkAuthException(message: String) : Exception(message)

/**
 * 夸克业务错误（非 Auth）。调用方需要分支处理：
 * - 14001 fid 为空
 * - 21001 文件不存在
 * - 21005 非视频文件
 * - 23018 单文件大小超限（免费账号）
 * 不可恢复，不自动重试。
 */
class QuarkBusinessException(val httpStatus: Int, val code: Int, message: String) :
    Exception("quark business error status=$httpStatus code=$code: $message")

/**
 * 瞬时故障：5xx / 429 / 超时。上层可退避重试。
 * 非幂等操作（如 POST play）不应自动重试，只在 list 等幂等操作上重试。
 */
class QuarkTransientException(message: String, cause: Throwable? = null) : Exception(message, cause)
