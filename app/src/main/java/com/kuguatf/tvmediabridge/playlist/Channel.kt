package com.kuguatf.tvmediabridge.playlist

/**
 * 清单里的一个**频道**。`attrs` 保存 `#EXTINF` 上除已知键之外的所有属性，
 * 输出时原样带回，避免丢 `catchup`、`tvg-shift` 这类播放器会用的字段。
 */
data class Channel(
    val name: String,
    val url: String,
    val group: String? = null,
    val tvgId: String? = null,
    val tvgName: String? = null,
    val tvgLogo: String? = null,
    val attrs: Map<String, String> = emptyMap(),
    val source: String = "",
)
