package com.kuguatf.tvmediabridge.cloud.yangshipin

import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.util.UUID

/**
 * 央视频 cKey 签名算法（翻译自 akiralereal/iptv ckey.js）。
 *
 * 算法本质：Tencent QQ TEA 加密（8 字节反馈模式）+ 自定义 base64 + XOR 混淆。
 * 硬编码密钥是央视频 iOS 客户端的逆向结果，服务端只校验签名是否由该密钥加密得出，
 * 不校验包体内的 uid（随机值/空串都行）。
 *
 * 输出格式：--01<custom-base64(encrypted)>
 */
object YspCKey {

    private const val PLATFORM = 4330403
    private const val APP_VERSION = "V8.22.1035.3031"

    private val CKEY_TEA_KEY = hexToBytes("59b2f7cf725ef43c34fdd7c123411ed3")
    private val GUARD_TEA_KEY = hexToBytes("110DBEC10C23E7D2E56A1CAD6914EF1B")

    private val CKEY_XOR = byteArrayOf(
        0x84.toByte(), 0x2e.toByte(), 0xed.toByte(), 0x08, 0xf0.toByte(), 0x66, 0xe6.toByte(), 0xea.toByte(),
        0x48, 0xb4.toByte(), 0xca.toByte(), 0xa9.toByte(), 0x91.toByte(), 0xed.toByte(), 0x6f.toByte(), 0xf3.toByte(),
    )
    private val GUARD_XOR = byteArrayOf(
        0xb3.toByte(), 0xc9.toByte(), 0x53, 0xa0.toByte(),
        0x69, 0x13, 0xad.toByte(), 0x4d,
    )

    private val random = SecureRandom()

    data class Ticket(
        val cKey: String,
        val guid: String,
        val timestamp: Long,
        val flowId: String,
    )

    fun create(channelId: String, now: Long = System.currentTimeMillis() / 1000L): Ticket {
        val guid = randomHex(16)
        val uid = randomHex(4).uppercase()
        val guard = createGuard(now, guid)
        val packet = buildPacket(channelId, now, guid, guard, uid)
        val encrypted = encryptTeaPacket(packet, CKEY_TEA_KEY) + uint32(checksum(packet))
        for (i in encrypted.indices) encrypted[i] = (encrypted[i].toInt() xor CKEY_XOR[i % 16].toInt()).toByte()
        val cKey = "--01" + customBase64(encrypted)
        val flowId = "${UUID.randomUUID().toString().uppercase()}_$PLATFORM"
        return Ticket(cKey, guid, now, flowId)
    }

    // ===== TEA 核心 =====

    private fun teaEncryptBlock(block: ByteArray, key: ByteArray): ByteArray {
        val y = readU32BE(block, 0).toLong() and 0xFFFFFFFFL
        val z = readU32BE(block, 4).toLong() and 0xFFFFFFFFL
        val k = longArrayOf(
            readU32BE(key, 0).toLong() and 0xFFFFFFFFL,
            readU32BE(key, 4).toLong() and 0xFFFFFFFFL,
            readU32BE(key, 8).toLong() and 0xFFFFFFFFL,
            readU32BE(key, 12).toLong() and 0xFFFFFFFFL,
        )
        var sum = 0L
        var yy = y
        var zz = z
        repeat(16) {
            sum = (sum + 0x9e3779b9L) and 0xFFFFFFFFL
            yy = (yy + (((zz shl 4) + k[0]) xor (zz + sum) xor ((zz ushr 5) + k[1]))) and 0xFFFFFFFFL
            zz = (zz + (((yy shl 4) + k[2]) xor (yy + sum) xor ((yy ushr 5) + k[3]))) and 0xFFFFFFFFL
        }
        val out = ByteArray(8)
        writeU32BE(out, 0, yy)
        writeU32BE(out, 4, zz)
        return out
    }

    private fun encryptTeaPacket(input: ByteArray, key: ByteArray): ByteArray {
        val padLength = (8 - ((input.size + 10) % 8)) % 8
        val plain = ByteArray(1 + padLength + 2 + input.size + 7)
        var pos = 0
        plain[pos++] = ((random.nextInt() and 0xf8) or padLength).toByte()
        val padBytes = ByteArray(padLength)
        random.nextBytes(padBytes)
        System.arraycopy(padBytes, 0, plain, pos, padLength); pos += padLength
        val rand2 = ByteArray(2)
        random.nextBytes(rand2)
        System.arraycopy(rand2, 0, plain, pos, 2); pos += 2
        System.arraycopy(input, 0, plain, pos, input.size); pos += input.size
        // 末尾 7 字节已初始化为 0

        val output = mutableListOf<ByteArray>()
        var previousPlain = ByteArray(8)
        var previousCipher = ByteArray(8)
        var offset = 0
        while (offset < plain.size) {
            val source = plain.copyOfRange(offset, offset + 8)
            val mixed = ByteArray(8) { i -> (source[i].toInt() xor previousCipher[i].toInt()).toByte() }
            val encrypted = teaEncryptBlock(mixed, key)
            val cipher = ByteArray(8) { i -> (encrypted[i].toInt() xor previousPlain[i].toInt()).toByte() }
            output.add(cipher)
            previousPlain = mixed
            previousCipher = cipher
            offset += 8
        }
        return output.reduce { a, b -> a + b }
    }

    // ===== 包体构造 =====

    private fun createGuard(timestamp: Long, guid: String): String {
        val body = uint32(timestamp) +
            lengthPrefixed(guid.takeLast(5)) +
            lengthPrefixed("null".takeLast(5)) +
            lengthPrefixed("null".takeLast(5)) +
            lengthPrefixed("-1")
        val plain = lengthPrefixedBytes(body)
        val encrypted = encryptTeaPacket(plain, GUARD_TEA_KEY) + uint32(checksum(plain))
        for (i in encrypted.indices) encrypted[i] = (encrypted[i].toInt() xor GUARD_XOR[i % 8].toInt()).toByte()
        return bytesToHex(encrypted).uppercase()
    }

    private fun buildPacket(channelId: String, timestamp: Long, guid: String, guard: String, uid: String): ByteArray {
        val body = hexToBytes("0000004200000004000004d2") +
            uint32(PLATFORM.toLong()) +
            uint32(0) +
            uint32(timestamp) +
            lengthPrefixed("dcgh") +
            lengthPrefixed("_zj1A5Gh6QYcxWjIUGos2w==") +
            lengthPrefixed(APP_VERSION) +
            lengthPrefixed(channelId) +
            lengthPrefixed(guid) +
            uint32(1) +
            uint32(1) +
            lengthPrefixed(uid) +
            lengthPrefixed("nil") +
            lengthPrefixed("57eab0c4-2c58-44c6-8ae9-dd2757525dc5") +
            lengthPrefixed("nil") +
            lengthPrefixed("v0.1.000") +
            lengthPrefixed("com.cctv.yangshipin.app.iphone") +
            lengthPrefixed(PLATFORM.toString()) +
            lengthPrefixed("ex_json_bus") +
            lengthPrefixed("ex_json_vs") +
            lengthPrefixed(guard)

        val packet = ByteArray(body.size + 2)
        writeU16BE(packet, 0, body.size.toLong())
        System.arraycopy(body, 0, packet, 2, body.size)
        writeU32BE(packet, 18, checksum(packet).toLong())
        return packet
    }

    // ===== 工具函数 =====

    private fun lengthPrefixed(value: String): ByteArray {
        val data = value.toByteArray(Charsets.UTF_8)
        val size = ByteBuffer.allocate(2).order(ByteOrder.BIG_ENDIAN).putShort(data.size.toShort()).array()
        return size + data
    }

    /** ByteArray 版本：给 body 加 2 字节大端长度前缀。 */
    private fun lengthPrefixedBytes(data: ByteArray): ByteArray {
        val size = ByteBuffer.allocate(2).order(ByteOrder.BIG_ENDIAN).putShort(data.size.toShort()).array()
        return size + data
    }

    private fun uint32(value: Long): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(value.toInt()).array()

    private fun checksum(buffer: ByteArray): Long {
        var value = 0L
        for (byte in buffer) {
            value = ((0x83L * value) + (byte.toLong() and 0xFFL)) and 0x7FFFFFFFL
        }
        return value
    }

    private fun readU32BE(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
        (bytes[offset + 3].toInt() and 0xFF)

    private fun writeU32BE(bytes: ByteArray, offset: Int, value: Long) {
        bytes[offset] = ((value ushr 24) and 0xFF).toByte()
        bytes[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        bytes[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        bytes[offset + 3] = (value and 0xFF).toByte()
    }

    private fun writeU16BE(bytes: ByteArray, offset: Int, value: Long) {
        bytes[offset] = ((value ushr 8) and 0xFF).toByte()
        bytes[offset + 1] = (value and 0xFF).toByte()
    }

    private fun customBase64(buffer: ByteArray): String =
        java.util.Base64.getEncoder().encodeToString(buffer)
            .replace("+", "_")
            .replace("/", "-")
            .replace("=", "")

    private fun randomHex(length: Int): String {
        val bytes = ByteArray(length)
        random.nextBytes(bytes)
        return bytesToHex(bytes)
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.replace(" ", "")
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            out[i] = ((Character.digit(clean[i * 2], 16) shl 4) + Character.digit(clean[i * 2 + 1], 16)).toByte()
        }
        return out
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            sb.append(String.format("%02x", b.toInt() and 0xFF))
        }
        return sb.toString()
    }
}
