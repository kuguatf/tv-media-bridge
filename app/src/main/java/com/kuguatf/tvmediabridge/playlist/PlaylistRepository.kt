package com.kuguatf.tvmediabridge.playlist

import com.kuguatf.tvmediabridge.util.writeAtomically
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 清单快照。刷新失败时继续供上一份（ADR 0006）—— 所以这里只管「存/取」，
 * 判断「这次算不算成功」是 [PlaylistAggregator] 的事。
 */
class PlaylistRepository(dir: File) {

    private val snapshotFile = File(dir, "playlist-snapshot.m3u")
    private val metaFile = File(dir, "playlist-meta.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Volatile
    var lastSuccessAt: Long = 0L
        private set

    @Volatile
    var channelCount: Int = 0
        private set

    @Volatile
    private var snapshot: ByteArray? = null

    init {
        restore()
    }

    fun snapshotBytes(): ByteArray? = snapshot

    fun store(channels: List<Channel>, now: Long = System.currentTimeMillis()) {
        val rendered = M3uWriter.render(channels)
        writeAtomically(snapshotFile, rendered.toByteArray(Charsets.UTF_8))
        writeAtomically(metaFile, json.encodeToString(Meta(now, channels.size)).toByteArray(Charsets.UTF_8))
        snapshot = rendered.toByteArray(Charsets.UTF_8)
        lastSuccessAt = now
        channelCount = channels.size
    }

    private fun restore() {
        if (snapshotFile.exists()) {
            // 资源上限：快照最多 5MB，防损坏或异常放大文件打爆内存
            snapshot = runCatching {
                val limit = 5 * 1024 * 1024
                snapshotFile.inputStream().use { s ->
                    val buf = ByteArray(4096)
                    val out = java.io.ByteArrayOutputStream()
                    var remaining = limit
                    while (remaining > 0) {
                        val n = s.read(buf, 0, minOf(buf.size, remaining))
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        remaining -= n
                    }
                    out.toByteArray()
                }
            }.getOrNull()
        }
        if (metaFile.exists()) {
            runCatching { json.decodeFromString<Meta>(metaFile.readText()) }.getOrNull()?.let { meta ->
                lastSuccessAt = meta.lastSuccessAt
                channelCount = meta.channelCount
            }
        }
    }

    @Serializable
    private data class Meta(val lastSuccessAt: Long, val channelCount: Int)
}
