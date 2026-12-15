package com.kuguatf.tvmediabridge.cloud.yangshipin

import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * 央视频官方节目单（EPG）。
 *
 * 接口：https://capi.yangshipin.cn/api/yspepg/program/<livePid>/<YYYYMMDD>
 * 返回 protobuf 二进制，不需登录、不需签名。
 *
 * protobuf 结构：
 *   顶层 field 2 (repeated message) = 节目条目
 *     节目 field 2 (string)  = 节目名
 *     节目 field 3 (uint32)  = 开始 unix 秒
 *     节目 field 4 (uint32)  = 结束 unix 秒
 */
object YspEpg {

    private const val EPG_API = "https://capi.yangshipin.cn/api/yspepg/program/"
    private const val MAX_BYTES = 512 * 1024
    private const val TIMEOUT_MS = 10_000
    /** EPG 并发拉取路数。8 路平衡冷启动 TLS 握手并行度与央视频 CDN 限流风险。 */
    private const val EPG_CONCURRENCY = 8

    /** 服务端 XMLTV 缓存 TTL：1 小时。EPG 节目单变化频率低，避免每次 /epg.xml 都重拉 126 次。 */
    private const val CACHE_TTL_MS = 60 * 60 * 1000L

    @Volatile
    private var cachedXml: String? = null
    @Volatile
    private var cachedAt: Long = 0L
    /** 防并发后台刷新：过期后多个请求同时到达时，只触发一次后台拉取。 */
    @Volatile
    private var isRefreshing: Boolean = false

    data class Programme(
        val title: String,
        val start: Long,  // unix 秒
        val stop: Long,  // unix 秒
    )

    data class ChannelEpg(
        val channelId: String,   // ysp 短标识（如 cctv13）
        val displayName: String,
        val livePid: String,
        val programmes: List<Programme>,
    )

    // ── protobuf 解析 ──────────────────────────────────────────

    private fun readVarint(input: ByteArrayInputStream): Long {
        var value = 0L
        var scale = 1L
        while (true) {
            val byte = input.read()
            if (byte < 0) throw IllegalArgumentException("protobuf 数据被截断")
            value += (byte and 0x7f).toLong() * scale
            if (byte and 0x80 == 0) return value
            scale *= 128
            if (scale > (1L shl 56)) throw IllegalArgumentException("protobuf 格式异常")
        }
    }

    /** 解析一层 protobuf 字段，返回 (fieldNumber, wireType, value) 列表。 */
    private fun readFields(buf: ByteArray): List<Triple<Int, Int, Any>> {
        val input = ByteArrayInputStream(buf)
        val fields = ArrayList<Triple<Int, Int, Any>>()
        while (input.available() > 0) {
            val tag = readVarint(input).toInt()
            val field = tag / 8
            val wire = tag % 8
            when (wire) {
                0 -> {  // varint
                    val value = readVarint(input)
                    fields.add(Triple(field, wire, value))
                }
                2 -> {  // length-delimited
                    val length = readVarint(input).toInt()
                    val data = ByteArray(length)
                    input.read(data, 0, length)
                    fields.add(Triple(field, wire, data))
                }
                1 -> {  // 64-bit
                    val data = ByteArray(8)
                    input.read(data, 0, 8)
                    fields.add(Triple(field, wire, data))
                }
                5 -> {  // 32-bit
                    val data = ByteArray(4)
                    input.read(data, 0, 4)
                    fields.add(Triple(field, wire, data))
                }
                else -> throw IllegalArgumentException("protobuf 未知 wire type: $wire")
            }
        }
        return fields
    }

    /** 从 protobuf 字节数组解码节目列表。 */
    fun decodeProgrammes(buf: ByteArray): List<Programme> {
        val programmes = ArrayList<Programme>()
        for ((field, _, value) in readFields(buf)) {
            if (field != 2 || value !is ByteArray) continue
            var title = ""
            var start = 0L
            var stop = 0L
            for ((inner, _, v) in readFields(value)) {
                when (inner) {
                    2 -> if (v is ByteArray) title = String(v, Charsets.UTF_8).trim()
                    3 -> if (v is Long) start = v
                    4 -> if (v is Long) stop = v
                }
            }
            if (title.isNotEmpty() && start > 0 && stop > start) {
                programmes.add(Programme(title, start, stop))
            }
        }
        return programmes
    }

    // ── 网络请求 ──────────────────────────────────────────────

    /** 拉取某频道某一天（YYYYMMDD）的节目单，404 返回空列表。 */
    fun fetchProgrammes(livePid: String, day: String): List<Programme> {
        if (!livePid.matches(Regex("^\\d{1,16}$"))) return emptyList()
        if (!day.matches(Regex("^\\d{8}$"))) return emptyList()

        val conn = (URL("$EPG_API$livePid/$day").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("User-Agent", "Mozilla/5.0")
            setRequestProperty("Accept", "application/x-protobuf, */*")
        }

        return try {
            val code = conn.responseCode
            if (code == 404) return emptyList()
            if (code != 200) return emptyList()

            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.size > MAX_BYTES) return emptyList()
            decodeProgrammes(bytes).sortedBy { it.start }
        } catch (_: Exception) {
            emptyList()
        } finally {
            conn.disconnect()
        }
    }

    // ── XMLTV 生成 ─────────────────────────────────────────────

    private val xmltvDateFormat = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("Asia/Shanghai")
    }

    /**
     * 为所有内置央视频道拉取节目单（今天+明天），生成 XMLTV 格式 XML。
     *
     * Stale-while-revalidate 缓存策略：
     * - 缓存命中且未过期 → 直接返回（<50ms）
     * - 缓存过期但有旧值 → 立即返回旧值，同时后台异步刷新（用户不等 4s 拉取）
     * - 无缓存（冷启动）→ 同步拉取一次（E03 已把这场景推到启动后台预热）
     *
     * 并发拉取：126 个 (频道, 天) 组合是独立 HTTP GET，用 Semaphore 限并发（8 路）。
     *
     * @return XMLTV 格式字符串
     */
    fun generateXmlTv(): String {
        val now = System.currentTimeMillis()
        cachedXml?.let { xml ->
            if (now - cachedAt < CACHE_TTL_MS) {
                // 命中且新鲜，直接返回
                return xml
            }
            // 缓存过期但有旧值：stale-while-revalidate
            // 立即返回旧值，后台异步刷新。用 isRefreshing 防并发触发多次拉取。
            if (!isRefreshing) {
                isRefreshing = true
                Thread({
                    try {
                        val fresh = fetchAllXmlTv()
                        cachedXml = fresh
                        cachedAt = System.currentTimeMillis()
                    } catch (_: Throwable) {
                        // 后台刷新失败：保留旧缓存，等下次请求再试（stale 仍可播）
                    } finally {
                        isRefreshing = false
                    }
                }).apply { isDaemon = true }.start()
            }
            return xml
        }
        // 无缓存：冷启动同步拉取（理论上 E03 预热后不会走到这）
        return fetchAllXmlTv()
    }

    /** 真正的拉取逻辑（从 generateXmlTv 抽出，供同步/异步两条路径复用）。 */
    private fun fetchAllXmlTv(): String {
        val now = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"))
        val dayFormat = SimpleDateFormat("yyyyMMdd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("Asia/Shanghai")
        }

        val today = dayFormat.format(now.time)
        val tomorrow = now.clone().let {
            (it as Calendar).add(Calendar.DAY_OF_YEAR, 1)
            dayFormat.format(it.time)
        }

        // 并发拉取所有 (频道, 天) 组合的节目单
        val semaphore = java.util.concurrent.Semaphore(EPG_CONCURRENCY)
        val executor = java.util.concurrent.Executors.newFixedThreadPool(EPG_CONCURRENCY)
        val results = mutableMapOf<String, Pair<List<Programme>, List<Programme>>>()
        val latch = java.util.concurrent.CountDownLatch(YspChannels.ALL.size)

        for (ch in YspChannels.ALL) {
            executor.submit {
                semaphore.acquire()
                try {
                    val todayProg = fetchProgrammes(ch.livePid, today)
                    val tomorrowProg = fetchProgrammes(ch.livePid, tomorrow)
                    synchronized(results) {
                        results[ch.id] = todayProg to tomorrowProg
                    }
                } finally {
                    semaphore.release()
                    latch.countDown()
                }
            }
        }
        latch.await()
        executor.shutdown()

        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<!DOCTYPE tv SYSTEM \"xmltv.dtd\">\n")
        sb.append("<tv generator-info-name=\"tv-media-bridge\" source-info-name=\"yangshipin\">\n")

        // 先输出 channel 声明
        for (ch in YspChannels.ALL) {
            sb.append("  <channel id=\"").append(ch.id).append("\">\n")
            sb.append("    <display-name>").append(escapeXml(ch.name)).append("</display-name>\n")
            sb.append("  </channel>\n")
        }

        // 再输出 programme（保持原频道顺序）
        for (ch in YspChannels.ALL) {
            val (todayProg, tomorrowProg) = results[ch.id] ?: (emptyList<Programme>() to emptyList<Programme>())
            for (prog in todayProg) {
                appendProgramme(sb, ch.id, prog)
            }
            for (prog in tomorrowProg) {
                appendProgramme(sb, ch.id, prog)
            }
        }

        sb.append("</tv>\n")
        val xml = sb.toString()
        cachedXml = xml
        cachedAt = System.currentTimeMillis()
        return xml
    }

    private fun appendProgramme(sb: StringBuilder, channelId: String, prog: Programme) {
        val startStr = xmltvDateFormat.format(java.util.Date(prog.start * 1000))
        val stopStr = xmltvDateFormat.format(java.util.Date(prog.stop * 1000))
        sb.append("  <programme start=\"").append(startStr)
        sb.append("\" stop=\"").append(stopStr)
        sb.append("\" channel=\"").append(channelId).append("\">\n")
        sb.append("    <title>").append(escapeXml(prog.title)).append("</title>\n")
        sb.append("  </programme>\n")
    }

    private fun escapeXml(s: String): String {
        return s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }
}
