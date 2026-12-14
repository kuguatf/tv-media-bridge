package com.kuguatf.tvmediabridge.playlist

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
 */
class PlaylistAggregator(
    private val fetcher: HttpFetcher,
    private val repository: PlaylistRepository,
) {

    suspend fun refresh(sources: List<PlaylistSourceConfig>): RefreshResult = withContext(Dispatchers.IO) {
        if (sources.isEmpty()) {
            return@withContext RefreshResult(false, 0, "未配置订阅源")
        }

        val collected = ArrayList<Channel>()
        var failed = 0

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
}
