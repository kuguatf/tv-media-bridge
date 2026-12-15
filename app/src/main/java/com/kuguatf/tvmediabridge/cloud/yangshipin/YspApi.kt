package com.kuguatf.tvmediabridge.cloud.yangshipin

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 央视频匿名取票接口（翻译自 akiralereal/iptv api.js）。
 *
 * 端点：GET https://bkliveinfo.ysp.cctv.cn/?<query>
 * 返回：{ iretcode: 0, playurl: "https://...m3u8", backurl_list: [...] }
 *
 * 注意：
 * - playurl 是短效的（vkey_renew_interval 14400s），但清单本身只有 3 个分片 3 秒滚动
 * - 主备 CDN 都要试，403 时换下一条
 * - UA 必须用 "qqlive"，Referer 必须用 "https://live.cctv.cn/"
 */
object YspApi {

    private const val API_URL = "https://bkliveinfo.ysp.cctv.cn/"
    private const val PLATFORM = "4330403"

    /** playurl 缓存有效期：15 分钟（远小于官方 vkey_renew_interval=4h，安全余量充足）。 */
    private const val CACHE_TTL_MS = 15 * 60 * 1000L

    /**
     * 403 冷却窗口：换票后主备 CDN 仍全部 403 = 本机出口正被官方限流。
     * 此后该频道 [FORBIDDEN_COOLDOWN_MS] 内直接回冷却错误、不再打官方——
     * 播放器失败后是毫秒级连环重试，每次重试要打 6~8 枪（缓存入口 + 两轮换票 × 主备），
     * 只会把限流越拖越久。取自 akiralereal/iptv 实测两天 1487 次 403 日志：
     * 同频道相邻两次失败 54% 间隔不到 1 秒，30 秒后再加长几乎不再多挡。
     */
    private const val FORBIDDEN_COOLDOWN_MS = 30 * 1000L

    /** 并发取票限制：防止切台风暴瞬间大量请求触发限流。 */
    private val ticketSemaphore = java.util.concurrent.Semaphore(3)

    private data class CacheEntry(
        val urls: PlayUrls,
        val cachedAt: Long,
    )

    /** 频道 → 缓存的 playurl。避免每次播放器刷清单都取票触发限流。 */
    private val playUrlCache = java.util.concurrent.ConcurrentHashMap<String, CacheEntry>()

    /** 频道 → 403 冷却截止时刻（epoch ms）。冷却期内不再向官方打请求。 */
    private val forbiddenCooldownUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private val UPSTREAM_HEADERS = mapOf(
        "Accept" to "application/vnd.apple.mpegurl,application/json,*/*",
        "Referer" to "https://live.cctv.cn/",
        "User-Agent" to "qqlive",
    )

    /** 只声明 H.264 能力，避免部分电视盒不支持 HEVC。 */
    private val H264_CAPABILITY = java.util.Base64.getEncoder().encodeToString(
        "H(30:1080,60:1080|30:1080,60:1080)".toByteArray(),
    ).trim()

    data class PlayUrls(
        val primary: String,
        val backups: List<String>,
    )

    /**
     * 为指定频道取播放地址。带 5 分钟缓存，避免每次播放器刷清单都取票触发限流。
     * 拉清单 403 时调用 [invalidateCache] 清除缓存并重新取票。
     */
    @Throws(Exception::class)
    fun requestPlayUrls(channel: YspChannel): PlayUrls {
        // 先查缓存
        playUrlCache[channel.id]?.let { entry ->
            if (System.currentTimeMillis() - entry.cachedAt < CACHE_TTL_MS) {
                return entry.urls
            }
        }
        // 缓存过期或不存在，用信号量限制并发取票（最多 3 个同时请求）
        ticketSemaphore.acquire()
        try {
            // 双重检查：可能在等待信号量时已被其他线程填充缓存
            playUrlCache[channel.id]?.let { entry ->
                if (System.currentTimeMillis() - entry.cachedAt < CACHE_TTL_MS) {
                    return entry.urls
                }
            }
            val urls = fetchPlayUrls(channel)
            playUrlCache[channel.id] = CacheEntry(urls, System.currentTimeMillis())
            return urls
        } finally {
            ticketSemaphore.release()
        }
    }

    /** 清除某频道的 playurl 缓存（403 时调用，触发下次重新取票）。 */
    fun invalidateCache(channel: YspChannel) {
        playUrlCache.remove(channel.id)
    }

    /**
     * 清单直出模式入口：为指定频道拉取 HLS 清单（m3u8 文本）。
     *
     * 返回 [PlayManifest]：原始清单文本 + 实际选中的 base URL（用于相对路径补全）。
     * 已处理多码率清单：自动取第一档后再拉取子清单。
     *
     * 调用方（HttpServer）把清单里相对分片路径补全为真实 CDN 绝对路径后直接返回，
     * 分片由播放器自己从央视频 CDN 拉取——app 不代理分片，避免 app 与播放器共享
     * 同一出口 IP 时 app 多打一枪吃掉播放器机会、触发 CDN 403。
     */
    @Throws(Exception::class)
    fun fetchPlayManifest(channel: YspChannel): PlayManifest {
        // 403 冷却期内：直接回冷却错误，不再向官方打请求（避免播放器毫秒级重试拖长限流）
        val cooledUntil = forbiddenCooldownUntil[channel.id]
        if (cooledUntil != null && System.currentTimeMillis() < cooledUntil) {
            val seconds = ((cooledUntil - System.currentTimeMillis()) / 1000L).coerceAtLeast(1)
            throw ForbiddenCooldownException("官方 CDN 刚回 403（疑似限流），冷却中，${seconds} 秒后再请求")
        }

        val urls = requestPlayUrls(channel)
        val all = listOf(urls.primary) + urls.backups

        val errors = mutableListOf<String>()
        var forbiddenCount = 0
        for (url in all) {
            val result = runCatching { fetchManifest(url, timeoutMs = 3_000) }
            if (result.isSuccess) {
                val manifest = result.getOrThrow()
                val variant = firstVariant(manifest, url)
                if (variant.isNotEmpty() && isOfficialMediaUrl(variant)) {
                    // 多码率清单：取第一档子清单
                    val subResult = runCatching { fetchManifest(variant, timeoutMs = 3_000) }
                    if (subResult.isSuccess) {
                        // 成功：解除该频道冷却
                        forbiddenCooldownUntil.remove(channel.id)
                        return PlayManifest(subResult.getOrThrow(), variant)
                    }
                    errors.add("${URL(variant).host}: 子清单拉取失败")
                    continue
                }
                forbiddenCooldownUntil.remove(channel.id)
                return PlayManifest(manifest, url)
            }
            val error = result.exceptionOrNull()
            if (error?.message?.contains("403") == true) forbiddenCount++
            errors.add("${URL(url).host}: ${error?.message ?: "unknown"}")
        }
        val allForbidden = all.isNotEmpty() && forbiddenCount == all.size
        if (allForbidden) {
            // 主备全 403 = 本机出口被限流：写入 30 秒冷却，期间不再打官方
            forbiddenCooldownUntil[channel.id] = System.currentTimeMillis() + FORBIDDEN_COOLDOWN_MS
        }
        throw Exception(
            buildString {
                append("主备 CDN 均不可用（").append(errors.joinToString("；")).append("）")
                if (allForbidden) append(" [全 403，可能被限流，已冷却 ${FORBIDDEN_COOLDOWN_MS / 1000}s]")
            }
        )
    }

    /** 403 冷却期内抛出的专用异常，便于上层区分「冷却中」与「真失败」。 */
    class ForbiddenCooldownException(message: String) : Exception(message)

    data class PlayManifest(
        val text: String,
        val baseUrl: String,
    )

    private fun fetchPlayUrls(channel: YspChannel): PlayUrls {
        val ticket = YspCKey.create(channel.channelId)
        val query = buildQuery(channel, ticket)
        val url = "$API_URL?$query"

        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 12_000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("User-Agent", "qqlive")
            setRequestProperty("Accept", "application/json")
        }

        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw Exception("HTTP $code")
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            val iretcode = json.optInt("iretcode", -1)
            if (iretcode != 0) {
                val errinfo = json.optString("errinfo", "未知错误")
                throw Exception("iretcode=$iretcode: $errinfo")
            }
            val playurl = json.optString("playurl", "").trim()
            if (playurl.isEmpty()) throw Exception("接口未返回 playurl")

            // 收集备用 URL
            val backups = mutableListOf<String>()
            json.optJSONArray("backurl_list")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i, "").trim()
                    if (item.isNotEmpty() && isOfficialMediaUrl(item)) backups.add(item)
                }
            }
            // 兼容字段 backurlList / backurl
            if (backups.isEmpty()) {
                json.optString("backurlList", "").trim().takeIf { it.isNotEmpty() }?.let {
                    backups.addAll(it.split(Regex("[;,]")).map { s -> s.trim() }.filter { s -> isOfficialMediaUrl(s) })
                }
            }
            if (backups.isEmpty()) {
                json.optString("backurl", "").trim().takeIf { it.isNotEmpty() }?.let {
                    backups.addAll(it.split(Regex("[;,]")).map { s -> s.trim() }.filter { s -> isOfficialMediaUrl(s) })
                }
            }

            return PlayUrls(playurl, backups)
        } finally {
            conn.disconnect()
        }
    }

    /** 从主/备 URL 列表中选出第一个能取到清单的。3 秒超时。 */
    fun selectWorkingManifest(urls: List<String>): String {
        val errors = mutableListOf<String>()
        var forbiddenCount = 0
        for (url in urls) {
            val result = runCatching { fetchManifest(url, timeoutMs = 3_000) }
            if (result.isSuccess) {
                // 如果是多码率清单，取第一档
                val manifest = result.getOrThrow()
                val variant = firstVariant(manifest, url)
                if (variant.isNotEmpty() && isOfficialMediaUrl(variant)) {
                    return fetchManifest(variant, timeoutMs = 3_000)
                }
                return manifest
            }
            val error = result.exceptionOrNull()
            if (error?.message?.contains("403") == true) forbiddenCount++
            errors.add("${URL(url).host}: ${error?.message ?: "unknown"}")
        }
        val allForbidden = urls.isNotEmpty() && forbiddenCount == urls.size
        throw Exception(
            buildString {
                append("主备 CDN 均不可用（").append(errors.joinToString("；")).append("）")
                if (allForbidden) append(" [全 403，可能被限流]")
            }
        )
    }

    /**
     * 把 HLS 清单里的相对路径补全为绝对路径。
     *
     * 代理模式下，播放器看到的清单 URL 是 /ysp/cctv1，
     * 不知道分片在哪个 CDN 上，所以必须把相对路径补全成绝对路径。
     */
    fun resolveRelativePaths(manifest: String, baseUrl: String): String {
        val base = URL(baseUrl)
        val lines = manifest.split(Regex("\r?\n"))
        val resolved = lines.map { line ->
            val trimmed = line.trim()
            // 注释行（#开头）原样保留
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                line
            } else {
                // 分片 URL：补全为绝对路径
                runCatching { URL(base, trimmed).toString() }.getOrDefault(line)
            }
        }
        return resolved.joinToString("\n")
    }

    private fun fetchManifest(url: String, timeoutMs: Int): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = true
            requestMethod = "GET"
            UPSTREAM_HEADERS.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw Exception("HTTP $code")
            }
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (!text.trimStart().startsWith("#EXTM3U")) {
                throw Exception("响应不是 HLS 清单")
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun firstVariant(manifest: String, baseUrl: String): String {
        val lines = manifest.split(Regex("\r?\n"))
        for (i in lines.indices) {
            if (!lines[i].trimStart().startsWith("#EXT-X-STREAM-INF")) continue
            for (j in i + 1 until lines.size) {
                val value = lines[j].trim()
                if (value.isEmpty() || value.startsWith("#")) continue
                return URL(URL(baseUrl), value).toString()
            }
        }
        return ""
    }

    private fun isOfficialMediaUrl(value: String): Boolean {
        return try {
            val url = URL(value)
            url.protocol == "https" && (
                url.host.endsWith(".cctv.cn") || url.host == "cctv.cn" ||
                url.host.endsWith(".ysp.cctv.cn") || url.host == "ysp.cctv.cn" ||
                url.host.endsWith(".cctv.com") || url.host == "cctv.com"
            )
        } catch (e: Exception) {
            false
        }
    }

    private fun buildQuery(channel: YspChannel, ticket: YspCKey.Ticket): String {
        val params = linkedMapOf(
            "atime" to "120",
            "livepid" to channel.livePid,
            "cnlid" to channel.channelId,
            "appVer" to "V8.22.1035.3031",
            "app_version" to "300090",
            "caplv" to "1",
            "cmd" to "2",
            "defn" to channel.defn,
            "device" to "iPhone",
            "encryptVer" to "4.2",
            "getpreviewinfo" to "0",
            "hevclv" to "0",
            "lang" to "zh-Hans_CN",
            "livequeue" to "0",
            "logintype" to "1",
            "nettype" to "1",
            "newnettype" to "1",
            "newplatform" to PLATFORM,
            "platform" to PLATFORM,
            "sdtfrom" to "v3021",
            "spacode" to "23",
            "spaudio" to "1",
            "spdemuxer" to "6",
            "spdrm" to "2",
            "spdynamicrange" to "1",
            "spflv" to "1",
            "spflvaudio" to "1",
            "sphdrfps" to "60",
            "sphttps" to "1",
            "spvcode" to H264_CAPABILITY,
            "spvideo" to "4",
            "stream" to "1",
            "system" to "1",
            "sysver" to "ios18.2.1",
            "uhd_flag" to "0",
            "cKey" to ticket.cKey,
            "guid" to ticket.guid,
            "fntick" to ticket.timestamp.toString(),
            "flowid" to ticket.flowId,
            "playbacktime" to "0",
        )
        return params.entries.joinToString("&") { (k, v) ->
            "$k=${URLEncoder.encode(v, "UTF-8")}"
        }
    }
}
