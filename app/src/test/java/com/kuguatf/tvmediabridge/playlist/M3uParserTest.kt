package com.kuguatf.tvmediabridge.playlist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 回归用例对应原型里暴露的缺陷：名字按引号外第一个逗号切、空名字回退、
 * 错误页不得被当成清单。
 */
class M3uParserTest {

    @Test
    fun `频道名里的逗号保留`() {
        val text = """
            #EXTM3U
            #EXTINF:-1 tvg-id="cctv1" group-title="央视,综合",CCTV-1, 备份
            http://example.com/1.m3u8
        """.trimIndent()

        val channel = M3uParser.parse(text).single()

        assertEquals("CCTV-1, 备份", channel.name)
        assertEquals("央视,综合", channel.group)
        assertEquals("cctv1", channel.tvgId)
    }

    @Test
    fun `没有属性的清单也能解析`() {
        val text = """
            #EXTM3U
            #EXTINF:-1,CCTV-1
            http://example.com/1.m3u8
        """.trimIndent()

        val channel = M3uParser.parse(text).single()

        assertEquals("CCTV-1", channel.name)
        assertEquals(null, channel.tvgId)
        assertEquals(null, channel.group)
    }

    @Test
    fun `名字为空时回退 tvg-name`() {
        val text = """
            #EXTM3U
            #EXTINF:-1 tvg-name="凤凰中文" tvg-id="fhzw",
            http://example.com/fhzw.m3u8
        """.trimIndent()

        assertEquals("凤凰中文", M3uParser.parse(text).single().name)
    }

    @Test
    fun `名字与 tvg-name 都空时回退 URL 文件名`() {
        val text = """
            #EXTM3U
            #EXTINF:-1,
            http://example.com/live/hunan.m3u8
        """.trimIndent()

        assertEquals("hunan.m3u8", M3uParser.parse(text).single().name)
    }

    @Test
    fun `错误页不被当成清单`() {
        val errorPage = "<html><body>502 Bad Gateway</body></html>"

        assertTrue(M3uParser.parse(errorPage).isEmpty())
    }

    @Test
    fun `BOM 开头的清单也能认出来`() {
        val text = "\uFEFF#EXTM3U\n#EXTINF:-1,频道\nhttp://example.com/a.m3u8"

        assertEquals(1, M3uParser.parse(text).size)
    }

    @Test
    fun `写出后能再读回来，未知属性不丢`() {
        val source = """
            #EXTM3U
            #EXTINF:-1 tvg-id="cctv1" tvg-logo="http://logo/c.png" group-title="央视" catchup="append",CCTV-1
            http://example.com/1.m3u8
        """.trimIndent()

        val once = M3uParser.parse(source)
        val roundTrip = M3uParser.parse(M3uWriter.render(once))

        assertEquals(1, roundTrip.size)
        assertEquals("cctv1", roundTrip.single().tvgId)
        assertEquals("http://logo/c.png", roundTrip.single().tvgLogo)
        assertEquals("央视", roundTrip.single().group)
        // M3uWriter 统一覆盖 catchup=none（不支持回看）
        assertEquals("none", roundTrip.single().attrs["catchup"])
    }
}
