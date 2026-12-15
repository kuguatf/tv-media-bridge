package com.kuguatf.tvmediabridge.playlist

/**
 * 输出**聚合清单**：保留 `tvg-id` / `tvg-logo` / `group-title` 与其它未知属性，UTF-8，无 BOM。
 * 属性顺序对齐主流 IPTV 播放器期望：tvg-id → tvg-name → tvg-logo → catchup → group-title。
 */
object M3uWriter {

    // 已有独立 Channel 字段的属性，attrs 循环里跳过避免重复输出
    private val KNOWN = setOf("tvg-id", "tvg-name", "tvg-logo", "group-title", "catchup")

    /**
     * @param epgUrl EPG 节目单地址（如 http://192.168.31.125:8080/epg.xml），
     *               非空时写入 #EXTM3U 的 x-tvg-url 属性。
     */
    fun render(channels: List<Channel>, epgUrl: String = ""): String {
        val header = if (epgUrl.isNotEmpty()) {
            "#EXTM3U x-tvg-url=\"$epgUrl\"\n"
        } else {
            "#EXTM3U\n"
        }
        val builder = StringBuilder(header)
        for (channel in channels) {
            builder.append("#EXTINF:-1")
            channel.tvgId?.let { builder.append(" tvg-id=\"").append(it).append('"') }
            channel.tvgName?.let { builder.append(" tvg-name=\"").append(it).append('"') }
            channel.tvgLogo?.let { builder.append(" tvg-logo=\"").append(it).append('"') }
            // 全局声明本清单不支持回看（央视频直播不支持）
            builder.append(" catchup=\"none\"")
            channel.group?.let { builder.append(" group-title=\"").append(it).append('"') }
            channel.attrs.forEach { (key, value) ->
                if (key.lowercase() !in KNOWN) {
                    builder.append(' ').append(key).append("=\"").append(value).append('"')
                }
            }
            builder.append(',').append(channel.name).append('\n')
            builder.append(channel.url).append('\n')
        }
        return builder.toString()
    }
}
