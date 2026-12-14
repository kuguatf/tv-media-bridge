package com.kuguatf.tvmediabridge.playlist

/** 输出**聚合清单**：保留 `tvg-id` / `tvg-logo` / `group-title` 与其它未知属性，UTF-8，无 BOM。 */
object M3uWriter {

    private val KNOWN = setOf("tvg-id", "tvg-name", "tvg-logo", "group-title")

    fun render(channels: List<Channel>): String {
        val builder = StringBuilder("#EXTM3U\n")
        for (channel in channels) {
            builder.append("#EXTINF:-1")
            channel.tvgId?.let { builder.append(" tvg-id=\"").append(it).append('"') }
            channel.tvgLogo?.let { builder.append(" tvg-logo=\"").append(it).append('"') }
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
