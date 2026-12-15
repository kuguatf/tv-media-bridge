package com.kuguatf.tvmediabridge.playlist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M3uWriter 对齐后的输出格式测试。
 *
 * 保证：
 * - #EXTM3U 头带 catchup="none"
 * - tvg-name 正确输出
 * - tvg-chno 通过 attrs 原样输出
 * - 所有属性都带双引号
 */
class M3uWriterTest {

    @Test
    fun `EXTM3U 头不附加全局属性`() {
        val channels = listOf(
            Channel("CCTV1", "http://x/ysp/cctv1", group = "央视频", tvgId = "cctv1"),
        )
        val output = M3uWriter.render(channels)
        assertTrue(output.startsWith("#EXTM3U\n"))
    }

    @Test
    fun `每条都带 catchup=none`() {
        val channels = listOf(
            Channel("CCTV1", "http://x/1", tvgId = "cctv1"),
            Channel("CCTV2", "http://x/2", tvgId = "cctv2"),
        )
        val output = M3uWriter.render(channels)
        assertTrue(output.contains("#EXTINF:-1 tvg-id=\"cctv1\" catchup=\"none\""))
        assertTrue(output.contains("#EXTINF:-1 tvg-id=\"cctv2\" catchup=\"none\""))
    }

    @Test
    fun `tvg-name 正确输出`() {
        val channels = listOf(
            Channel("CCTV1综合", "http://x/ysp/cctv1", tvgId = "cctv1", tvgName = "CCTV1综合"),
        )
        val output = M3uWriter.render(channels)
        assertTrue(output.contains("tvg-name=\"CCTV1综合\""))
    }

    @Test
    fun `tvg-chno 通过 attrs 输出`() {
        val channels = listOf(
            Channel(
                name = "CCTV1综合",
                url = "http://x/ysp/cctv1",
                tvgId = "cctv1",
                tvgName = "CCTV1综合",
                tvgLogo = "http://x/logo/cctv1",
                group = "央视频",
                attrs = mapOf("tvg-chno" to "1"),
            ),
        )
        val output = M3uWriter.render(channels)
        assertTrue(output.contains("tvg-chno=\"1\""))
    }

    @Test
    fun `完整频道行格式正确`() {
        val channels = listOf(
            Channel(
                name = "CCTV13新闻",
                url = "http://192.168.31.125:8080/ysp/cctv13",
                group = "央视频",
                tvgId = "cctv13",
                tvgName = "CCTV13新闻",
                tvgLogo = "http://192.168.31.125:8080/logo/cctv13",
                attrs = mapOf("tvg-chno" to "14"),
            ),
        )
        val output = M3uWriter.render(channels)
        val lines = output.trim().split('\n')

        // 第一行：#EXTM3U 头
        assertEquals("#EXTM3U", lines[0])
        // 第二行：#EXTINF 属性行
        val extinf = lines[1]
        assertTrue(extinf.startsWith("#EXTINF:-1"))
        assertTrue(extinf.contains("tvg-id=\"cctv13\""))
        assertTrue(extinf.contains("tvg-name=\"CCTV13新闻\""))
        assertTrue(extinf.contains("tvg-logo=\"http://192.168.31.125:8080/logo/cctv13\""))
        assertTrue(extinf.contains("catchup=\"none\""))
        assertTrue(extinf.contains("group-title=\"央视频\""))
        assertTrue(extinf.contains("tvg-chno=\"14\""))
        assertTrue(extinf.endsWith(",CCTV13新闻"))
        // 第三行：URL
        assertEquals("http://192.168.31.125:8080/ysp/cctv13", lines[2])
    }

    @Test
    fun `没有 tvgName 时不输出该属性`() {
        val channels = listOf(
            Channel("CCTV1", "http://x/1", tvgId = "cctv1"),
        )
        val output = M3uWriter.render(channels)
        // 不应出现 tvg-name=
        assertTrue(!output.contains("tvg-name="))
    }

    @Test
    fun `多频道编号正确递增`() {
        val channels = (1..3).map { i ->
            Channel(
                name = "频道$i",
                url = "http://x/$i",
                attrs = mapOf("tvg-chno" to i.toString()),
            )
        }
        val output = M3uWriter.render(channels)
        assertTrue(output.contains("tvg-chno=\"1\""))
        assertTrue(output.contains("tvg-chno=\"2\""))
        assertTrue(output.contains("tvg-chno=\"3\""))
    }
}
