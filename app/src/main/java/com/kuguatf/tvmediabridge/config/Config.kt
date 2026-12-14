package com.kuguatf.tvmediabridge.config

import kotlinx.serialization.Serializable

/** 一条**订阅源**：外部 m3u 清单地址。 */
@Serializable
data class PlaylistSourceConfig(
    val name: String,
    val url: String,
    /** 打开后该源的频道地址被改写为 /relay?u=…（M1 只记录，不实现转发）。 */
    val relay: Boolean = false,
    val userAgent: String? = null,
    val referer: String? = null,
)

/**
 * 一个**挂载点**。kind: "webdav"（通用 WebDAV，M2）/ "quark"（Cookie，M3）。
 * credentials 只在对应 kind 下使用。
 */
@Serializable
data class MountConfig(
    val name: String,
    val kind: String = "webdav",
    /** 通用 WebDAV 根 URL，如 https://dav.jianguoyun.com/dav/ */
    val url: String = "",
    val username: String = "",
    val password: String = "",
    /** 夸克网盘 Cookie（整串，含 __puus）；webdav 挂载点不用。 */
    val cookie: String = "",
    val rootRef: String = "0",
    val forceProxy: Boolean = false,
)

@Serializable
data class Config(
    val port: Int = 8080,
    val password: String = "",
    val webdavAuthEnabled: Boolean = true,
    val autoStartOnBoot: Boolean = true,
    val refreshIntervalMinutes: Int = 360,
    val sources: List<PlaylistSourceConfig> = emptyList(),
    val mounts: List<MountConfig> = emptyList(),
)
