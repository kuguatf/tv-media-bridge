package com.kuguatf.tvmediabridge.http

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 状态页需要的最小信息集。不读配置文件，由服务进程填好再传进来。 */
data class StatusSnapshot(
    val port: Int,
    val password: String,
    val channelCount: Int,
    val sourceCount: Int,
    val lastSuccessAt: Long,
    val addresses: List<String>,
    val lastMessage: String,
)

object StatusPage {

    fun render(snapshot: StatusSnapshot): String {
        val isFresh = snapshot.lastSuccessAt != 0L
        val urls = snapshot.addresses.ifEmpty { listOf("（未连上局域网）") }
        val lastRefresh = if (!isFresh) {
            "从未成功刷新"
        } else {
            val time = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(snapshot.lastSuccessAt))
            "$time · ${ageMinutes(snapshot.lastSuccessAt)} 分钟前"
        }
        val freshBadge = if (isFresh) "🟢 已刷新" else "🟡 待刷新"

        return """
            |<!doctype html>
            |<html lang="zh-CN"><head>
            |<meta charset="utf-8">
            |<meta name="viewport" content="width=device-width,initial-scale=1">
            |<title>电视媒体桥</title>
            |<style>
            |  *{box-sizing:border-box;margin:0;padding:0}
            |  body{font-family:system-ui,-apple-system,"PingFang SC",sans-serif;background:#0d1117;color:#c9d1d9;line-height:1.6;padding:20px;min-height:100vh}
            |  .container{max-width:680px;margin:0 auto}
            |  .header{display:flex;align-items:center;gap:12px;margin-bottom:24px}
            |  .logo{width:40px;height:40px;background:linear-gradient(135deg,#58a6ff,#1f6feb);border-radius:10px;display:flex;align-items:center;justify-content:center;font-size:20px}
            |  h1{font-size:20px;font-weight:600;color:#f0f6fc}
            |  .subtitle{font-size:13px;color:#8b949e}
            |  .badge{display:inline-flex;align-items:center;gap:4px;padding:2px 10px;border-radius:12px;font-size:12px;background:#21262d;color:#8b949e;margin-left:auto}
            |  .card{background:#161b22;border:1px solid #30363d;border-radius:12px;padding:16px 18px;margin:12px 0}
            |  .card-title{font-size:12px;color:#8b949e;text-transform:uppercase;letter-spacing:0.5px;margin-bottom:10px;font-weight:600}
            |  .url-list{list-style:none}
            |  .url-list li{padding:8px 0;border-bottom:1px solid #21262d}
            |  .url-list li:last-child{border:none}
            |  code{background:#0d1117;padding:3px 8px;border-radius:6px;font-size:14px;color:#58a6ff;font-family:"SF Mono",Monaco,monospace;word-break:break-all}
            |  .copy-hint{font-size:11px;color:#6e7681;margin-top:6px}
            |  .stats{display:grid;grid-template-columns:1fr 1fr;gap:10px}
            |  .stat{background:#0d1117;border-radius:8px;padding:10px 12px;text-align:center}
            |  .stat-num{font-size:22px;font-weight:700;color:#f0f6fc}
            |  .stat-label{font-size:11px;color:#8b949e;margin-top:2px}
            |  .row{display:flex;justify-content:space-between;align-items:center;padding:6px 0;font-size:14px}
            |  .row-label{color:#8b949e}
            |  .row-value{color:#f0f6fc;font-weight:500}
            |  .pwd{color:#f0b72f;font-family:"SF Mono",Monaco,monospace;font-size:15px;letter-spacing:1px}
            |  .action{display:block;text-align:center;padding:12px;border-radius:10px;background:#238636;color:#fff;text-decoration:none;font-weight:600;margin-top:16px;font-size:15px}
            |  .action:hover{background:#2ea043}
            |  .footer{text-align:center;font-size:11px;color:#484f58;margin-top:24px;padding-bottom:20px}
            |</style></head><body>
            |<div class="container">
            |  <div class="header">
            |    <div class="logo">📺</div>
            |    <div>
            |      <h1>电视媒体桥</h1>
            |      <div class="subtitle">网盘与订阅源 → 电视播放器直连</div>
            |    </div>
            |    <span class="badge">$freshBadge</span>
            |  </div>
            |
            |  <div class="card">
            |    <div class="card-title">聚合清单地址</div>
            |    <ul class="url-list">
            |      ${urls.joinToString("") { """<li><code>http://$it:${snapshot.port}/playlist/all.m3u</code></li>""" }}
            |    </ul>
            |    <div class="copy-hint">在 VLC / IPTV 播放器「添加订阅」里粘贴此地址</div>
            |  </div>
            |
            |  <div class="card">
            |    <div class="card-title">网盘 WebDAV 地址</div>
            |    <ul class="url-list">
            |      ${urls.joinToString("") { """<li><code>http://$it:${snapshot.port}/dav/</code></li>""" }}
            |    </ul>
            |    <div class="copy-hint">Kodi / 文件管理器「添加 WebDAV 网络位置」填此地址</div>
            |  </div>
            |
            |  <div class="card">
            |    <div class="card-title">运行状态</div>
            |    <div class="stats" style="margin-bottom:10px">
            |      <div class="stat"><div class="stat-num">${snapshot.channelCount}</div><div class="stat-label">频道</div></div>
            |      <div class="stat"><div class="stat-num">${snapshot.sourceCount}</div><div class="stat-label">订阅源</div></div>
            |    </div>
            |    <div class="row"><span class="row-label">上次刷新</span><span class="row-value">$lastRefresh</span></div>
            |    <div class="row"><span class="row-label">管理密码</span><span class="pwd">${snapshot.password}</span></div>
            |    <div class="row"><span class="row-label">最近动作</span><span class="row-value">${snapshot.lastMessage.ifBlank { "—" }}</span></div>
            |  </div>
            |
            |  <a class="action" href="/admin">⚙️ 打开管理面板</a>
            |  <div class="footer">电视媒体桥 · 局域网内使用，无需外网</div>
            |</div>
            |</body></html>
        """.trimMargin()
    }

    private fun ageMinutes(at: Long): Long =
        ((System.currentTimeMillis() - at) / 60_000L).coerceAtLeast(0)
}
