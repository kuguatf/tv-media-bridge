package com.kuguatf.tvmediabridge.playlist

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 频道身份归并（ADR 0005）。这里的每个用例都对应一个已经踩过的坑：
 * 单趟判断会让同一频道各占一个键；空名字会让键退化成空串。
 */
class ChannelIdentityTest {

    @Test
    fun `规范化名字去空格、统一大小写、去掉画质后缀`() {
        assertEquals("湖南卫视", normalizeName("湖南卫视 HD"))
        assertEquals("湖南卫视", normalizeName("  湖南卫视 高清 "))
        assertEquals("cctv-1", normalizeName("CCTV-1 4K"))
    }

    @Test
    fun `没有 tvg-id 的频道靠别名表并入同一键`() {
        val channels = listOf(
            Channel("湖南卫视", "http://a/1", tvgId = "hunan"),
            Channel("湖南卫视", "http://a/2", tvgId = "hunan"),
            Channel("湖南卫视 HD", "http://b/1"),
            Channel("湖南卫视 高清", "http://b/2"),
        )

        val merged = mergeChannels(channels)

        // 前两条占 2 条线路，b/1 并进来是第 3 条，b/2 被截断。
        assertEquals(3, merged.size)
        assertEquals(listOf("http://a/1", "http://a/2", "http://b/1"), merged.map { it.url })
    }

    @Test
    fun `完全相同的地址只保留一条`() {
        val channels = listOf(
            Channel("CCTV-1", "http://a/1", tvgId = "cctv1"),
            Channel("CCTV-1", "http://a/1", tvgId = "cctv1"),
        )

        assertEquals(1, mergeChannels(channels).size)
    }

    @Test
    fun `名字解析失败不得并成一条`() {
        val channels = listOf(
            Channel("", "http://x/1"),
            Channel("", "http://x/2"),
            Channel("", "http://x/3"),
            Channel("", "http://x/4"),
        )

        // 键退化为空串时四个频道会被并成一条并截断，这里必须全部保留。
        assertEquals(4, mergeChannels(channels).size)
    }

    @Test
    fun `同键线路上限可配置`() {
        val channels = listOf(
            Channel("CCTV-1", "http://a/1", tvgId = "cctv1"),
            Channel("CCTV-1", "http://a/2", tvgId = "cctv1"),
        )

        assertEquals(1, mergeChannels(channels, maxLines = 1).size)
    }
}
