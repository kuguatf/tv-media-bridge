package com.kuguatf.tvmediabridge.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.kuguatf.tvmediabridge.config.ConfigStore
import java.io.File

/**
 * 开机自启。Android 12+ 禁止后台启动前台服务，`BOOT_COMPLETED` 是少数豁免之一，
 * 但首次安装仍需用户手动启动一次 —— 这一点必须在界面上说明，否则用户会以为自启坏了。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        // 没有配置文件说明用户从未启动过 App：此时不该在开机时凭空生成一份带随机密码的配置。
        if (!File(context.filesDir, "config.json").exists()) return

        val config = ConfigStore(context.filesDir).load()
        if (!config.autoStartOnBoot) return

        context.startForegroundService(Intent(context, MediaBridgeService::class.java))
    }
}
