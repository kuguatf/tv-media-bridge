package com.kuguatf.tvmediabridge.playlist

import com.kuguatf.tvmediabridge.cloud.yangshipin.YspChannels
import com.kuguatf.tvmediabridge.config.PlaylistSourceConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class RefreshResult(
    val success: Boolean,
    val channels: Int,
    val message: String,
)

/**
 * 拉取全部**订阅源** → 解析 → 两趟归并 → 落地快照。
 *
 * 「解析出 ≥1 个频道」才算成功（ADR 0006）：一次源站错误页不能把好快照冲掉。
 *
 * 内置央视频源始终合并进来（无需用户配置），URL 指向 /ysp/<id>，
 * 由 HttpServer 在播放时动态取票 302 重定向。
 */
class PlaylistAggregator(
    private val fetcher: HttpFetcher,
    private val repository: PlaylistRepository,
    private val includeYangshipin: Boolean = true,
    /** 本机服务的 base URL（如 http://192.168.31.125:8080），用于把 /ysp/ 相对地址转成绝对地址。 */
    private val selfBaseUrl: String = "",
) {

    suspend fun refresh(sources: List<PlaylistSourceConfig>): RefreshResult = withContext(Dispatchers.IO) {
        val collected = ArrayList<Channel>()
        var failed = 0

        // 内置央视频道（不依赖外部订阅）
        if (includeYangshipin) {
            collected.addAll(buildYangshipinChannels())
        }

        for (source in sources) {
            val text = runCatching { fetcher.fetch(source.url, source.userAgent, source.referer) }
                .getOrNull()
            if (text == null) {
                failed++
                continue
            }
            val parsed = M3uParser.parse(text, source.name)
            if (parsed.isEmpty()) {
                failed++
                continue
            }
            collected.addAll(parsed)
        }

        if (collected.isEmpty() && sources.isEmpty()) {
            return@withContext RefreshResult(false, 0, "未配置订阅源，且内置源为空")
        }

        val merged = mergeChannels(collected)
        if (merged.isEmpty()) {
            return@withContext RefreshResult(
                success = false,
                channels = repository.channelCount,
                message = "全部订阅源失败或解析出 0 个频道，继续供上一份快照",
            )
        }

        repository.store(merged)
        val note = if (failed > 0) "（$failed 个源失败）" else ""
        RefreshResult(true, merged.size, "刷新成功：${merged.size} 个频道$note")
    }

    /** 把内置央视频道表转成 Channel。 */
    private fun buildYangshipinChannels(): List<Channel> =
        YspChannels.ALL.mapIndexed { index, ch ->
            // 频道 URL：绝对地址优先，否则退化为相对路径
            // 加 .m3u8 后缀：电视播放器靠扩展名判断 HLS，无扩展名会被当成普通流无法解码
            val playUrl = if (selfBaseUrl.isNotEmpty()) "${selfBaseUrl}/ysp/${ch.id}.m3u8" else "/ysp/${ch.id}.m3u8"
            // 台标：走本机 /logo/<id> 缓存代理，避免直连央视频 CDN
            val logoUrl = if (selfBaseUrl.isNotEmpty() && YspChannels.logoFor(ch.livePid).isNotEmpty()) {
                "${selfBaseUrl}/logo/${ch.id}"
            } else {
                YspChannels.logoFor(ch.livePid).ifEmpty { null }
            }
            Channel(
                name = ch.name,
                url = playUrl,
                group = "央视频",
                tvgId = ch.id,
                tvgName = ch.name,
                tvgLogo = logoUrl,
                attrs = mapOf("tvg-chno" to (index + 1).toString()),
                source = "yangshipin",
            )
        }
}
