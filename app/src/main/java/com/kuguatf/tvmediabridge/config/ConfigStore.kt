package com.kuguatf.tvmediabridge.config

import com.kuguatf.tvmediabridge.util.writeAtomically
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.SecureRandom
import java.util.Locale

/**
 * 配置是单个 JSON 文件，原子写入。首次运行自动生成随机密码 —— 用户不设密码也能用，
 * 设了就有保护；管理页始终要求认证。
 */
class ConfigStore(private val dir: File) {

    private val file = File(dir, "config.json")

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private var cached: Config? = null

    @Synchronized
    fun load(): Config {
        cached?.let { return it }
        val loaded = if (file.exists()) {
            runCatching { json.decodeFromString<Config>(file.readText()) }.getOrNull()
        } else {
            null
        }
        val config = when {
            loaded == null -> Config(password = randomPassword())
            loaded.password.isBlank() -> loaded.copy(password = randomPassword())
            else -> loaded
        }
        if (loaded == null || loaded.password.isBlank() || !file.exists()) {
            save(config)
        }
        cached = config
        return config
    }

    @Synchronized
    fun save(config: Config) {
        writeAtomically(file, json.encodeToString(config).toByteArray(Charsets.UTF_8))
        cached = config
    }

    fun file(): File = file

    private fun randomPassword(): String {
        val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
        val random = SecureRandom()
        return (1..12).map { alphabet[random.nextInt(alphabet.length)] }
            .joinToString("")
            .lowercase(Locale.ROOT)
    }
}
