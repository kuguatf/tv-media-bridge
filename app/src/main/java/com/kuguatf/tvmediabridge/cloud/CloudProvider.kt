package com.kuguatf.tvmediabridge.cloud

/**
 * 网盘抽象。只吐三种东西：列目录、单条元信息、可播放目标。
 *
 * 直连与代理的差别**不进入 provider**——由 http 层按挂载点配置在
 * [StreamTarget] 上做分流（ADR 0002、ADR 0001）。
 */
interface CloudProvider {
    /** 列出 [folderRef] 下的直接子条目（不递归）。[folderRef] 为 "0" 表示根。 */
    suspend fun list(folderRef: String): List<RemoteEntry>

    /** 取单条元信息。 */
    suspend fun stat(ref: String): RemoteEntry

    /** 解析一个文件为可播放目标。目录不应调用此方法。 */
    suspend fun resolve(ref: String): StreamTarget
}
