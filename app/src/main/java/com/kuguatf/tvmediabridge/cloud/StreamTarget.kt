package com.kuguatf.tvmediabridge.cloud

/**
 * 一个远程文件可被**消费方**播放/下载的目标。
 *
 * - [Direct]：给消费方 302 到直链，字节不经过我们（省带宽）。
 * - [Proxied]：由我们服务端转发字节（必须带凭证/对端不支持 Range 时）。
 *
 * 两种模式对消费方的**对外 URL** 与 **Content-Length** 必须一致
 * （ADR 0002），模式切换不改变对外契约。
 */
sealed interface StreamTarget {
    val url: String
    val headers: Map<String, String>

    data class Direct(
        override val url: String,
        override val headers: Map<String, String> = emptyMap(),
    ) : StreamTarget

    data class Proxied(
        override val url: String,
        override val headers: Map<String, String> = emptyMap(),
    ) : StreamTarget
}
