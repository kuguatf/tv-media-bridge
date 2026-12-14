package com.kuguatf.tvmediabridge.playlist

import java.util.Locale

private val SUFFIX = Regex("(hd|fhd|uhd|高清|超清|蓝光|4k|8k|1080p|720p)$")
private val WHITESPACE = Regex("\\s+")

/**
 * 规范化频道名，作为**频道身份**的兜底键。必须是纯函数：它决定别名表，别名表决定去重。
 */
fun normalizeName(raw: String): String =
    raw.replace(WHITESPACE, "")
        .lowercase(Locale.ROOT)
        .replace(SUFFIX, "")

/**
 * 两趟归并（ADR 0005）：
 *   第一趟：用「同时有 tvg-id 和名字」的频道建 `名字 → id` 别名表；
 *   第二趟：`key = tvg-id ?: 别名表 ?: 规范化名字 ?: URL`，同键最多保留 [maxLines] 条线路。
 *
 * 单趟判断会让 `CCTV-1`（带 id）与 `CCTV1`（不带 id）各占一个键，各自吃满上限。
 */
fun mergeChannels(input: List<Channel>, maxLines: Int = 3): List<Channel> {
    val alias = HashMap<String, String>()
    for (channel in input) {
        val id = channel.tvgId ?: continue
        if (channel.name.isBlank()) continue
        alias.putIfAbsent(normalizeName(channel.name), id)
    }

    val seenUrls = HashSet<String>()
    val linesPerKey = HashMap<String, Int>()
    val merged = ArrayList<Channel>()

    for (channel in input) {
        if (channel.url.isBlank()) continue
        if (!seenUrls.add(channel.url)) continue

        val normalized = normalizeName(channel.name)
        val key = channel.tvgId
            ?: alias[normalized]
            ?: normalized.ifBlank { channel.url }

        val used = linesPerKey[key] ?: 0
        if (used >= maxLines) continue
        linesPerKey[key] = used + 1
        merged.add(channel)
    }
    return merged
}
