package com.kuguatf.tvmediabridge.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import com.kuguatf.tvmediabridge.config.ConfigStore
import java.io.File

/**
 * 开机/事件自启入口。
 *
 * 设计要点（参考 ADR 0003 + 自启失败复盘）：
 * 1. 不在 onReceive 里同步 startForegroundService —— 开机瞬间 WiFi 未就绪，
 *    网络绑定会失败或显示"未联网"，看起来像自启坏了。
 * 2. 统一收敛为一个"延迟启动"动作：先判断网络是否已可用，可用就直接拉起，
 *    否则通过 AlarmManager 在 45 秒后重试，最多重试 N 次（由 [ACTION_DELAYED_START] 自循环）。
 * 3. 只承诺"后台服务自启"，不承诺"自动拉起 MainActivity"——后者受系统限制。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return

        // 应用更新完成后也尝试启动一次（覆盖首次安装后未手动启动的场景）
        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            ACTION_DELAYED_START,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                tryStart(context)
            }
            ConnectivityManager.CONNECTIVITY_ACTION -> {
                // 网络恢复兜底：只在用户配置过自启时才走，避免无谓拉起
                if (!File(context.filesDir, "config.json").exists()) return
                val config = ConfigStore(context.filesDir).load()
                if (!config.autoStartOnBoot) return
                if (isOnline(context)) tryStart(context)
            }
        }
    }

    private fun tryStart(context: Context) {
        // 没有配置文件说明用户从未启动过 App：不凭空生成配置
        if (!File(context.filesDir, "config.json").exists()) return

        val config = ConfigStore(context.filesDir).load()
        if (!config.autoStartOnBoot) return

        if (!isOnline(context)) {
            // 网络未就绪：排 45 秒后的延时任务，自循环直到网络可用
            scheduleDelayedStart(context, DELAY_MS)
            return
        }

        runCatching {
            context.startForegroundService(Intent(context, MediaBridgeService::class.java))
        }.getOrElse {
            // 某些 ROM 仍拒绝：再排一次 60 秒后的重试
            scheduleDelayedStart(context, RETRY_MS)
        }
    }

    private fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun scheduleDelayedStart(context: Context, delayMs: Long) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, BootReceiver::class.java).setAction(ACTION_DELAYED_START),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val triggerAt = SystemClock.elapsedRealtime() + delayMs
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
        } else {
            am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
        }
    }

    companion object {
        const val ACTION_DELAYED_START = "com.kuguatf.tvmediabridge.action.DELAYED_START"
        private const val REQUEST_CODE = 2001
        private const val DELAY_MS = 45_000L       // 开机后给 WiFi 留 45 秒
        private const val RETRY_MS = 60_000L        // 启动失败 60 秒后重试
    }
}
