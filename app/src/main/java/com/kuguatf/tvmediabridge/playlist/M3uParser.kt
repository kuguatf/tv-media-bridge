package com.kuguatf.tvmediabridge.playlist

import java.util.Locale

/**
 * `#EXTINF` 解析。名字按**引号外的第一个逗号**切 —— 属性值里会有逗号，频道名里也会有，
 * 按最后一段 `","` 切会得到空名字，而空名字会让去重键退化成空串（见 ADR 0005）。
 */
object M3uParser {

    private val ATTR = Regex("([A-Za-z0-9_-]+)=\"([^\"]*)\"")

    fun parse(text: String, source: String = ""): List<Channel> {
        if (!isPlaylist(text)) return emptyList()

        val channels = ArrayList<Channel>()
        var pending: Pending? = null

        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue

            if (line.startsWith("#EXTINF", ignoreCase = true)) {
                pending = readExtInf(line)
                continue
            }
            if (line.startsWith("#")) continue

            val info = pending ?: continue
            val name = info.title
                .ifBlank { info.attrs["tvg-name"].orEmpty() }
                .ifBlank { line.substringAfterLast('/').substringBefore('?') }

            channels.add(
                Channel(
                    name = name,
                    url = line,
                    group = info.attrs["group-title"]?.takeIf { it.isNotBlank() },
                    tvgId = info.attrs["tvg-id"]?.takeIf { it.isNotBlank() },
                    tvgLogo = info.attrs["tvg-logo"]?.takeIf { it.isNotBlank() },
                    attrs = info.attrs,
                    source = source,
                ),
            )
            pending = null
        }
        return channels
    }

    /** 认 `#EXTM3U` 开头；BOM 与前后空白容错。非清单内容（比如源站返回的错误页）一律视为空。 */
    fun isPlaylist(text: String): Boolean =
        text.trimStart('\uFEFF', ' ', '\t', '\r', '\n').startsWith("#EXTM3U", ignoreCase = true)

    /** 切成 (属性段, 频道名)。引号感知：值里的逗号不算分界。 */
    internal fun splitExtInf(line: String): Pair<String, String> {
        var inQuotes = false
        for (index in line.indices) {
            when (line[index]) {
                '"' -> inQuotes = !inQuotes
                ',' -> if (!inQuotes) return line.substring(0, index) to line.substring(index + 1).trim()
            }
        }
        return line to ""
    }

    private fun readExtInf(line: String): Pending {
        val (head, title) = splitExtInf(line)
        val attrs = LinkedHashMap<String, String>()
        ATTR.findAll(head).forEach { match ->
            attrs[match.groupValues[1].lowercase(Locale.ROOT)] = match.groupValues[2]
        }
        return Pending(title, attrs)
    }

    private data class Pending(val title: String, val attrs: Map<String, String>)
}
