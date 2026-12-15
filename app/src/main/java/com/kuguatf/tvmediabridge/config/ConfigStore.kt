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
        val fileExists = file.exists()
        val loaded = if (fileExists) {
            runCatching { json.decodeFromString<Config>(file.readText()) }.getOrNull()
        } else {
            null
        }
        val config = when {
            // 首次运行：文件不存在，生成随机密码
            loaded == null && !fileExists -> Config(password = randomPassword())
            // 文件存在但 JSON 损坏：用临时默认配置让 app 能跑，但【不落盘覆盖】损坏文件
            // 保留磁盘上的坏文件作为证据，用户可事后手动恢复；避免静默丢 mounts/auth 等设置
            loaded == null -> Config(password = randomPassword())
            // 解析成功但密码为空：补随机密码
            loaded.password.isBlank() -> loaded.copy(password = randomPassword())
            else -> loaded
        }
        // 只有「首次创建」或「补密码」才落盘；损坏文件不覆盖
        if ((loaded == null && !fileExists) || loaded?.password?.isBlank() == true) {
            save(config)
        }
        cached = config
        return config
    }

    @Synchronized
    fun save(config: Config) {
        // 磁盘满/只读文件系统时 writeAtomically 会抛 IOException。
        // 捕获不让异常逃逸到调用方（启动路径、admin 提交路径），避免服务崩溃。
        // 内存 cached 仍更新，下次成功写盘时再持久化。
        try {
            writeAtomically(file, json.encodeToString(config).toByteArray(Charsets.UTF_8))
        } catch (e: java.io.IOException) {
            android.util.Log.w("ConfigStore", "config save failed (disk full?): ${e.message}")
        }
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
