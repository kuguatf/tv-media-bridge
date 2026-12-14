package com.kuguatf.tvmediabridge.cloud

/**
 * 网盘里的一个条目（目录或文件）。
 * [ref] 是 provider 内部引用（如网盘文件 id 或相对路径），**不对外暴露**。
 */
data class RemoteEntry(
    val name: String,
    val ref: String,
    val isDir: Boolean,
    val size: Long,
    /** 修改时间的 epoch millis；未知时为 0。 */
    val modifiedAt: Long,
)
