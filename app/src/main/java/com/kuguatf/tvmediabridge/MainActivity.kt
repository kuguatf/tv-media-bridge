package com.kuguatf.tvmediabridge

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.kuguatf.tvmediabridge.config.ConfigStore
import com.kuguatf.tvmediabridge.service.BridgeState
import com.kuguatf.tvmediabridge.service.MediaBridgeService
import com.kuguatf.tvmediabridge.util.NetworkAddresses
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 电视端主界面。卡片式布局，遥控器友好：
 * - 顶部状态条（运行徽章 + 端口 + IP）
 * - 播放清单卡片（地址 + 统计）
 * - 网盘挂载点卡片（每个挂载点一行状态灯）
 * - 管理信息卡片（管理页地址 + 密码）
 * - 底部大按钮（启动/刷新/停止）
 */
class MainActivity : Activity() {

    private lateinit var configStore: ConfigStore
    private lateinit var statusBadge: TextView
    private lateinit var portView: TextView
    private lateinit var playlistAddrView: TextView
    private lateinit var playlistStatView: TextView
    private lateinit var mountsContainer: LinearLayout
    private lateinit var adminView: TextView
    private lateinit var lastRefreshView: TextView
    private lateinit var startBtn: Button
    private lateinit var refreshBtn: Button
    private lateinit var stopBtn: Button

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            render()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configStore = ConfigStore(filesDir)
        setContentView(buildUi())
        startBridge()
    }

    override fun onResume() {
        super.onResume()
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    // ---- UI 构建 ----

    private fun buildUi(): LinearLayout {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(32), dp(28), dp(32), dp(28))
            setBackgroundColor(BG)
            layoutParams = ViewGroup.LayoutParams(MATCH, MATCH)
        }

        // ===== 顶部状态条 =====
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            TextView(this).apply {
                text = "📺"
                textSize = 28f
            }
        )
        header.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, 0, 0)
                addView(
                    TextView(this@MainActivity).apply {
                        text = "电视媒体桥"
                        textSize = 22f
                        setTextColor(Color.WHITE)
                        paint.isFakeBoldText = true
                    }
                )
                portView = TextView(this@MainActivity).apply {
                    textSize = 13f
                    setTextColor(TEXT_MUTED)
                }
                addView(portView)
            }
        )
        statusBadge = TextView(this).apply {
            textSize = 13f
            setPadding(dp(10), dp(4), dp(10), dp(4))
            gravity = Gravity.CENTER
        }
        // 用 LayoutParams 让徽章靠右
        val badgeParams = LinearLayout.LayoutParams(WRAP, WRAP).apply {
            leftMargin = dp(12)
        }
        header.addView(statusBadge)
        root.addView(header)

        // ===== 播放清单卡片 =====
        val playlistCard = card(dp(16)) {
            addView(sectionTitle("📡 播放清单（VLC / IPTV 订阅）"))
            playlistAddrView = TextView(this@MainActivity).apply {
                textSize = 16f
                setTextColor(ACCENT)
                setPadding(0, dp(8), 0, 0)
            }
            addView(playlistAddrView)
            playlistStatView = TextView(this@MainActivity).apply {
                textSize = 13f
                setTextColor(TEXT_MUTED)
                setPadding(0, dp(6), 0, 0)
            }
            addView(playlistStatView)
            lastRefreshView = TextView(this@MainActivity).apply {
                textSize = 12f
                setTextColor(TEXT_DIM)
                setPadding(0, dp(4), 0, 0)
            }
            addView(lastRefreshView)
        }
        root.addView(playlistCard)

        // ===== 网盘挂载点卡片 =====
        val mountsCard = card(dp(16)) {
            addView(sectionTitle("☁️ 网盘 WebDAV（Kodi / 文件管理器）"))
            mountsContainer = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(8), 0, 0)
            }
            addView(mountsContainer)
        }
        root.addView(mountsCard)

        // ===== 管理信息卡片 =====
        val adminCard = card(dp(16)) {
            addView(sectionTitle("⚙️ 管理配置"))
            adminView = TextView(this@MainActivity).apply {
                textSize = 13f
                setTextColor(TEXT_MUTED)
                setPadding(0, dp(8), 0, 0)
                // setLineHeight(int) 是 API 28+ 的方法，旧版 Android 用 setLineSpacing 兼容
                setLineSpacing(dp(6).toFloat(), 1.0f)
            }
            addView(adminView)
        }
        root.addView(adminCard)

        // ===== 底部按钮 =====
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(20), 0, 0)
        }
        startBtn = bigButton("▶ 启动", GREEN) { startBridge() }
        refreshBtn = bigButton("🔄 刷新", BLUE) { refreshPlaylist() }
        stopBtn = bigButton("⏹ 停止", RED) { stopBridge() }
        btnRow.addView(startBtn)
        btnRow.addView(spacer(dp(10)))
        btnRow.addView(refreshBtn)
        btnRow.addView(spacer(dp(10)))
        btnRow.addView(stopBtn)
        root.addView(btnRow)

        return root
    }

    private fun card(topMargin: Int, body: LinearLayout.() -> Unit): LinearLayout {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            background = rounded(CARD_BG, dp(12))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply {
                setMargins(0, dp(topMargin), 0, 0)
            }
        }
        layout.body()
        return layout
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        textSize = 14f
        setTextColor(TEXT_MUTED)
        paint.isFakeBoldText = true
    }

    private fun bigButton(label: String, color: Int, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 16f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, 0)
            background = rounded(color, resources.displayMetrics.density.toInt() * 8)
            isFocusable = true
            // 遥控器聚焦时高亮
            setOnFocusChangeListener { v, focused ->
                v.alpha = if (focused) 1.0f else 0.85f
                v.scaleX = if (focused) 1.02f else 1.0f
                v.scaleY = if (focused) 1.02f else 1.0f
            }
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(0, resources.displayMetrics.density.toInt() * 56, 1f)
        }

    private fun spacer(width: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(width, 1)
    }

    private fun rounded(color: Int, radiusPx: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusPx.toFloat()
        }

    // ---- 数据渲染 ----

    private fun render() {
        val running = BridgeState.running
        statusBadge.text = if (running) "● 运行中" else "○ 未运行"
        statusBadge.setBackgroundColor(if (running) GREEN else RED)
        statusBadge.setTextColor(Color.WHITE)

        val port = BridgeState.port
        portView.text = "端口 $port · ${NetworkAddresses.localIPv4().firstOrNull() ?: "未联网"}"

        val addresses = NetworkAddresses.localIPv4()
        playlistAddrView.text = if (addresses.isEmpty()) {
            "未连上局域网"
        } else {
            "http://${addresses.first()}:$port/playlist/all.m3u"
        }
        playlistStatView.text = "频道 ${BridgeState.channelCount} 个 · 订阅源 ${BridgeState.sourceCount} 个"

        val lastRefresh = if (BridgeState.lastSuccessAt == 0L) {
            "从未成功刷新"
        } else {
            val time = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(BridgeState.lastSuccessAt))
            val mins = (System.currentTimeMillis() - BridgeState.lastSuccessAt) / 60_000
            "$time（$mins 分钟前）"
        }
        lastRefreshView.text = "上次刷新：$lastRefresh"

        // 挂载点状态（从 BridgeState 读，简化为静态展示——真实状态由 Web 页探测）
        mountsContainer.removeAllViews()
        val config = configStore.load()
        config.mounts.forEach { m ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 8, 0, 8)
            }
            row.addView(
                TextView(this@MainActivity).apply {
                    text = "🟢"  // 简化：已配置就亮绿，真实健康探测由 Web 页做
                    textSize = 16f
                }
            )
            row.addView(
                TextView(this@MainActivity).apply {
                    text = "  ${m.name}（${if (m.kind == "quark") "夸克" else "WebDAV"}）"
                    textSize = 14f
                    setTextColor(Color.WHITE)
                    setPadding(12, 0, 0, 0)
                }
            )
            mountsContainer.addView(row)
        }
        if (config.mounts.isEmpty()) {
            mountsContainer.addView(
                TextView(this).apply {
                    text = "（未配置网盘挂载点，请到 /admin 添加）"
                    textSize = 13f
                    setTextColor(TEXT_DIM)
                }
            )
        }

        adminView.text = buildString {
            append("管理页：http://电视IP:$port/admin\n")
            append("管理密码：${configStore.load().password}\n")
            if (BridgeState.lastMessage.isNotBlank()) {
                append("最近动作：${BridgeState.lastMessage}")
            }
        }
    }

    private fun startBridge() {
        startForegroundService(Intent(this, MediaBridgeService::class.java))
    }

    private fun refreshPlaylist() {
        startForegroundService(
            Intent(this, MediaBridgeService::class.java).setAction(MediaBridgeService.ACTION_REFRESH),
        )
    }

    private fun stopBridge() {
        stopService(Intent(this, MediaBridgeService::class.java))
    }

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

        const val BG = 0xFF0D1117.toInt()
        const val CARD_BG = 0xFF161B22.toInt()
        const val TEXT_MUTED = 0xFF8B949E.toInt()
        const val TEXT_DIM = 0xFF6E7681.toInt()
        const val ACCENT = 0xFF58A6FF.toInt()
        const val GREEN = 0xFF238636.toInt()
        const val RED = 0xFFDA3633.toInt()
        const val BLUE = 0xFF1F6FEB.toInt()
    }
}
