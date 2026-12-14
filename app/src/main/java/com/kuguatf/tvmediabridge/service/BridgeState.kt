package com.kuguatf.tvmediabridge.service

/** 服务进程与界面之间唯一的共享状态。界面只读，服务进程只写。 */
object BridgeState {
    @Volatile var running: Boolean = false
    @Volatile var port: Int = 8080
    @Volatile var channelCount: Int = 0
    @Volatile var sourceCount: Int = 0
    @Volatile var lastSuccessAt: Long = 0L
    @Volatile var lastMessage: String = ""
}
