package com.kuguatf.tvmediabridge.playlist

import java.net.HttpURLConnection
import java.net.URL

/** 抓取**订阅源**。抽成接口是为了测试能塞假实现，而不是为了多态好玩。 */
fun interface HttpFetcher {
    fun fetch(url: String, userAgent: String?, referer: String?): String
}

class UrlFetcher(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 20_000,
) : HttpFetcher {

    override fun fetch(url: String, userAgent: String?, referer: String?): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("User-Agent", userAgent ?: DEFAULT_UA)
            setRequestProperty("Accept", "*/*")
            referer?.let { setRequestProperty("Referer", it) }
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code for $url")
            }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val DEFAULT_UA = "TvMediaBridge/0.1"
    }
}
