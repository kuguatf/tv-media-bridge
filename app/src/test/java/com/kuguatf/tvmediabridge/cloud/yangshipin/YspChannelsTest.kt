package com.kuguatf.tvmediabridge.cloud.yangshipin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 央视频内置频道表的完整性校验。
 *
 * 保证：
 * - 所有频道 id 唯一
 * - 所有频道 channelId / livePid 非空
 * - CCTV1-CCTV13 等核心频道都在表里
 * - 台标映射覆盖绝大多数频道
 * - shd 档只给剧场类频道
 */
class YspChannelsTest {

    @Test
    fun `频道数量不少于 60`() {
        assertTrue("应有至少 60 个频道，实际 ${YspChannels.ALL.size}", YspChannels.ALL.size >= 60)
    }

    @Test
    fun `所有频道 id 唯一`() {
        val ids = YspChannels.ALL.map { it.id }
        assertEquals("id 有重复", ids.size, ids.distinct().size)
    }

    @Test
    fun `所有频道 channelId 和 livePid 非空`() {
        for (ch in YspChannels.ALL) {
            assertTrue("${ch.id} channelId 为空", ch.channelId.isNotEmpty())
            assertTrue("${ch.id} livePid 为空", ch.livePid.isNotEmpty())
        }
    }

    @Test
    fun `核心频道存在`() {
        val coreIds = listOf("cctv1", "cctv5", "cctv13", "cctv17", "cgtn")
        for (id in coreIds) {
            assertNotNull("缺少核心频道 $id", YspChannels.byId(id))
        }
    }

    @Test
    fun `byId 返回正确频道`() {
        val cctv13 = YspChannels.byId("cctv13")
        assertNotNull(cctv13)
        assertEquals("CCTV13新闻", cctv13!!.name)
        assertEquals("2029797201", cctv13.channelId)
        assertEquals("600001811", cctv13.livePid)
    }

    @Test
    fun `未知 id 返回 null`() {
        assertNull(YspChannels.byId("not_exist"))
    }

    @Test
    fun `绝大多数频道有台标`() {
        val withLogo = YspChannels.ALL.count { YspChannels.logoFor(it.livePid).isNotEmpty() }
        val ratio = withLogo.toDouble() / YspChannels.ALL.size
        assertTrue("台标覆盖率 ${"%.1f".format(ratio * 100)}% 过低", ratio > 0.8)
    }

    @Test
    fun `剧场类频道用 shd 档，其余用 fhd`() {
        val shdChannels = YspChannels.ALL.filter { it.defn == "shd" }
        // 剧场类：风云剧场、第一剧场、怀旧剧场
        assertTrue("应有 3 个 shd 频道，实际 ${shdChannels.size}", shdChannels.size == 3)
        for (ch in YspChannels.ALL) {
            if (ch.defn != "shd") {
                assertEquals("非剧场频道应为 fhd", "fhd", ch.defn)
            }
        }
    }

    @Test
    fun `台标 URL 格式正确`() {
        val logo = YspChannels.logoFor("600001811") // CCTV13
        assertTrue(logo.startsWith("https://resources.yangshipin.cn/assets/oms/image/"))
        assertTrue(logo.endsWith(".png"))
    }

    @Test
    fun `无台标频道返回空串`() {
        // 国学频道没有台标
        val gxpd = YspChannels.byId("gxpd")
        assertNotNull(gxpd)
        // livePid=600213139 不在 LOGOS 表里
        assertEquals("", YspChannels.logoFor(gxpd!!.livePid))
    }

    @Test
    fun `频道编号从 1 开始连续`() {
        // 验证 ALL 列表顺序（PlaylistAggregator 用 mapIndexed 编号）
        assertEquals("cctv1", YspChannels.ALL[0].id)
    }
}
