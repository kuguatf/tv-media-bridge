package com.kuguatf.tvmediabridge.util

import java.net.Inet4Address
import java.net.NetworkInterface

object NetworkAddresses {

    /** 局域网 IPv4 地址，用于在状态页上直接给出可填进播放器的完整 URL。 */
    fun localIPv4(): List<String> {
        val result = ArrayList<String>()
        runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }
                .forEach { nic ->
                    nic.inetAddresses.toList()
                        .filterIsInstance<Inet4Address>()
                        .filter { it.isSiteLocalAddress }
                        .forEach { result.add(it.hostAddress ?: return@forEach) }
                }
        }
        return result.distinct().sorted()
    }
}
