package com.kuguatf.tvmediabridge.cloud.yangshipin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TDD: 验证 HLS 清单相对路径补全逻辑。
 * 代理模式下，播放器看到的清单 URL 是 /ysp/cctv1，
 * 不知道分片在哪个 CDN 上，必须把相对路径补全成绝对路径。
 */
class YspApiTest {

    private val manifest = """
#EXTM3U
#EXT-X-VERSION:3
#EXT-X-MEDIA-SEQUENCE:1787208573
#EXT-X-TARGETDURATION:5
#EXTINF:5.000,
2029797203-1787208573.ts?key=abc
#EXTINF:5.000,
2029797203-1787208574.ts?key=abc
#EXT-X-ENDLIST
    """.trimIndent()

    private val baseUrl = "https://live-dtocnc-cdn.ysp.cctv.cn/live/2029797203/playlist.m3u8"

    @Test
    fun `相对路径补全为绝对路径`() {
        val result = YspApi.resolveRelativePaths(manifest, baseUrl)
        // 分片行应该被补全
        assertTrue(result.contains("https://live-dtocnc-cdn.ysp.cctv.cn/live/2029797203/2029797203-1787208573.ts"))
        assertTrue(result.contains("https://live-dtocnc-cdn.ysp.cctv.cn/live/2029797203/2029797203-1787208574.ts"))
    }

    @Test
    fun `注释行原样保留`() {
        val result = YspApi.resolveRelativePaths(manifest, baseUrl)
        assertTrue(result.contains("#EXTM3U"))
        assertTrue(result.contains("#EXT-X-VERSION:3"))
        assertTrue(result.contains("#EXT-X-TARGETDURATION:5"))
    }

    @Test
    fun `已有绝对路径不变`() {
        val manifestWithAbsolute = """
#EXTM3U
#EXTINF:5.000,
https://other-cdn.example.com/live/segment.ts?key=abc
        """.trimIndent()
        val result = YspApi.resolveRelativePaths(manifestWithAbsolute, baseUrl)
        // 绝对路径不被覆盖
        assertTrue(result.contains("https://other-cdn.example.com/live/segment.ts"))
    }

    @Test
    fun `空行原样保留`() {
        val manifestWithEmpty = "#EXTM3U\n\n#EXTINF:5.000,\nsegment.ts\n"
        val result = YspApi.resolveRelativePaths(manifestWithEmpty, baseUrl)
        // 空行和注释行不被补全
        assertTrue(result.startsWith("#EXTM3U\n\n#EXTINF:5.000,\nhttps://"))
    }

    @Test
    fun `多行清单行数不变`() {
        val result = YspApi.resolveRelativePaths(manifest, baseUrl)
        // 每一行要么被补全，要么原样保留，行数应一致
        val originalLines = manifest.lines().size
        val resolvedLines = result.lines().size
        assertEquals(originalLines, resolvedLines)
    }
}
