package com.kuguatf.tvmediabridge

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.kuguatf.tvmediabridge.config.ConfigStore
import com.kuguatf.tvmediabridge.service.BridgeState
import com.kuguatf.tvmediabridge.service.MediaBridgeService
import com.kuguatf.tvmediabridge.util.NetworkAddresses
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 电视端主界面。一屏显示，遥控器友好：
 * - 左侧：状态 + 播放清单 + 挂载点 + 按钮
 * - 右侧：管理页二维码（手机扫码配置）
 */
class MainActivity : Activity() {

    private lateinit var configStore: ConfigStore
    private lateinit var statusBadge: TextView
    private lateinit var portView: TextView
    private lateinit var playlistAddrView: TextView
    private lateinit var playlistStatView: TextView
    private lateinit var mountsContainer: LinearLayout
    private lateinit var adminView: TextView
    private lateinit var qrImageView: ImageView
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
        ensureNotificationPermission()
        startBridge()
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 100)
        }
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
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(BG)
            layoutParams = ViewGroup.LayoutParams(MATCH, MATCH)
        }

        // ===== 左侧信息区 =====
        val leftPane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(32), dp(24), dp(16), dp(24))
            layoutParams = LinearLayout.LayoutParams(0, MATCH, 1f)
        }

        // 顶部状态条
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply { text = "📺"; textSize = 24f })
        header.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), 0, 0, 0)
                addView(TextView(this@MainActivity).apply {
                    text = "电视媒体桥"; textSize = 22f
                    setTextColor(Color.WHITE); paint.isFakeBoldText = true
                })
                portView = TextView(this@MainActivity).apply {
                    textSize = 14f; setTextColor(TEXT_MUTED)
                }
                addView(portView)
            }
        )
        statusBadge = TextView(this).apply {
            textSize = 14f; setPadding(dp(12), dp(4), dp(12), dp(4))
            gravity = Gravity.CENTER; paint.isFakeBoldText = true
        }
        header.addView(statusBadge)
        leftPane.addView(header)

        // 播放清单卡片
        leftPane.addView(space(dp(12)))
        val playlistCard = card(dp(12)) {
            addView(sectionTitle("📡 播放清单"))
            playlistAddrView = TextView(this@MainActivity).apply {
                textSize = 18f; setTextColor(ACCENT)
                setPadding(0, dp(6), 0, 0); paint.isFakeBoldText = true
            }
            addView(playlistAddrView)
            playlistStatView = TextView(this@MainActivity).apply {
                textSize = 14f; setTextColor(TEXT_MUTED); setPadding(0, dp(4), 0, 0)
            }
            addView(playlistStatView)
        }
        leftPane.addView(playlistCard)

        // 网盘挂载点卡片
        val mountsCard = card(dp(12)) {
            addView(sectionTitle("☁️ 网盘挂载"))
            mountsContainer = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, 0)
            }
            addView(mountsContainer)
        }
        leftPane.addView(mountsCard)

        // 管理信息
        adminView = TextView(this).apply {
            textSize = 13f; setTextColor(TEXT_MUTED)
            setPadding(0, dp(10), 0, 0)
        }
        leftPane.addView(adminView)

        // 底部按钮
        leftPane.addView(space(dp(12)))
        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        startBtn = bigButton("▶ 启动", GREEN) { startBridge() }
        refreshBtn = bigButton("🔄 刷新", BLUE) { refreshPlaylist() }
        stopBtn = bigButton("⏹ 停止", RED) { stopBridge() }
        btnRow.addView(startBtn)
        btnRow.addView(spacer(dp(8)))
        btnRow.addView(refreshBtn)
        btnRow.addView(spacer(dp(8)))
        btnRow.addView(stopBtn)
        leftPane.addView(btnRow)

        root.addView(leftPane)

        // ===== 右侧二维码区 =====
        val rightPane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(24), dp(32), dp(24))
            layoutParams = LinearLayout.LayoutParams(dp(200), MATCH)
        }

        qrImageView = ImageView(this).apply {
            setBackgroundColor(Color.WHITE)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        rightPane.addView(qrImageView)

        rightPane.addView(
            TextView(this).apply {
                text = "📱 扫码配置"
                textSize = 14f
                setTextColor(TEXT_MUTED)
                setPadding(0, dp(10), 0, 0)
                gravity = Gravity.CENTER
            }
        )
        rightPane.addView(
            TextView(this).apply {
                text = "手机扫码打开管理页"
                textSize = 12f
                setTextColor(TEXT_DIM)
                gravity = Gravity.CENTER
            }
        )

        root.addView(rightPane)

        return root
    }

    private fun space(height: Int): View = View(this).apply {
        layoutParams = ViewGroup.LayoutParams(MATCH, height)
    }

    private fun card(topMargin: Int, body: LinearLayout.() -> Unit): LinearLayout {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = rounded(CARD_BG, dp(10))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply {
                setMargins(0, dp(topMargin), 0, 0)
            }
        }
        layout.body()
        return layout
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        textSize = 14f; setTextColor(TEXT_MUTED); paint.isFakeBoldText = true
    }

    private fun bigButton(label: String, color: Int, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label; textSize = 15f
            setTextColor(Color.WHITE); setPadding(0, 0, 0, 0)
            background = rounded(color, (resources.displayMetrics.density * 8).toInt())
            isFocusable = true
            setOnFocusChangeListener { v, focused ->
                v.alpha = if (focused) 1.0f else 0.8f
                v.scaleX = if (focused) 1.03f else 1.0f
                v.scaleY = if (focused) 1.03f else 1.0f
            }
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(0, (resources.displayMetrics.density * 48).toInt(), 1f)
        }

    private fun spacer(width: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(width, 1)
    }

    private fun rounded(color: Int, radiusPx: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color); cornerRadius = radiusPx.toFloat()
        }

    // ---- 二维码 ----

    private fun generateQrCode(text: String, sizePx: Int): Bitmap? {
        return try {
            val writer = QRCodeWriter()
            val bitMatrix = writer.encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx)
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565)
            for (x in 0 until sizePx) {
                for (y in 0 until sizePx) {
                    bmp.setPixel(x, y, if (bitMatrix[x, y]) Color.BLACK else Color.WHITE)
                }
            }
            bmp
        } catch (e: Exception) {
            null
        }
    }

    // ---- 数据渲染 ----

    private fun render() {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val running = BridgeState.running
        statusBadge.text = if (running) "● 运行中" else "○ 未运行"
        statusBadge.setBackgroundColor(if (running) GREEN else RED)
        statusBadge.setTextColor(Color.WHITE)

        val port = BridgeState.port
        val ip = NetworkAddresses.localIPv4().firstOrNull() ?: "未联网"
        portView.text = "端口 $port · $ip"

        val addresses = NetworkAddresses.localIPv4()
        playlistAddrView.text = if (addresses.isEmpty()) {
            "未连上局域网"
        } else {
            "http://${addresses.first()}:$port/playlist/all.m3u"
        }
        playlistStatView.text = "频道 ${BridgeState.channelCount} · 订阅源 ${BridgeState.sourceCount}"

        // 挂载点
        mountsContainer.removeAllViews()
        val config = configStore.load()
        config.mounts.forEach { m ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(6), 0, dp(6))
            }
            row.addView(TextView(this@MainActivity).apply {
                text = "🟢"; textSize = 16f
            })
            row.addView(TextView(this@MainActivity).apply {
                text = "  ${m.name}（${if (m.kind == "quark") "夸克" else "WebDAV"}）"
                textSize = 14f; setTextColor(Color.WHITE)
                setPadding(dp(8), 0, 0, 0)
            })
            mountsContainer.addView(row)
        }
        if (config.mounts.isEmpty()) {
            mountsContainer.addView(TextView(this).apply {
                text = "（未配置，扫码后到管理页添加）"
                textSize = 12f; setTextColor(TEXT_DIM)
            })
        }

        // 管理信息
        adminView.text = "管理页：http://$ip:$port/admin  ·  密码：${config.password}"

        // 二维码
        val adminUrl = if (addresses.isNotEmpty()) "http://${addresses.first()}:$port/admin" else ""
        if (adminUrl.isNotBlank()) {
            val qrSize = dp(160)
            generateQrCode(adminUrl, qrSize)?.let { qrImageView.setImageBitmap(it) }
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
