package com.sr71.radar

import com.sr71.radar.ai.AiEngine
import com.sr71.radar.ai.AiNames
import com.sr71.radar.communication.BoardMaster
import com.sr71.radar.communication.ModbusSlave
import com.sr71.radar.communication.PpiMaster
import com.sr71.radar.communication.RadarMirror
import com.sr71.radar.config.AppConfig
import com.sr71.radar.control.BoardDetection
import com.sr71.radar.control.BoardReading
import com.sr71.radar.control.FaultHistory
import com.sr71.radar.control.RadarCycles
import com.sr71.radar.control.RadarDistancePolicy
import com.sr71.radar.control.RadarAlert
import com.sr71.radar.ui.BrakeConfirmation
import com.sr71.radar.control.Sr71Analysis
import com.sr71.radar.data.AlarmLog
import com.sr71.radar.data.RtpRecorder
import com.sr71.radar.data.UsbExporter
import com.sr71.radar.driver.SocketCan
import com.sr71.radar.protocol.Sr71Protocol
import com.sr71.radar.service.WatchdogService
import com.sr71.radar.ui.AlarmBannerView
import com.sr71.radar.ui.HudStyle
import com.sr71.radar.ui.ProxBarView
import com.sr71.radar.ui.RadarHudView
import com.sr71.radar.ui.StopPreviewPanel
import com.sr71.radar.ui.VideoPane

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.ScrollView
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.io.DataOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.min

/**
 * 矿用机车避障视频系统 — 安卓工业平板版（RK3568 · SocketCAN）
 * ===============================================================
 * 四雷达（前 ID=1 / 后 ID=2 / 左 ID=3 / 右 ID=4）+ 双海康 RTSP 视频。
 * 雷达开关 = 0x200 OutputType（0=none 停发目标 / 1=Objects），不写 NVM。
 * 前/左/右雷达扇形朝上，后雷达扇形朝下（dirDown 翻转绘制）。
 */
class MainActivity : AppCompatActivity() {

    companion object {
        /** CAN 看门狗熔断：连续重启 N 次仍无数据＝真断线，暂停自动恢复 10 分钟 */
        private const val CAN_RESTART_GIVEUP = 5
        private const val CAN_SUSPEND_MS = 10 * 60_000L

        /** 射线法判断点 (lo, la) 是否在多边形内 */
        fun pointInPoly(lo: Double, la: Double, poly: List<Pair<Double, Double>>): Boolean {
            val x = la; val y = lo
            var inside = false
            var j = poly.size - 1
            for (i in poly.indices) {
                val yi = poly[i].first; val xi = poly[i].second
                val yj = poly[j].first; val xj = poly[j].second
                if ((yi > y) != (yj > y) &&
                    x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
                j = i
            }
            return inside
        }
    }

    // ================= 四雷达通道 =================

    private data class SoftRegion(
        val pts: List<Pair<Double, Double>>,
        var action: String,
        var intruders: List<Sr71Protocol.RadarTarget> = emptyList(),
    )

    /** 每台雷达一套独立状态 */
    private class RadarChannel(val sensorId: Int, val name: String) {
        @Volatile var enabled = true                 // 输出开关（0x200 OutputType）
        @Volatile var versionText = ""
        @Volatile var radarState: Sr71Protocol.RadarState? = null
        @Volatile var regionState: Sr71Protocol.RegionState? = null
        @Volatile var frameCount = 0L
        @Volatile var measCount = -1
        @Volatile var lastTraffic = 0L
        @Volatile var lastFrameTs = 0L
        @Volatile var snapTargets: List<Sr71Protocol.RadarTarget> = emptyList()
        @Volatile var labels: Map<Int, Pair<String, Double>> = emptyMap()
        @Volatile var clusters: List<Sr71Analysis.Cluster> = emptyList()
        val softRegions = mutableListOf<SoftRegion>()
        var hwIntruders: List<Sr71Protocol.RadarTarget> = emptyList()
        var regionAppliedSeq = -1          // 默认区域是否已下发
        fun alive(now: Long) = now - lastFrameTs <= 2500
    }

    private val front = RadarChannel(1, "前雷达")
    private val rear = RadarChannel(2, "后雷达")
    private val left = RadarChannel(3, "左雷达")
    private val right = RadarChannel(4, "右雷达")
    private val channels = listOf(front, rear, left, right)
    private val chanMap = channels.associateBy { it.sensorId }
    private var activeChan = front         // 启动默认显示前雷达（ID=1）
    private val bootTs = System.currentTimeMillis()  // 启动时间戳（自动切换宽限用）
    private var inactiveSince = 0L         // 当前通道连续无数据起始（0=有数据）
    private var lastBeatTs = 0L            // 看门狗心跳时间戳
    private var lastTableTs = 0L           // 目标表格上次重建时间（2Hz 限频）

    // ---------- 视图 ----------
    private lateinit var radar: RadarHudView
    private lateinit var banner: AlarmBannerView
    private lateinit var prox: ProxBarView
    private lateinit var polyBar: LinearLayout
    private lateinit var btnPolyDone: Button
    private lateinit var tvClock: TextView
    private val connViews = mutableMapOf<RadarChannel, TextView>()
    private lateinit var tvNearest: TextView
    private lateinit var tvCount: TextView
    private lateinit var tvCanInfo: TextView
    private lateinit var tvRangeInfo: TextView
    private lateinit var scrim: FrameLayout
    private lateinit var panelTitle: TextView
    private lateinit var panelContent: LinearLayout
    private lateinit var videoFront: VideoPane
    private lateinit var videoRear: VideoPane
    private lateinit var rightCol: LinearLayout
    private lateinit var fullLayer: FrameLayout
    private val showButtons = mutableMapOf<RadarChannel, Button>()
    private val switchButtons = mutableMapOf<RadarChannel, Button>()
    private val distanceCycles = RadarCycles()
    private val detection = BoardDetection()
    private val faultHistory = FaultHistory()
    private val simulationMode = false
    private lateinit var brakeConfirmation: BrakeConfirmation
    private val stopPreview by lazy {
        StopPreviewPanel(this, simulationMode) { state ->
            detection.select(state)
            distanceCycles.select(state.enabledRadarIds)
            switchButtons.forEach { (ch, button) ->
                button.contentDescription = state.describeOutput(ch.sensorId, ch.name)
            }
        }
    }
    private var stConn: TextView? = null
    private var stFw: TextView? = null
    private var stCfg: TextView? = null
    private var stRegion: TextView? = null
    private var stCount: TextView? = null
    private var table: TableLayout? = null
    private var regionRows: LinearLayout? = null
    private var logTxt: TextView? = null
    private var etRegionId: EditText? = null
    private var etMaxOut: EditText? = null
    private var etP1Long: EditText? = null
    private var etP1Lat: EditText? = null
    private var etP2Long: EditText? = null
    private var etP2Lat: EditText? = null
    private lateinit var rangeBtns: List<Button>
    private lateinit var railBtns: List<Button>

    private val railKeys = listOf("status", "region", "target", "log", "setting")
    private val railNames = listOf("状态", "区域", "目标", "日志", "设置")
    private var curPanel: String? = null

    // ---------- CAN ----------
    private val socketCan = SocketCan()
    private var canFd = -1
    private val running = AtomicBoolean(false)
    private var rxThread: Thread? = null
    private var canWatchdog: Thread? = null
    @Volatile private var lastCanRestart = 0L
    // P1 熔断计数：收到任一雷达帧即归零（canRestartStreak=0 表示总线活着）
    @Volatile private var canRestartStreak = 0
    @Volatile private var canSuspendUntil = 0L
    @Volatile private var connected = false
    @Volatile private var connectTs = 0L

    // ---------- 报警状态 ----------
    private var alarmLevel = 0
    private var ppi: PpiMaster? = null
    private var modbus: ModbusSlave? = null
    private var board: BoardMaster? = null
    private var flash = false
    private var flashN = 0
    private var blink = false
    private var blinkN = 0

    // ---------- AI 视觉检测 ----------
    @Volatile private var aiEngine: AiEngine? = null
    private val aiRunning = AtomicBoolean(false)
    private var aiThread: Thread? = null
    private val aiPrefs by lazy {
        getSharedPreferences("ai_cfg", Context.MODE_PRIVATE)
    }
    private var tvAiStatus: TextView? = null
    private lateinit var btnAiF: Button
    private lateinit var btnAiR: Button
    private lateinit var aiConfBtns: MutableList<Pair<Button, Float>>

    // ---------- 录像 / 报警记录 / U 盘导出 ----------
    private val recDir by lazy { File(filesDir, "recordings").apply { mkdirs() } }
    private val alarmDir by lazy { File(filesDir, "alarm_records").apply { mkdirs() } }
    private val alarmLog by lazy { AlarmLog(alarmDir) }
    private val recFront by lazy { RtpRecorder("front", AppConfig.camFront, recDir) { logRaw(it) } }
    private val recRear by lazy { RtpRecorder("rear", AppConfig.camRear, recDir) { logRaw(it) } }
    private var usbExporter: UsbExporter? = null
    private var usbCard: LinearLayout? = null
    private var usbTitle: TextView? = null
    private var usbMsg: TextView? = null
    private var usbBar: android.widget.ProgressBar? = null

    private val handler = Handler(Looper.getMainLooper())
    private val tickRunnable = object : Runnable {
        override fun run() { tick(); handler.postDelayed(this, 50) }
    }

    // ================= 界面组装 =================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AppConfig.configured) {
            setContentView(android.widget.TextView(this).apply {
                text = "缺少有效的本机配置，设备未启动。请检查应用私有目录的 config.json。"
                gravity = android.view.Gravity.CENTER
            })
            return
        }
        // 用户主动打开或系统开机拉起时恢复正常守护；授权退出期间不会走到这里。
        WatchdogService.clearManualExit(this)
        WatchdogService.ensureRunning(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat
                .BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        buildUi()
        // 485 口仲裁：同一串口按 PPI（西门子 PLC）＞采集板＞对外 Modbus 排序。
        val ppiBlocksBoard = AppConfig.ppiEnable && AppConfig.boardEnable &&
                AppConfig.ppiDev == AppConfig.boardDev
        val ppiBlocksSlave = AppConfig.ppiEnable && AppConfig.modbusEnable &&
                AppConfig.ppiDev == AppConfig.modbusDev
        val boardBlocksSlave = AppConfig.boardEnable && !ppiBlocksBoard &&
                AppConfig.modbusEnable && AppConfig.modbusDev == AppConfig.boardDev
        if (AppConfig.ppiEnable) {
            ppi = PpiMaster(
                AppConfig.ppiDev, AppConfig.ppiAddr, AppConfig.ppiMasterAddr,
            ) { logRaw(it) }.also { it.start() }
            logRaw("PLC 位映射  M0.0 报警请求  M0.1 运行允许请求")
        }
        if (AppConfig.boardEnable) {
            if (ppiBlocksBoard) {
                logRaw("! ${AppConfig.boardDev} 已由西门子 PPI 占用，采集板主站自动停用")
            } else {
                board = BoardMaster(
                    AppConfig.boardDev, AppConfig.boardAddr,
                    AppConfig.modbusBaud, AppConfig.boardPollMs,
                    onLog = { logRaw(it) },
                    onInputEdge = { idx, on ->
                        logRaw(if (on) "◆ 采集板输入 IN$idx 有效" else "◇ 采集板输入 IN$idx 解除")
                    },
                    onOnline = { on ->
                        logRaw(if (on) "√ 采集板在线" else "× 采集板离线")
                    },
                ).also { it.start() }
            }
        }
        if (AppConfig.modbusEnable) {
            if (ppiBlocksSlave || boardBlocksSlave) {
                logRaw("! ${AppConfig.modbusDev} 已由其他 485 主站占用，对外 Modbus 从站自动停用")
            } else {
                modbus = ModbusSlave(AppConfig.modbusDev, AppConfig.modbusAddr) { logRaw(it) }
                    .also { it.start() }
            }
        }
        handler.post(tickRunnable)
        // AI 视觉：读取配置 → 后台加载模型 → 启动检测线程
        loadAiCfg()
        Thread {
            try {
                aiEngine = AiEngine(this)
                logRaw("√ AI 模型已加载（YOLOv8n · 416）")
            } catch (t: Throwable) {
                android.util.Log.e("SR71AI", "模型加载失败", t)
                logRaw("× AI 模型加载失败：${t.message}")
            }
        }.start()
        aiRunning.set(true)
        aiThread = Thread({
            // AI 是"尽力而为"任务：降到后台优先级，把 CPU 让给视频解码/渲染/网络线程，
            // 否则多目标场景下 AI 推理会把四核 A55 吃满、视频被拖慢放
            android.os.Process.setThreadPriority(
                android.os.Process.THREAD_PRIORITY_BACKGROUND)
            aiLoop()
        }, "AiWorker").apply {
            isDaemon = true
            start()
        }
        if (AppConfig.canIface.isNotBlank()) Thread { if (bringUpCan()) openCan() }.start()
        // 双路录像 + U 盘自动导出
        // 启动先修复上次异常退出留下的坏段（断电/强杀无 moov），再开始录像
        Thread { RtpRecorder.repairOrphans(recDir) { logRaw(it) } }.start()
        if (AppConfig.camFront.isNotBlank()) recFront.start()
        if (AppConfig.camRear.isNotBlank()) recRear.start()
        usbExporter = UsbExporter(
            runRoot = { cmd -> runRoot(cmd) },
            sources = listOf(recDir to "REC", alarmDir to "ALM"),
            onLog = { logRaw(it) },
        ) { st, prog, total, msg ->
            handler.post { onUsbState(st, prog, total, msg) }
        }.also { it.start() }
    }

    override fun onDestroy() {
        mirror?.close()
        mirror = null
        if (!AppConfig.configured) { super.onDestroy(); return }
        running.set(false)
        aiRunning.set(false)
        aiThread?.join(1000)
        aiEngine?.close()
        handler.removeCallbacks(tickRunnable)
        ppi?.stop()
        modbus?.stop()
        board?.stop()
        recFront.stop()
        recRear.stop()
        usbExporter?.stop()
        videoFront.releasePlayer()
        videoRear.releasePlayer()
        rxThread?.join(1500)
        if (canFd >= 0) socketCan.socketcanClose(canFd)
        super.onDestroy()
    }

    override fun onBackPressed() {
        if (!AppConfig.configured) { finish(); return }
        when {
            videoFront.isFullscreen -> shrinkVideo(videoFront)
            videoRear.isFullscreen -> shrinkVideo(videoRear)
            videoFront.isCorridorDrawing() -> videoFront.cancelCorridorDraw()
            videoRear.isCorridorDrawing() -> videoRear.cancelCorridorDraw()
            radar.drawMode != null -> radar.cancelDraw()
            scrim.visibility == View.VISIBLE -> closePanel()
            else -> showExitDialog()        // 退出需要密码
        }
    }

    // 退出密码框
    private fun showExitDialog() {
        val et = EditText(this)
        et.inputType = android.text.InputType.TYPE_CLASS_TEXT or
            android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        et.hint = "请输入退出密码"
        android.app.AlertDialog.Builder(this)
            .setTitle("退出系统")
            .setMessage("退出本系统需要输入密码")
            .setView(et)
            .setPositiveButton("确认退出") { _, _ ->
                if (et.text.toString() == AppConfig.adminPw) {
                    authorizedExit()
                } else {
                    Toast.makeText(this, "密码错误", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /**
     * 正常退出必须先落盘授权标记并停止独立看门狗，否则 finishAffinity 后
     * 30 秒内会被误判为崩溃而重新拉起。异常崩溃路径不写该标记，仍可自愈。
     */
    private fun authorizedExit() {
        WatchdogService.authorizeManualExit(this)
        stopService(Intent(this, WatchdogService::class.java))

        // 本软件若被设为默认桌面，仅 finishAffinity 会被系统立即作为 HOME 再开。
        // 先解除默认桌面并复查结果；失败时保留当前界面，引导人工恢复系统桌面。
        if (isDefaultHome()) {
            val cleared = runRoot("cmd package clear-home-activity --user 0") &&
                    !isDefaultHome()
            if (!cleared) {
                android.app.AlertDialog.Builder(this)
                    .setTitle("需要恢复系统桌面")
                    .setMessage("本软件是默认桌面，当前无法自动解除。看门狗已暂停。\n\n" +
                            "请点“打开设置”，把默认桌面改为系统桌面，然后返回本软件再次退出。")
                    .setPositiveButton("打开设置") { _, _ -> openHomeSettings() }
                    .setNegativeButton("暂不退出", null)
                    .show()
                return
            }
        }

        try {
            val home = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(home)
        } catch (e: Exception) {
            android.util.Log.w("SR71EXIT", "打开系统桌面失败：${e.message}")
        }
        finishAffinity()
    }

    @Suppress("DEPRECATION")
    private fun isDefaultHome(): Boolean {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
        return resolved?.activityInfo?.packageName == packageName
    }

    private fun openHomeSettings() {
        try {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (e2: Exception) {
                Toast.makeText(this, "无法打开系统设置，请手动恢复默认桌面",
                    Toast.LENGTH_LONG).show()
            }
        }
    }

    // ---------- U 盘导出提示卡 ----------
    private fun onUsbState(st: UsbExporter.State, prog: Int, total: Int, msg: String) {
        val card = usbCard ?: return
        when (st) {
            UsbExporter.State.INSERTED -> {
                card.visibility = View.VISIBLE
                usbTitle?.text = "⬇ 检测到 U 盘"
                usbMsg?.text = msg
                usbBar?.visibility = View.GONE
            }
            UsbExporter.State.COPYING -> {
                card.visibility = View.VISIBLE
                usbTitle?.text = "⬇ 正在导出到 U 盘"
                usbMsg?.text = msg
                usbBar?.visibility = View.VISIBLE
                usbBar?.max = total
                usbBar?.progress = prog
            }
            UsbExporter.State.DONE -> {
                card.visibility = View.VISIBLE
                usbTitle?.text = "√ 导出完成"
                usbMsg?.text = msg
                usbBar?.visibility = View.GONE
            }
            UsbExporter.State.FAIL -> {
                card.visibility = View.VISIBLE
                usbTitle?.text = "× 导出失败"
                usbMsg?.text = msg
                usbBar?.visibility = View.GONE
            }
            UsbExporter.State.REMOVED -> card.visibility = View.GONE
        }
    }

    // ---------- 控件样式助手 ----------

    private fun chipBg(): GradientDrawable {
        val bg = GradientDrawable()
        bg.setColor(Color.argb(190, 10, 18, 30))
        bg.setStroke(1, HudStyle.PANEL_EDGE)
        bg.cornerRadius = 10f
        return bg
    }

    private fun styleBtn(b: Button, minW: Int = 0): Button {
        val bg = GradientDrawable()
        bg.setColor(HudStyle.PANEL)
        bg.setStroke(1, HudStyle.GRID_MAJOR)
        bg.cornerRadius = 22f
        b.background = bg
        b.setTextColor(Color.parseColor("#9FB3C8"))
        b.textSize = 13f
        b.typeface = Typeface.DEFAULT_BOLD
        if (minW > 0) b.minWidth = minW
        b.setPadding(14, 4, 14, 4)
        return b
    }

    private fun setBtnActive(b: Button, on: Boolean) {
        val bg = GradientDrawable()
        if (on) {
            bg.setColor(HudStyle.ACCENT); bg.setStroke(1, HudStyle.ACCENT)
            b.setTextColor(HudStyle.BG)
        } else {
            bg.setColor(HudStyle.PANEL); bg.setStroke(1, HudStyle.GRID_MAJOR)
            b.setTextColor(Color.parseColor("#9FB3C8"))
        }
        bg.cornerRadius = 22f
        b.background = bg
    }

    private fun statusRow(name: String): Pair<LinearLayout, TextView> {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(0, 5, 0, 5)
        val n = TextView(this)
        n.text = name
        n.setTextColor(HudStyle.TXT_DIM); n.textSize = 13f
        n.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        val v = TextView(this)
        v.setTextColor(HudStyle.TXT); v.textSize = 13f
        v.typeface = Typeface.DEFAULT_BOLD
        v.gravity = Gravity.RIGHT
        row.addView(n); row.addView(v)
        return row to v
    }

    private fun styleEdit(e: EditText): EditText {
        val bg = GradientDrawable()
        bg.setColor(Color.parseColor("#0A1218"))
        bg.setStroke(1, HudStyle.GRID_MAJOR)
        bg.cornerRadius = 4f
        e.background = bg
        e.setTextColor(HudStyle.TXT)
        e.setTextSize(12f)
        e.typeface = Typeface.MONOSPACE
        e.setPadding(8, 4, 8, 4)
        e.inputType = android.text.InputType.TYPE_CLASS_NUMBER or
            android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or
            android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
        return e
    }

    // ---------- 布局 ----------

    private fun buildUi() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(HudStyle.BG)

        // ===== 顶栏 =====
        val topBar = RelativeLayout(this)
        topBar.setBackgroundColor(Color.parseColor("#0A1622"))
        val leftBlock = LinearLayout(this)
        leftBlock.orientation = LinearLayout.VERTICAL
        val company = TextView(this)
        company.text = "电子围栏"
        company.setTextColor(HudStyle.GOLD); company.textSize = 14f
        company.typeface = Typeface.DEFAULT_BOLD
        val sub = TextView(this)
        sub.text = "SR71 77GHz 毫米波雷达 ×4 · CAN · 前后双视频"
        sub.setTextColor(HudStyle.TXT_DIM); sub.textSize = 10f
        sub.typeface = Typeface.MONOSPACE
        leftBlock.addView(company); leftBlock.addView(sub)
        val llp = RelativeLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        llp.addRule(RelativeLayout.ALIGN_PARENT_LEFT)
        llp.addRule(RelativeLayout.CENTER_VERTICAL)
        llp.setMargins(16, 0, 0, 0)
        topBar.addView(leftBlock, llp)

        val title = TextView(this)
        title.text = "矿用机车避障视频系统"
        title.setTextColor(HudStyle.TXT); title.textSize = 18f
        title.typeface = Typeface.DEFAULT_BOLD
        title.letterSpacing = 0.12f
        val tlp = RelativeLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        tlp.addRule(RelativeLayout.CENTER_IN_PARENT)
        topBar.addView(title, tlp)

        val rightRow = LinearLayout(this)
        rightRow.orientation = LinearLayout.HORIZONTAL
        rightRow.gravity = Gravity.CENTER_VERTICAL
        val rngs = listOf(8.0, 12.0, 20.0)
        val btns = mutableListOf<Button>()
        rngs.forEachIndexed { i, r ->
            val b = styleBtn(Button(this))
            b.text = "${r.toInt()}m"
            b.textSize = 12f
            b.minWidth = 52
            b.setPadding(8, 0, 8, 0)
            val lpb = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, 32)
            lpb.setMargins(if (i == 0) 0 else 6, 0, 0, 0)
            rightRow.addView(b, lpb)
            b.setOnClickListener {
                radar.viewRange = r
                prox.viewRange = r
                btns.forEachIndexed { j, bb -> setBtnActive(bb, j == i) }
                radar.invalidate()
                prox.invalidate()
            }
            btns.add(b)
        }
        rangeBtns = btns
        setBtnActive(btns[1], true)
        tvClock = TextView(this)
        tvClock.setTextColor(HudStyle.ACCENT); tvClock.textSize = 16f
        tvClock.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        tvClock.setPadding(16, 0, 0, 0)
        rightRow.addView(tvClock)
        // 四雷达连接指示：前 / 后 / 左 / 右
        channels.forEachIndexed { i, ch ->
            val tv = TextView(this)
            tv.text = "${ch.name.first()}·—"
            tv.textSize = 12f
            tv.typeface = Typeface.DEFAULT_BOLD
            tv.setTextColor(HudStyle.TXT_DIM)
            tv.setPadding(if (i == 0) 12 else 7, 0, 0, 0)
            rightRow.addView(tv)
            connViews[ch] = tv
        }
        val rlp = RelativeLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        rlp.addRule(RelativeLayout.ALIGN_PARENT_RIGHT)
        rlp.addRule(RelativeLayout.CENTER_VERTICAL)
        rlp.setMargins(0, 0, 14, 0)
        topBar.addView(rightRow, rlp)
        root.addView(topBar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 56))

        val gold = View(this)
        gold.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.TRANSPARENT, HudStyle.GOLD, Color.TRANSPARENT))
        root.addView(gold, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 2))

        // ===== 主区：左雷达 + 右视频列（模块化分区，互不遮挡） =====
        val mainRow = LinearLayout(this)
        mainRow.orientation = LinearLayout.HORIZONTAL

        // 左：雷达区（雷达图 + 悬浮横幅 + 画区确认条，面板滑出层在后面加）
        val radarWrap = FrameLayout(this)
        radar = RadarHudView(this)
        radar.dirDown = (activeChan == rear)
        radarWrap.addView(radar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // 悬浮报警横幅
        banner = AlarmBannerView(this)
        banner.visibility = View.GONE
        banner.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, 14f)
            }
        }
        banner.clipToOutline = true
        val blp = FrameLayout.LayoutParams(554, 46)
        blp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        blp.setMargins(0, 10, 0, 0)
        radarWrap.addView(banner, blp)

        // 多边形确认条
        polyBar = LinearLayout(this)
        polyBar.orientation = LinearLayout.HORIZONTAL
        polyBar.gravity = Gravity.CENTER
        polyBar.setPadding(16, 4, 16, 4)
        val pbg = GradientDrawable()
        pbg.setColor(Color.argb(230, 11, 20, 29))
        pbg.setStroke(1, HudStyle.NEON)
        pbg.cornerRadius = 24f
        polyBar.background = pbg
        btnPolyDone = styleBtn(Button(this))
        btnPolyDone.text = "✔ 完成"
        btnPolyDone.setOnClickListener { radar.finishPoly() }
        val btnPolyCancel = styleBtn(Button(this))
        btnPolyCancel.text = "✖ 取消"
        btnPolyCancel.setOnClickListener { radar.cancelDraw() }
        polyBar.addView(btnPolyDone)
        polyBar.addView(btnPolyCancel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).also { it.setMargins(12, 0, 0, 0) })
        polyBar.visibility = View.GONE
        val flp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        flp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        flp.setMargins(0, 66, 0, 0)
        radarWrap.addView(polyBar, flp)

        // 右：视频列（上=前 / 下=后，点击切换全屏）
        rightCol = LinearLayout(this)
        rightCol.orientation = LinearLayout.VERTICAL
        rightCol.setPadding(8, 8, 8, 8)
        rightCol.setBackgroundColor(Color.parseColor("#070D14"))
        videoFront = VideoPane(this)
        videoFront.bind("前视频", AppConfig.camFront)
        videoFront.onToggleFull = { toggleVideoFull(it) }
        rightCol.addView(videoFront, StopPreviewPanel.videoLayout())
        rightCol.addView(View(this), LinearLayout.LayoutParams(1, 8))
        videoRear = VideoPane(this)
        videoRear.bind("后视频", AppConfig.camRear)
        videoRear.onToggleFull = { toggleVideoFull(it) }
        rightCol.addView(videoRear, StopPreviewPanel.videoLayout())
        rightCol.addView(stopPreview, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, StopPreviewPanel.HEIGHT))
        // AI 轨道/走廊绘制完成回调
        videoFront.onCorridorDrawn = { p, pts -> onCorridorDrawn(p, pts) }
        videoRear.onCorridorDrawn = { p, pts -> onCorridorDrawn(p, pts) }

        // 滑出面板
        scrim = FrameLayout(this)
        scrim.setBackgroundColor(Color.argb(110, 0, 0, 0))
        scrim.visibility = View.GONE
        scrim.isClickable = true
        scrim.setOnClickListener { closePanel() }
        val panelBox = LinearLayout(this)
        panelBox.orientation = LinearLayout.VERTICAL
        val pbbg = GradientDrawable()
        pbbg.setColor(Color.parseColor("#F208121C"))
        pbbg.setStroke(1, HudStyle.PANEL_EDGE)
        panelBox.background = pbbg
        panelBox.isClickable = true
        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.setPadding(14, 10, 10, 8)
        panelTitle = TextView(this)
        panelTitle.setTextColor(HudStyle.ACCENT)
        panelTitle.textSize = 15f
        panelTitle.typeface = Typeface.DEFAULT_BOLD
        head.addView(panelTitle, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val btnClose = Button(this)
        btnClose.text = "✕"
        btnClose.textSize = 15f
        btnClose.setTextColor(HudStyle.TXT_DIM)
        btnClose.background = null
        btnClose.setOnClickListener { closePanel() }
        head.addView(btnClose, LinearLayout.LayoutParams(60, 52))
        panelBox.addView(head)
        val div = View(this)
        div.setBackgroundColor(HudStyle.PANEL_EDGE)
        panelBox.addView(div, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 1))
        val panelScroll = ScrollView(this)
        panelContent = LinearLayout(this)
        panelContent.orientation = LinearLayout.VERTICAL
        panelContent.setPadding(14, 10, 14, 14)
        panelScroll.addView(panelContent)
        panelBox.addView(panelScroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val pblp = FrameLayout.LayoutParams(340, ViewGroup.LayoutParams.MATCH_PARENT)
        pblp.gravity = Gravity.RIGHT
        scrim.addView(panelBox, pblp)
        radarWrap.addView(scrim, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // ===== 组装主区：左雷达 + 右视频列 =====
        mainRow.addView(radarWrap, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        mainRow.addView(rightCol, LinearLayout.LayoutParams(
            468, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(mainRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // ===== 底栏：四路控制与功能入口分两行，保证 1280×800 横屏可触控 =====
        val bottomBar = LinearLayout(this)
        bottomBar.orientation = LinearLayout.VERTICAL
        bottomBar.setPadding(12, 3, 12, 3)
        bottomBar.setBackgroundColor(Color.parseColor("#0A1622"))

        val controlRow = LinearLayout(this)
        controlRow.orientation = LinearLayout.HORIZONTAL
        controlRow.gravity = Gravity.CENTER_VERTICAL
        val labShow = TextView(this)
        labShow.text = "显示"
        labShow.setTextColor(HudStyle.TXT_DIM); labShow.textSize = 12f
        controlRow.addView(labShow)
        channels.forEachIndexed { i, ch ->
            val b = styleBtn(Button(this))
            b.text = ch.name.first().toString()
            b.contentDescription = "显示${ch.name}，ID ${ch.sensorId}"
            b.textSize = 13f; b.setPadding(6, 0, 6, 0)
            b.setOnClickListener { showChannel(ch) }
            controlRow.addView(b, LinearLayout.LayoutParams(58, 44).also {
                it.setMargins(if (i == 0) 7 else 4, 0, 0, 0) })
            showButtons[ch] = b
        }
        val labSwitch = TextView(this)
        labSwitch.text = "输出"
        labSwitch.setTextColor(HudStyle.TXT_DIM); labSwitch.textSize = 12f
        labSwitch.setPadding(12, 0, 0, 0)
        controlRow.addView(labSwitch)
        channels.forEachIndexed { i, ch ->
            val b = styleBtn(Button(this))
            b.textSize = 11f; b.setPadding(4, 0, 4, 0)
            b.setOnClickListener { toggleRadar(ch) }
            controlRow.addView(b, LinearLayout.LayoutParams(84, 44).also {
                it.setMargins(if (i == 0) 7 else 4, 0, 0, 0) })
            switchButtons[ch] = b
        }
        tvCanInfo = TextView(this)
        tvCanInfo.text = "${AppConfig.canBitrate / 1000}K ▪ 等待数据…"
        tvCanInfo.textSize = 10f
        tvCanInfo.typeface = Typeface.MONOSPACE
        tvCanInfo.setTextColor(HudStyle.blend(HudStyle.ACCENT, HudStyle.BG, 0.35f))
        controlRow.addView(tvCanInfo, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).also { it.setMargins(10, 0, 0, 0) })
        controlRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        val nearBox = LinearLayout(this)
        nearBox.orientation = LinearLayout.VERTICAL
        nearBox.gravity = Gravity.CENTER_HORIZONTAL
        val labNear = TextView(this)
        labNear.text = "最近目标距离"
        labNear.setTextColor(HudStyle.TXT_DIM); labNear.textSize = 9f
        nearBox.addView(labNear)
        val nearRow = LinearLayout(this)
        nearRow.orientation = LinearLayout.HORIZONTAL
        nearRow.gravity = Gravity.CENTER_VERTICAL
        tvNearest = TextView(this)
        tvNearest.text = "—"
        tvNearest.setTextColor(HudStyle.NEON); tvNearest.textSize = 20f
        tvNearest.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        nearRow.addView(tvNearest)
        tvCount = TextView(this)
        tvCount.text = "目标 0 个"
        tvCount.setTextColor(HudStyle.TXT_DIM); tvCount.textSize = 11f
        tvCount.setPadding(8, 0, 0, 0)
        nearRow.addView(tvCount)
        prox = ProxBarView(this)
        nearRow.addView(prox, LinearLayout.LayoutParams(76, 12).also {
            it.setMargins(8, 0, 0, 0) })
        nearBox.addView(nearRow)
        controlRow.addView(nearBox)
        bottomBar.addView(controlRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 50))

        val functionRow = LinearLayout(this)
        functionRow.orientation = LinearLayout.HORIZONTAL
        functionRow.gravity = Gravity.CENTER_VERTICAL
        tvRangeInfo = TextView(this)
        tvRangeInfo.tag = "distance-result"
        tvRangeInfo.textSize = 16f
        tvRangeInfo.typeface = Typeface.DEFAULT_BOLD
        tvRangeInfo.setTextColor(HudStyle.blend(HudStyle.ACCENT, HudStyle.BG, 0.35f))
        functionRow.addView(tvRangeInfo)
        functionRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val railList = mutableListOf<Button>()
        railKeys.forEachIndexed { i, key ->
            val b = Button(this)
            b.text = railNames[i]
            b.textSize = 15f
            b.typeface = Typeface.DEFAULT_BOLD
            setRailBtn(b, false)
            b.setOnClickListener {
                if (curPanel == key) closePanel() else openPanel(key)
            }
            val rbp = LinearLayout.LayoutParams(84, 46)
            rbp.setMargins(if (i == 0) 10 else 6, 0, 0, 0)
            functionRow.addView(b, rbp)
            railList.add(b)
        }
        railBtns = railList
        bottomBar.addView(functionRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 52))

        root.addView(bottomBar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 112))
        updateRangeInfo()
        refreshChanButtons()

        // 全屏视频层（默认隐藏）
        val rootFrame = FrameLayout(this)
        rootFrame.addView(root, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        fullLayer = FrameLayout(this)
        fullLayer.setBackgroundColor(Color.BLACK)
        fullLayer.visibility = View.GONE
        rootFrame.addView(fullLayer, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // U 盘导出提示卡（居中悬浮，默认隐藏；插入/导出中/完成三态提示）
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.gravity = Gravity.CENTER_HORIZONTAL
        val cbg = GradientDrawable()
        cbg.setColor(Color.argb(245, 10, 22, 34))
        cbg.setStroke(2, HudStyle.NEON)
        cbg.cornerRadius = 16f
        card.background = cbg
        card.setPadding(32, 22, 32, 22)
        val ctitle = TextView(this)
        ctitle.text = "⬇ 检测到 U 盘"
        ctitle.setTextColor(HudStyle.NEON)
        ctitle.textSize = 20f
        ctitle.typeface = Typeface.DEFAULT_BOLD
        ctitle.gravity = Gravity.CENTER
        card.addView(ctitle, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val cmsg = TextView(this)
        cmsg.text = ""
        cmsg.setTextColor(HudStyle.TXT)
        cmsg.textSize = 14f
        cmsg.gravity = Gravity.CENTER
        cmsg.setPadding(0, 10, 0, 0)
        card.addView(cmsg, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val cbar = android.widget.ProgressBar(this, null,
            android.R.attr.progressBarStyleHorizontal)
        cbar.max = 100
        cbar.visibility = View.GONE
        card.addView(cbar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 14).also { it.setMargins(0, 16, 0, 0) })
        card.visibility = View.GONE
        val clp2 = FrameLayout.LayoutParams(560, ViewGroup.LayoutParams.WRAP_CONTENT)
        clp2.gravity = Gravity.CENTER
        rootFrame.addView(card, clp2)
        usbCard = card
        usbTitle = ctitle
        usbMsg = cmsg
        usbBar = cbar

        brakeConfirmation = BrakeConfirmation(this) { id ->
            detection.acknowledge(id)
            if (simulationMode) stopPreview.onSelectionChanged?.invoke() else renderDistance(false)
        }
        rootFrame.addView(brakeConfirmation, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(rootFrame)

        radar.onRegionDrawn = { pts -> onRegionDrawn(pts) }
        radar.onDrawModeChanged = { mode ->
            polyBar.visibility = if (mode == "poly") View.VISIBLE else View.GONE
            btnPolyDone.isEnabled = radar.canFinishPoly()
        }
    }

    // ---------- 视频窗全屏/还原 ----------

    private fun toggleVideoFull(p: VideoPane) {
        if (p.isFullscreen) shrinkVideo(p) else expandVideo(p)
    }

    private fun expandVideo(p: VideoPane) {
        (p.parent as? ViewGroup)?.removeView(p)
        p.toggleFullscreen()
        fullLayer.addView(p, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        fullLayer.visibility = View.VISIBLE
    }

    private fun shrinkVideo(p: VideoPane) {
        (p.parent as? ViewGroup)?.removeView(p)
        p.toggleFullscreen()
        fullLayer.visibility = View.GONE
        val lp = StopPreviewPanel.videoLayout()
        // 前窗放回索引 0，后窗放回索引 2（中间是 8px 间隔条）
        rightCol.addView(p, if (p == videoFront) 0 else 2, lp)
    }

    // ---------- 雷达显示切换 / 输出开关 ----------

    private fun showChannel(ch: RadarChannel) {
        activeChan = ch
        radar.dirDown = (ch == rear)
        refreshChanButtons()
        updateRangeInfo()
        if (curPanel == "region") rebuildRegionRows()
        logRaw("· 显示切换到 ${ch.name}（ID=${ch.sensorId}）")
    }

    private fun toggleRadar(ch: RadarChannel) {
        ch.enabled = !ch.enabled
        // 0x200 OutputType：开=Objects(1)，关=none(0)，不写 NVM
        sendFrame(Sr71Protocol.msgId(Sr71Protocol.MSG_RADAR_CFG, ch.sensorId),
                  Sr71Protocol.buildOutputSwitch(ch.enabled))
        if (!ch.enabled) {
            ch.snapTargets = emptyList()
            ch.hwIntruders = emptyList()
            ch.softRegions.forEach { it.intruders = emptyList() }
            if (ch == activeChan) {
                radar.targets = emptyList()
                radar.intruderIds = emptySet()
                radar.clusters = emptyList()
                radar.trails = emptyMap()
                radar.invalidate()
            }
        }
        logRaw("· ${ch.name}（ID=${ch.sensorId}）输出已${if (ch.enabled) "打开" else "关闭"}")
        if (ch.enabled && !activeChan.alive(System.currentTimeMillis())) {
            showChannel(ch)   // 刚打开的自动切过去显示
        }
        refreshChanButtons()
    }

    private fun refreshChanButtons() {
        stopPreview.showOutputs(channels.filter { it.enabled }.associate { it.sensorId to it.name })
        // 四路显示切换按钮：当前显示的雷达高亮
        for ((ch, b) in showButtons) setBtnActive(b, activeChan == ch)
        // 四路独立输出开关：文字+颜色表示输出状态
        for ((ch, b) in switchButtons) {
            b.text = "${ch.name} ${if (ch.enabled) "开" else "关"}"
            val bg = GradientDrawable()
            if (ch.enabled) {
                bg.setColor(Color.parseColor("#14352A"))
                bg.setStroke(1, HudStyle.NEON)
                b.setTextColor(HudStyle.NEON)
            } else {
                bg.setColor(HudStyle.PANEL)
                bg.setStroke(1, HudStyle.GRID_MAJOR)
                b.setTextColor(HudStyle.TXT_DIM)
            }
            bg.cornerRadius = 22f
            b.background = bg
        }
    }

    // ---------- 滑出面板 ----------

    private fun setRailBtn(b: Button, on: Boolean) {
        val bg = GradientDrawable()
        if (on) {
            bg.setColor(HudStyle.ACCENT); bg.setStroke(1, HudStyle.ACCENT)
            b.setTextColor(HudStyle.BG)
        } else {
            bg.setColor(Color.argb(200, 10, 18, 30))
            bg.setStroke(1, HudStyle.GRID_MAJOR)
            b.setTextColor(Color.parseColor("#9FB3C8"))
        }
        bg.cornerRadius = 16f
        b.background = bg
    }

    private fun openPanel(key: String) {
        curPanel = key
        val i = railKeys.indexOf(key)
        panelTitle.text = railTitles(i)
        panelContent.removeAllViews()
        when (key) {
            "status" -> fillStatus(panelContent)
            "region" -> fillRegions(panelContent)
            "target" -> fillTargets(panelContent)
            "log" -> fillLog(panelContent)
            "setting" -> fillSettings(panelContent)
        }
        railBtns.forEachIndexed { j, b -> setRailBtn(b, j == i) }
        if (scrim.visibility != View.VISIBLE) scrim.visibility = View.VISIBLE
    }

    private fun closePanel() {
        curPanel = null
        railBtns.forEach { setRailBtn(it, false) }
        scrim.visibility = View.GONE
    }

    private fun railTitles(i: Int): String {
        val base = listOf("▍ 系统状态", "▍ 软件报警区域（最多 3 个）", "▍ 目标列表",
                          "▍ 收发日志", "▍ 碰撞检测区域设置（雷达内置）")[i]
        return if (i == 1 || i == 2 || i == 4)
            "$base　—　当前：${activeChan.name}（ID=${activeChan.sensorId}）" else base
    }

    // ---------- 面板内容 ----------

    private fun fillStatus(c: LinearLayout) {
        for (ch in channels) {
            val t = TextView(this)
            t.text = if (ch == activeChan) "▍ ${ch.name}（显示中）" else "▍ ${ch.name}"
            t.setTextColor(if (ch == activeChan) HudStyle.ACCENT else HudStyle.TXT)
            t.textSize = 14f; t.typeface = Typeface.DEFAULT_BOLD
            t.setPadding(0, if (ch == front) 0 else 10, 0, 4)
            c.addView(t)
            val (r1, v1) = statusRow("连接 / 输出")
            v1.text = chanConnText(ch)
            v1.setTextColor(chanConnColor(ch))
            c.addView(r1)
            val (r2, v2) = statusRow("固件版本")
            v2.text = ch.versionText.ifEmpty { "—" }; c.addView(r2)
            val (r3, v3) = statusRow("帧计数 / 测量周期")
            v3.text = "${ch.frameCount} / ${ch.measCount}"; c.addView(r3)
            val (r4, v4) = statusRow("硬件检测区域")
            v4.text = ch.regionState?.let { "区域${it.regionId} 激活" } ?: "未激活"
            c.addView(r4)
            if (ch == activeChan) { stConn = v1; stFw = v2; stCount = null; stCfg = null; stRegion = v4 }
        }
        // ---- 485 西门子 S7-200 PPI 状态 ----
        ppi?.let { pp ->
            val pt = TextView(this)
            pt.text = "▍ 485 西门子 PLC（PPI）"
            pt.setTextColor(HudStyle.ACCENT); pt.textSize = 14f
            pt.typeface = Typeface.DEFAULT_BOLD
            pt.setPadding(0, 10, 0, 4)
            c.addView(pt)
            val (pr1, pv1) = statusRow("连接 / 参数")
            pv1.text = (if (pp.online) "在线" else "离线 / 重连中") +
                    "（站 ${AppConfig.ppiAddr}，9600 8E1）"
            pv1.setTextColor(if (pp.online) HudStyle.NEON else HudStyle.TXT_DIM)
            c.addView(pr1)
            val (pr2, pv2) = statusRow("M0.0 / M0.1")
            pv2.text = if (pp.confirmedMask >= 0)
                (0 until 2).joinToString(" / ") { i -> "${(pp.confirmedMask ushr i) and 1}" }
            else "待确认"
            c.addView(pr2)
            val (pr3, pv3) = statusRow("写入 成功/失败")
            pv3.text = "${pp.writeOkCount} / ${pp.writeErrCount}"
            c.addView(pr3)
        }
        // ---- 485 采集板状态 ----
        board?.let { bd ->
            val bt = TextView(this)
            bt.text = "▍ 485 采集板（继电器 / 开关量）"
            bt.setTextColor(HudStyle.ACCENT); bt.textSize = 14f
            bt.typeface = Typeface.DEFAULT_BOLD
            bt.setPadding(0, 10, 0, 4)
            c.addView(bt)
            val (br1, bv1) = statusRow("连接 / 地址")
            bv1.text = if (bd.online) "在线（地址 ${AppConfig.boardAddr}）" else "离线 / 未接线"
            bv1.setTextColor(if (bd.online) HudStyle.NEON else HudStyle.TXT_DIM)
            c.addView(br1)
            val (br2, bv2) = statusRow("输入 IN1-IN6")
            bv2.text = (0 until 6).joinToString(" ") { i ->
                if ((bd.inputMask ushr i) and 1 == 1) "IN${i + 1}■" else "IN${i + 1}□"
            }
            c.addView(br2)
            val (br3, bv3) = statusRow("继电器 K1-K4")
            bv3.text = (0 until 4).joinToString(" ") { i ->
                if ((bd.relayMask ushr i) and 1 == 1) "K${i + 1}●" else "K${i + 1}○"
            }
            c.addView(br3)
            val (br4, bv4) = statusRow("固件 / 运行 / 拨码")
            bv4.text = if (bd.online)
                "V${bd.fwVersion shr 8}.${bd.fwVersion and 0xFF} / ${bd.uptimeS}s / ${bd.dipValue}"
            else "—"
            c.addView(br4)
            val (br5, bv5) = statusRow("轮询 成功/失败")
            bv5.text = "${bd.pollOkCount} / ${bd.pollErrCount}"
            c.addView(br5)
        }
        val div = View(this)
        div.setBackgroundColor(HudStyle.PANEL_EDGE)
        c.addView(div, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 1).also { it.setMargins(0, 10, 0, 10) })
        val lt = TextView(this)
        lt.text = "▍ 图例"
        lt.setTextColor(HudStyle.ACCENT); lt.textSize = 14f
        lt.typeface = Typeface.DEFAULT_BOLD
        lt.setPadding(0, 0, 0, 6)
        c.addView(lt)
        val rows = listOf(
            HudStyle.LABEL_COLORS[Sr71Analysis.LABEL_STATIC]!! to "固定物 — 静止不动的物体",
            HudStyle.LABEL_COLORS[Sr71Analysis.LABEL_PERSON]!! to "疑似人 — 步行速度移动",
            HudStyle.LABEL_COLORS[Sr71Analysis.LABEL_CAR]!! to "疑似车 — 快速移动目标",
            HudStyle.DANGER to "入侵报警 — 进入检测区域，声光报警",
        )
        for ((col, txt) in rows) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(0, 3, 0, 3)
            val dot = TextView(this)
            dot.text = "●"; dot.setTextColor(col); dot.textSize = 14f
            val t = TextView(this)
            t.text = txt; t.setTextColor(HudStyle.TXT_DIM); t.textSize = 12f
            t.setPadding(10, 0, 0, 0)
            row.addView(dot); row.addView(t)
            c.addView(row)
        }
    }

    private fun chanConnText(ch: RadarChannel): String {
        val a = ch.alive(System.currentTimeMillis())
        return when {
            !ch.enabled -> "输出已关闭"
            a -> "数据接收中"
            else -> "无数据（检查接线）"
        }
    }

    private fun chanConnColor(ch: RadarChannel): Int {
        val a = ch.alive(System.currentTimeMillis())
        return when {
            !ch.enabled -> HudStyle.TXT_DIM
            a -> HudStyle.NEON
            else -> HudStyle.DANGER
        }
    }

    private fun fillRegions(c: LinearLayout) {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val btnR = styleBtn(Button(this))
        btnR.text = "＋ 画矩形区域"
        btnR.setOnClickListener { closePanel(); radar.startDraw("rect") }
        val btnP = styleBtn(Button(this))
        btnP.text = "＋ 画多边形/梯形"
        btnP.setOnClickListener { closePanel(); radar.startDraw("poly") }
        row.addView(btnR, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.setMargins(0, 0, 4, 0) })
        row.addView(btnP, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.setMargins(4, 0, 0, 0) })
        c.addView(row)
        val hint = TextView(this)
        hint.text = "区域画在当前显示的雷达（${activeChan.name}）上；四台雷达各有独立区域。\n" +
                    "区域用于显示。实际报警按已选类别和 5 米、3 米距离判断。"
        hint.setTextColor(HudStyle.TXT_DIM); hint.textSize = 11f
        hint.setPadding(0, 8, 0, 4)
        c.addView(hint)
        val rr = LinearLayout(this)
        rr.orientation = LinearLayout.VERTICAL
        regionRows = rr
        c.addView(rr)
        rebuildRegionRows()
    }

    private fun fillTargets(c: LinearLayout) {
        val tb = TableLayout(this)
        table = tb
        c.addView(tb)
        updateTable(activeChan.snapTargets)
    }

    private fun fillLog(c: LinearLayout) {
        val lt = TextView(this)
        logTxt = lt
        lt.setTextColor(Color.parseColor("#4DB8A8"))
        lt.textSize = 10f
        lt.typeface = Typeface.MONOSPACE
        lt.movementMethod = ScrollingMovementMethod()
        val bg = GradientDrawable()
        bg.setColor(Color.parseColor("#070C12"))
        bg.setStroke(1, HudStyle.PANEL_EDGE)
        bg.cornerRadius = 4f
        lt.background = bg
        lt.setPadding(8, 6, 8, 6)
        c.addView(lt, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 470))
        lt.text = logBuf.joinToString("\n")
        val btnClr = styleBtn(Button(this))
        btnClr.text = "清空日志"
        btnClr.setOnClickListener { logBuf.clear(); lt.text = "" }
        c.addView(btnClr, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).also { it.setMargins(0, 8, 0, 0) })
    }

    private fun fillSettings(c: LinearLayout) {
        val who = TextView(this)
        who.text = "配置对象：${activeChan.name}（ID=${activeChan.sensorId}）　" +
                   "（点左下角“前/后/左/右”切换显示后再配置另一台）"
        who.setTextColor(HudStyle.AMBER); who.textSize = 12f
        who.setPadding(0, 0, 0, 8)
        c.addView(who)
        fun grid2(name1: String, def1: String, name2: String, def2: String,
                  e1: (EditText) -> Unit, e2: (EditText) -> Unit) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(0, 4, 0, 4)
            for (k in 0..1) {
                val spec = if (k == 0) name1 to def1 else name2 to def2
                val n = TextView(this)
                n.text = spec.first; n.setTextColor(HudStyle.TXT_DIM); n.textSize = 12f
                row.addView(n, LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f))
                val et = styleEdit(EditText(this))
                et.setText(spec.second)
                row.addView(et, LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1.6f))
                if (k == 0) e1(et) else e2(et)
            }
            c.addView(row)
        }
        grid2("区域ID", "0", "最大目标数", "5", { etRegionId = it }, { etMaxOut = it })
        grid2("右后(P1)纵m", "1.0", "右后(P1)横m", "2.0", { etP1Long = it }, { etP1Lat = it })
        grid2("左前(P2)纵m", "6.0", "左前(P2)横m", "-2.0", { etP2Long = it }, { etP2Lat = it })
        val note = TextView(this)
        note.text = "※需满足 右后纵<左前纵 且 右后横>左前横\n" +
                    "坐标对应雷达图上“左前/右前/左后/右后”四个角标注。"
        note.setTextColor(HudStyle.TXT_DIM); note.textSize = 11f
        note.setPadding(0, 6, 0, 6)
        c.addView(note)
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val labels = listOf("激活区域", "取消区域", "区域外也显示", "仅区域内")
        val acts: List<() -> Unit> = listOf(
            { applyRegion() }, { cancelRegion() },
            { regionFilter(true) }, { regionFilter(false) })
        labels.forEachIndexed { i, s ->
            val b = styleBtn(Button(this))
            b.text = s; b.textSize = 11f
            b.setOnClickListener { acts[i]() }
            row.addView(b, LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also {
                it.setMargins(if (i == 0) 0 else 4, 4, 0, 0)
            })
        }
        c.addView(row)

        // ---------- AI 视觉检测 ----------
        val divAi = View(this)
        divAi.setBackgroundColor(HudStyle.PANEL_EDGE)
        c.addView(divAi, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 1).also {
            it.setMargins(0, 16, 0, 10)
        })
        val tAi = TextView(this)
        tAi.text = "▍ AI 视觉检测（人员 / 轨道 / 异物）"
        tAi.setTextColor(HudStyle.ACCENT); tAi.textSize = 14f
        tAi.typeface = Typeface.DEFAULT_BOLD
        c.addView(tAi)
        val rowAi1 = LinearLayout(this)
        rowAi1.orientation = LinearLayout.HORIZONTAL
        btnAiF = styleBtn(Button(this))
        btnAiR = styleBtn(Button(this))
        refreshAiButtons()
        btnAiF.setOnClickListener { aiToggle(true) }
        btnAiR.setOnClickListener { aiToggle(false) }
        rowAi1.addView(btnAiF, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.setMargins(0, 6, 4, 0) })
        rowAi1.addView(btnAiR, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.setMargins(4, 6, 0, 0) })
        c.addView(rowAi1)
        val rowAi2 = LinearLayout(this)
        rowAi2.orientation = LinearLayout.HORIZONTAL
        rowAi2.gravity = Gravity.CENTER_VERTICAL
        val lbConf = TextView(this)
        lbConf.text = "置信度"
        lbConf.setTextColor(HudStyle.TXT_DIM); lbConf.textSize = 12f
        rowAi2.addView(lbConf)
        aiConfBtns = mutableListOf()
        listOf(0.25f, 0.35f, 0.50f).forEach { v ->
            val b = styleBtn(Button(this))
            b.text = "%.2f".format(v)
            b.textSize = 12f
            b.setOnClickListener { aiSetConf(v) }
            rowAi2.addView(b, LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also {
                it.setMargins(6, 6, 0, 0)
            })
            aiConfBtns.add(b to v)
        }
        refreshAiConfButtons()
        c.addView(rowAi2)
        val rowAi3 = LinearLayout(this)
        rowAi3.orientation = LinearLayout.HORIZONTAL
        val bDrawF = styleBtn(Button(this))
        bDrawF.text = "画轨道区域·前"
        bDrawF.textSize = 12f
        bDrawF.setOnClickListener { aiStartDraw(videoFront) }
        val bDrawR = styleBtn(Button(this))
        bDrawR.text = "画轨道区域·后"
        bDrawR.textSize = 12f
        bDrawR.setOnClickListener { aiStartDraw(videoRear) }
        rowAi3.addView(bDrawF, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.setMargins(0, 6, 4, 0) })
        rowAi3.addView(bDrawR, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.setMargins(4, 6, 0, 0) })
        c.addView(rowAi3)
        val rowAi4 = LinearLayout(this)
        rowAi4.orientation = LinearLayout.HORIZONTAL
        val bClrF = styleBtn(Button(this))
        bClrF.text = "清除轨道·前"
        bClrF.textSize = 12f
        bClrF.setOnClickListener { aiClearCorridor(videoFront) }
        val bClrR = styleBtn(Button(this))
        bClrR.text = "清除轨道·后"
        bClrR.textSize = 12f
        bClrR.setOnClickListener { aiClearCorridor(videoRear) }
        rowAi4.addView(bClrF, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.setMargins(0, 6, 4, 0) })
        rowAi4.addView(bClrR, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.setMargins(4, 6, 0, 0) })
        c.addView(rowAi4)
        val hintAi = TextView(this)
        hintAi.text = "点“画轨道区域”后在对应视频上点选角点（≥3 个），点「完成」生效；" +
                      "人员 / 异物闯入轨道区将联动报警。"
        hintAi.setTextColor(HudStyle.TXT_DIM); hintAi.textSize = 11f
        hintAi.setPadding(0, 6, 0, 2)
        c.addView(hintAi)
        tvAiStatus = TextView(this)
        tvAiStatus?.text = "AI 模型加载中…"
        tvAiStatus?.setTextColor(HudStyle.TXT_DIM); tvAiStatus?.textSize = 11f
        tvAiStatus?.setPadding(0, 2, 0, 4)
        c.addView(tvAiStatus)

        // 仅在本次会话中共享雷达目标
        val share = styleBtn(Button(this))
        share.text = "雷达共享 · 手机查看"
        share.setOnClickListener { showRadarShare() }
        c.addView(share, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 48))
        val btnExit = styleBtn(Button(this))
        btnExit.text = "⏻ 退出系统（需密码）"
        btnExit.textSize = 13f
        btnExit.setOnClickListener { closePanel(); showExitDialog() }
        c.addView(btnExit, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).also { it.setMargins(0, 16, 0, 0) })
    }

    // ================= AI 视觉检测 =================

    private fun aiLoop() {
        var lastLog = 0L
        val lastGrabTs = mutableMapOf<VideoPane, Long>()
        while (aiRunning.get()) {
            val roundStart = System.currentTimeMillis()
            val eng = aiEngine
            if (eng == null) {
                Thread.sleep(800)
                continue
            }
            var worked = false
            for (pane in listOf(videoFront, videoRear)) {
                if (!aiRunning.get()) break
                if (!pane.aiEnabled) continue
                // P0 稳定性：每路取帧限 1Hz——取帧是 GPU 回读，过快会加剧
                // TextureView 渲染层压力（SIGBUS 崩溃的关联因素）
                val prevGrab = lastGrabTs[pane] ?: 0L
                if (roundStart - prevGrab < 1000) continue
                lastGrabTs[pane] = roundStart
                val bmp = pane.grabFrame()
                if (System.currentTimeMillis() - lastLog > 5000) {
                    lastLog = System.currentTimeMillis()
                    android.util.Log.i("SR71AI",
                        "loop: ${pane.title} enabled=${pane.aiEnabled} " +
                        "video=${pane.videoW}x${pane.videoH} bmp=${bmp != null}")
                }
                if (bmp == null) {
                    pane.postAiStatus("等待视频帧")
                    continue
                }
                try {
                    val dets = eng.detect(bmp, pane.aiConf)
                    // 检出人员时跑姿态估计（骨骼跟随），用完再回收位图
                    val poses = if (dets.any { it.cat == 0 }) {
                        try { eng.detectPose(bmp, pane.aiConf) }
                        catch (t: Throwable) {
                            android.util.Log.e("SR71AI", "姿态推理异常", t)
                            emptyList()
                        }
                    } else emptyList()
                    // 取帧已降采样：把位图像素坐标换算回视频像素坐标（叠加层按 videoW/H 归一化）
                    val vw0 = pane.videoW.toFloat()
                    val vh0 = pane.videoH.toFloat()
                    if (vw0 > 0 && vh0 > 0 &&
                        (bmp.width != pane.videoW || bmp.height != pane.videoH)) {
                        val sx = vw0 / bmp.width
                        val sy = vh0 / bmp.height
                        for (d in dets) {
                            d.scaleBy(sx, sy)
                        }
                        for (p in poses) {
                            p.scaleKpts(sx, sy)
                        }
                    }
                    bmp.recycle()
                    val cor = pane.corridor
                    if (cor != null) {
                        val vw = pane.videoW.toFloat()
                        val vh = pane.videoH.toFloat()
                        if (vw > 0 && vh > 0) {
                            for (d in dets) {
                                // 目标底部中点（脚/着地点）做入侵判断
                                val nx = (d.x1 + d.x2) / 2f / vw
                                val ny = d.y2 / vh
                                d.intruder = AiNames.normInPoly(nx, ny, cor)
                            }
                        }
                    }
                    pane.updateAi(dets, eng.lastMs, poses)
                } catch (t: Throwable) {
                    android.util.Log.e("SR71AI", "推理异常", t)
                    try { bmp.recycle() } catch (_: Throwable) {}
                    pane.postAiStatus("推理异常：${t.message}")
                }
                worked = true
                // 两路取帧之间留间隙，避免连续 GPU 回读顶住视频渲染
                Thread.sleep(60)
            }
            // 限频 + 自适应：本轮耗时越长睡得越久——检测/姿态推理在多目标场景
            // 会成倍拉长，动态退让给视频解码与网络收流线程让路
            val roundMs = System.currentTimeMillis() - roundStart
            Thread.sleep(if (!worked) 400
                         else if (roundMs > 700) 450
                         else if (roundMs > 450) 300
                         else 150)
        }
    }

    private fun loadAiCfg() {
        val p = aiPrefs
        val conf = p.getFloat("conf", 0.35f)
        videoFront.aiEnabled = p.getBoolean("front_en", true)
        videoRear.aiEnabled = p.getBoolean("rear_en", true)
        videoFront.aiConf = conf
        videoRear.aiConf = conf
        videoFront.corridor = strToPoly(p.getString("front_poly", null))
        videoRear.corridor = strToPoly(p.getString("rear_poly", null))
    }

    private fun saveAiCfg() {
        aiPrefs.edit().apply {
            putBoolean("front_en", videoFront.aiEnabled)
            putBoolean("rear_en", videoRear.aiEnabled)
            putFloat("conf", videoFront.aiConf)
            putString("front_poly", polyToStr(videoFront.corridor))
            putString("rear_poly", polyToStr(videoRear.corridor))
            apply()
        }
    }

    private fun strToPoly(s: String?): List<Pair<Float, Float>>? {
        if (s.isNullOrEmpty()) return null
        val pts = s.split(";").mapNotNull {
            val ab = it.split(",")
            if (ab.size == 2) {
                val x = ab[0].toFloatOrNull()
                val y = ab[1].toFloatOrNull()
                if (x != null && y != null) x to y else null
            } else null
        }
        return if (pts.size >= 3) pts else null
    }

    private fun polyToStr(poly: List<Pair<Float, Float>>?): String? =
        poly?.joinToString(";") { "%.4f,%.4f".format(it.first, it.second) }

    private fun aiToggle(isFront: Boolean) {
        val pane = if (isFront) videoFront else videoRear
        pane.aiEnabled = !pane.aiEnabled
        if (!pane.aiEnabled) pane.updateAi(emptyList(), 0L)
        saveAiCfg()
        refreshAiButtons()
        logRaw("· ${pane.title} AI 检测${if (pane.aiEnabled) "开启" else "关闭"}")
    }

    private fun refreshAiButtons() {
        if (!::btnAiF.isInitialized) return
        for ((pane, b) in listOf(videoFront to btnAiF, videoRear to btnAiR)) {
            b.text = "${pane.title.substringBefore(" · ")}AI " +
                     (if (pane.aiEnabled) "开" else "关")
            val bg = GradientDrawable()
            if (pane.aiEnabled) {
                bg.setColor(Color.parseColor("#14352A"))
                bg.setStroke(1, HudStyle.NEON)
                b.setTextColor(HudStyle.NEON)
            } else {
                bg.setColor(HudStyle.PANEL)
                bg.setStroke(1, HudStyle.GRID_MAJOR)
                b.setTextColor(HudStyle.TXT_DIM)
            }
            bg.cornerRadius = 22f
            b.background = bg
        }
    }

    private fun aiSetConf(v: Float) {
        videoFront.aiConf = v
        videoRear.aiConf = v
        saveAiCfg()
        refreshAiConfButtons()
        logRaw("· AI 置信度阈值改为 $v")
    }

    private fun refreshAiConfButtons() {
        if (!::aiConfBtns.isInitialized) return
        for ((b, v) in aiConfBtns) setRailBtn(b, abs(videoFront.aiConf - v) < 0.001f)
    }

    private fun aiStartDraw(pane: VideoPane) {
        closePanel()
        if (pane.startCorridorDraw()) {
            logRaw("· 请在「${pane.title}」上点选轨道/走廊角点（≥3 个），" +
                   "然后点画面右上「完成」")
        } else {
            logRaw("× ${pane.title} 暂无视频画面，无法绘制")
        }
    }

    private fun aiClearCorridor(pane: VideoPane) {
        pane.corridor = null
        saveAiCfg()
        logRaw("× ${pane.title} 轨道/走廊区域已清除")
    }

    private fun onCorridorDrawn(pane: VideoPane, pts: List<Pair<Float, Float>>) {
        pane.corridor = pts
        saveAiCfg()
        logRaw("√ ${pane.title} 轨道/走廊区域已设定（${pts.size} 角点），" +
               "AI 入侵检测生效")
    }

    // ================= CAN 链路 =================

    private fun runRoot(cmd: String): Boolean {
        return try {
            val p = Runtime.getRuntime().exec("su")
            val os = DataOutputStream(p.outputStream)
            // 必须按 UTF-8 写字节：writeBytes 是 Latin-1 截断，中文路径会损坏
            os.write("$cmd\nexit\n".toByteArray(Charsets.UTF_8))
            os.flush()
            p.waitFor() == 0
        } catch (e: Exception) { false }
    }

    private fun bringUpCan(): Boolean {
        runRoot("ip link set ${AppConfig.canIface} down")
        val ok = runRoot("ip link set ${AppConfig.canIface} type can bitrate ${AppConfig.canBitrate}")
        runRoot("ip link set up ${AppConfig.canIface}")
        return ok
    }

    private fun openCan() {
        canFd = socketCan.socketcanOpen(AppConfig.canIface)
        if (canFd < 0) {
            logRaw("× 打开 ${AppConfig.canIface} 失败（fd=$canFd）")
            return
        }
        connected = true
        connectTs = System.currentTimeMillis()
        logRaw("√ ${AppConfig.canIface} 已打开（${AppConfig.canBitrate / 1000}K），前/后/左/右 ID=1/2/3/4，接收中...")
        startRx()
        startCanWatchdog()
    }

    // CAN 总线看门狗：控制器偶发静默（rockchip_canfd bus-off 后不收帧），
    // 应用层检测到 4s 无任何雷达帧且至少一路雷达处于开启状态时，自动 down/up 恢复。
    // socket 绑的是接口索引，down/up 不影响已打开的 fd（已实测验证）。
    private fun startCanWatchdog() {
        if (canWatchdog?.isAlive == true) return
        canWatchdog = Thread {
            while (running.get()) {
                try {
                    Thread.sleep(2000)
                    val now = System.currentTimeMillis()
                    val last = channels.maxOf { it.lastFrameTs }
                    val expecting = channels.any { it.enabled }
                    if (expecting && last > 0 && now - last > 4000 &&
                        now - connectTs > 6000 && now - lastCanRestart > 15000) {
                        if (now < canSuspendUntil) continue
                        lastCanRestart = now
                        canRestartStreak++
                        if (canRestartStreak >= CAN_RESTART_GIVEUP) {
                            canSuspendUntil = now + CAN_SUSPEND_MS
                            canRestartStreak = 0
                            logRaw("⚠ CAN 连续 ${CAN_RESTART_GIVEUP} 次重启仍无数据，判定总线真断线，" +
                                   "暂停自动恢复 ${CAN_SUSPEND_MS / 60000} 分钟（检查接线/供电/终端电阻）")
                            continue
                        }
                        logRaw("⚠ CAN 总线静默 ${(now - last) / 1000}s，自动重启 ${AppConfig.canIface}（第 $canRestartStreak 次）…")
                        runRoot("ip link set ${AppConfig.canIface} down")
                        Thread.sleep(300)
                        runRoot("ip link set ${AppConfig.canIface} type can bitrate ${AppConfig.canBitrate}")
                        runRoot("ip link set ${AppConfig.canIface} up")
                        logRaw("√ ${AppConfig.canIface} 已重启，等待数据…")
                    }
                } catch (_: Exception) { }
            }
        }.also { it.isDaemon = true; it.start() }
    }

    private fun startRx() {
        running.set(true)
        rxThread = Thread {
            while (running.get()) {
                try {
                    val ret = socketCan.socketcanRead(canFd)
                    if (ret.isEmpty()) continue
                    handleFrame(ret)
                } catch (e: Exception) {
                    // 接收异常不退出线程，靠看门狗标记断线
                }
            }
        }.also { it.start() }
    }

    @Volatile private var mirror: RadarMirror? = null

    private fun showRadarShare() {
        val live = mirror
        val dlg = android.app.AlertDialog.Builder(this).setTitle("雷达共享 · 只读")
        if (live != null) {
            dlg.setMessage("地址：" + live.host.hostAddress + "\n状态：" + live.state + "\n连接码：" + live.code + "\n仅限可信局域网，关闭后连接码作废。")
                .setPositiveButton("关闭共享") { _, _ -> mirror = null; live.close() }
                .setNegativeButton("返回", null).show()
            return
        }
        val ips = runCatching {
            java.net.NetworkInterface.getNetworkInterfaces().toList().flatMap {
                it.inetAddresses.toList()
            }.filter { it is java.net.Inet4Address && it.isSiteLocalAddress }
        }.getOrDefault(emptyList())
        if (ips.isEmpty()) {
            dlg.setMessage("没有可用的局域网地址").setPositiveButton("返回", null).show()
            return
        }
        dlg.setTitle("选择共享地址 · 仅限可信局域网")
            .setItems(ips.map { it.hostAddress }.toTypedArray()) { _, index ->
                val addr = ips[index]
                val next = RadarMirror(addr)
                mirror = next
                next.start()
                android.app.AlertDialog.Builder(this).setTitle("已请求开启雷达共享")
                    .setMessage("地址：" + addr.hostAddress + "\n连接码：" + next.code +
                        "\n只传目标数据，不传视频。再次点击雷达共享可检查状态或关闭。")
                    .setPositiveButton("知道了", null).show()
            }.setNegativeButton("取消", null).show()
    }

    private fun handleFrame(ret: LongArray) {
        if (ret.size < 12 || ret[1] != 0L || ret[2] != 0L || ret[0] !in 0L..0x7ffL) return
        val id = ret[0].toInt()
        val len = ret[3].toInt()
        if (len != 8) return
        val (sid, type) = Sr71Protocol.classify2(id) ?: return
        val ch = chanMap[sid] ?: return          // 只认 ID 1/2/3/4 四台雷达
        val data = ByteArray(8) { ret[4 + it].toByte() }
        if (ch.enabled && (type == "OBJ_STATUS" || type == "OBJ_GENERAL")) {
            mirror?.frames?.receive(sid, type == "OBJ_STATUS", data, System.nanoTime() / 1_000_000L)
        }
        ch.lastTraffic = android.os.SystemClock.elapsedRealtime()
        ch.frameCount++
        ch.lastFrameTs = System.currentTimeMillis()
        // P1 熔断复位：收到帧说明总线活着，重置看门狗重启计数
        canRestartStreak = 0
        canSuspendUntil = 0

        when (type) {
            "OBJ_STATUS", "OBJ_GENERAL" -> {
                if (type == "OBJ_STATUS") ch.measCount = Sr71Protocol.parseObjStatus(data).measCount
                distanceCycles.receive(id, data, ch.lastTraffic)
            }
            "HEARTBEAT" -> {
                val v = Sr71Protocol.parseHeartbeat(data)
                ch.versionText = "V${v.first}.${v.second}.${v.third}"
            }
            "RADAR_STATE" -> ch.radarState = Sr71Protocol.parseRadarState(data)
            "REGION_STATE" -> {
                val rs = Sr71Protocol.parseRegionState(data)
                ch.regionState = rs
                logRaw("[${ch.name} 0x${Integer.toHexString(id)} 区域状态] " +
                       "region=${rs.regionId} max=${rs.maxOutput} " +
                       "P1=(${fmt(rs.p1Long)},${fmt(rs.p1Lat)}) " +
                       "P2=(${fmt(rs.p2Long)},${fmt(rs.p2Lat)})")
            }
            "CMD_WRITE_ACK", "CMD_READ_ACK" -> {
                val ok = if (data[0].toInt() and 0x80 != 0) "成功" else "失败"
                logRaw("[${ch.name} 0x${Integer.toHexString(id)} 应答] " +
                       "命令=0x%02X → $ok".format(data[0]))
            }
        }
    }

    // ================= 配置下发 =================

    private fun sendFrame(id: Int, data: ByteArray): Boolean {
        if (canFd < 0) {
            Toast.makeText(this, "CAN 未打开", Toast.LENGTH_SHORT).show()
            return false
        }
        val ret = socketCan.socketcanWrite(canFd, id.toLong(), 0, 0, 8, data)
        logRaw("[发送 0x${Integer.toHexString(id)}] " +
               data.joinToString(" ") { "%02X".format(it) } +
               if (ret > 0) " √" else " ×($ret)")
        return ret > 0
    }

    private fun applyRegion() {
        val ch = activeChan
        try {
            val rid = etRegionId?.text.toString().toInt()
            val maxn = etMaxOut?.text.toString().toInt()
            val p1l = etP1Long?.text.toString().toDouble()
            val p1t = etP1Lat?.text.toString().toDouble()
            val p2l = etP2Long?.text.toString().toDouble()
            val p2t = etP2Lat?.text.toString().toDouble()
            if (!(p1l < p2l && p1t > p2t)) {
                logRaw("× 坐标需满足 P1纵<P2纵 且 P1横>P2横，雷达会拒绝")
                return
            }
            sendFrame(Sr71Protocol.msgId(Sr71Protocol.MSG_REGION_CFG, ch.sensorId),
                      Sr71Protocol.buildRegionCfg(rid, p1l, p1t, p2l, p2t, maxn))
        } catch (e: NumberFormatException) {
            logRaw("× 输入参数格式错误")
        }
    }

    /** 各通道上线约 2s 后自动激活默认硬件区域（展览演示） */
    private fun applyDefaultRegion(ch: RadarChannel) {
        sendFrame(Sr71Protocol.msgId(Sr71Protocol.MSG_REGION_CFG, ch.sensorId),
                  Sr71Protocol.buildRegionCfg(0, 1.0, 2.0, 6.0, -2.0, 5))
    }

    private fun cancelRegion() {
        val ch = activeChan
        val rid = etRegionId?.text.toString().toIntOrNull() ?: 0
        sendFrame(Sr71Protocol.msgId(Sr71Protocol.MSG_REGION_CFG, ch.sensorId),
                  Sr71Protocol.buildRegionCfg(rid, 0.0, 0.0, 0.0, 0.0,
                                              active = false, coordsValid = false))
        ch.regionState = null
    }

    private fun regionFilter(showOutside: Boolean) {
        sendFrame(Sr71Protocol.msgId(Sr71Protocol.MSG_CMD, activeChan.sensorId),
                  Sr71Protocol.buildCmdRegionFilter(showOutside))
    }

    // ================= 软件手绘区域（每通道独立） =================

    private fun onRegionDrawn(pts: List<Pair<Double, Double>>) {
        val regs = activeChan.softRegions
        if (regs.size >= HudStyle.MAX_SOFT_REGIONS) {
            logRaw("× 最多 3 个软件报警区域，请先删除")
            return
        }
        regs.add(SoftRegion(pts, "报警"))
        logRaw("√ ${activeChan.name} 软件区域 ${regs.size} 已添加" +
               "（${pts.size} 个角点，默认动作：报警）")
        rebuildRegionRows()
    }

    private fun delRegion(reg: SoftRegion) {
        val regs = activeChan.softRegions
        val i = regs.indexOf(reg)
        if (i >= 0) {
            regs.removeAt(i)
            logRaw("× ${activeChan.name} 软件区域 ${i + 1} 已删除")
            rebuildRegionRows()
        }
    }

    private fun rebuildRegionRows() {
        val rows = regionRows ?: return
        rows.removeAllViews()
        activeChan.softRegions.forEachIndexed { i, reg ->
            val col = HudStyle.REGION_COLORS[i % 3]
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(0, 6, 0, 0)
            val dot = TextView(this)
            dot.text = "●"; dot.setTextColor(col); dot.textSize = 15f
            row.addView(dot)
            val nm = TextView(this)
            nm.text = "区域${i + 1}（${reg.pts.size} 角）"
            nm.setTextColor(HudStyle.TXT); nm.textSize = 13f
            nm.typeface = Typeface.DEFAULT_BOLD
            nm.setPadding(10, 0, 0, 0)
            row.addView(nm, LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val act = styleBtn(Button(this))
            act.text = reg.action
            act.textSize = 12f
            act.setOnClickListener {
                val order = HudStyle.REGION_ACTIONS
                reg.action = order[(order.indexOf(reg.action) + 1) % order.size]
                act.text = reg.action
                logRaw("· ${activeChan.name} 软件区域 ${i + 1} 动作改为：${reg.action}")
            }
            row.addView(act)
            val del = styleBtn(Button(this))
            del.text = "删除"; del.textSize = 12f
            del.setOnClickListener { delRegion(reg) }
            row.addView(del, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).also { it.setMargins(6, 0, 0, 0) })
            rows.addView(row)
        }
    }

    // ================= 入侵检测 =================

    private fun checkIntrusion(ch: RadarChannel) {
        val targets = ch.snapTargets
        val rs = ch.regionState
        val receiving = ch.enabled && ch.alive(System.currentTimeMillis())
        ch.hwIntruders = if (rs == null || !receiving) emptyList() else targets.filter {
            it.distLong >= rs.p1Long && it.distLong <= rs.p2Long &&
            it.distLat >= rs.p2Lat && it.distLat <= rs.p1Lat
        }
        for (reg in ch.softRegions) {
            reg.intruders = if (!receiving) emptyList()
                else targets.filter { pointInPoly(it.distLong, it.distLat, reg.pts) }
        }
    }

    private fun publishBoardOutputs(reading: BoardReading, now: Long) {
        // Camera events are never folded into these four levels.
        fun levelOf(ch: RadarChannel) = if (ch.sensorId in reading.waiting) 2
            else reading.levels[ch.sensorId] ?: 0
        val frontLv = levelOf(front)
        val rearLv = levelOf(rear)
        val leftLv = levelOf(left)
        val rightLv = levelOf(right)
        ppi?.setAlarmLevel(reading.level, reading.writeBrakeBit)
        // Retain the optional acquisition board and the existing serial-port priority.
        board?.let { bd ->
            var mask = 0
            if (reading.level == 2 && AppConfig.relayBrake > 0) mask = mask or (1 shl (AppConfig.relayBrake - 1))
            if (reading.level >= 1 && AppConfig.relayAlarm > 0) mask = mask or (1 shl (AppConfig.relayAlarm - 1))
            bd.setRelayMask(mask)
        }
        // 485 从站状态寄存器：0～7 保持旧 PLC 映射，8～12 扩展左右及四路在线位
        modbus?.let { mb ->
            // Preserve the original video telemetry register, separate from radar alarm levels.
            fun flags(pane: VideoPane): Pair<Int, Int> = if (pane.aiEnabled && pane.corridor != null)
                pane.aiIntrusions() else 0 to 0
            val (fp, fo) = flags(videoFront)
            val (rp, ro) = flags(videoRear)
            val aiPF = fp > 0; val aiOF = fo > 0; val aiPR = rp > 0; val aiOR = ro > 0
            val nf = if (front.enabled && front.alive(now)) front.snapTargets.minOfOrNull { it.range } else null
            val nr = if (rear.enabled && rear.alive(now)) rear.snapTargets.minOfOrNull { it.range } else null
            val nl = if (left.enabled && left.alive(now)) left.snapTargets.minOfOrNull { it.range } else null
            val nrt = if (right.enabled && right.alive(now)) right.snapTargets.minOfOrNull { it.range } else null
            mb.regs[0] = nf?.let { (it * 100).toInt().coerceIn(0, 65534) } ?: 0xFFFF
            mb.regs[1] = nr?.let { (it * 100).toInt().coerceIn(0, 65534) } ?: 0xFFFF
            mb.regs[2] = frontLv
            mb.regs[3] = rearLv
            mb.regs[4] = channels.sumOf {
                if (it.enabled && it.alive(now)) it.snapTargets.size else 0
            }
            mb.regs[5] = ((now / 1000) % 65536).toInt()
            mb.regs[6] = (if (aiPF) 1 else 0) or (if (aiPR) 2 else 0) or
                         (if (aiOF) 4 else 0) or (if (aiOR) 8 else 0)
            mb.regs[7] = (if (front.alive(now)) 1 else 0) or (if (rear.alive(now)) 2 else 0) or
                         (if (connected) 4 else 0) or (if (videoFront.videoW > 0) 8 else 0) or
                         (if (videoRear.videoW > 0) 16 else 0)
            mb.regs[8] = nl?.let { (it * 100).toInt().coerceIn(0, 65534) } ?: 0xFFFF
            mb.regs[9] = nrt?.let { (it * 100).toInt().coerceIn(0, 65534) } ?: 0xFFFF
            mb.regs[10] = leftLv
            mb.regs[11] = rightLv
            var onlineMask = 0
            channels.forEachIndexed { i, ch ->
                if (ch.alive(now)) onlineMask = onlineMask or (1 shl i)
            }
            mb.regs[12] = onlineMask
        }
    }

    private fun renderDistance(simulation: Boolean) {
        val selection = stopPreview.selection
        val samples = distanceCycles.snapshot()
        val time = android.os.SystemClock.elapsedRealtime()
        val decision = detection.read(samples, selection, time)
        val result = decision.global
        val level = decision.level
        val color = when {
            level == 2 -> HudStyle.DANGER
            level == 1 -> HudStyle.AMBER
            result.alert == null -> HudStyle.TXT_DIM
            else -> HudStyle.NEON
        }
        for (channel in channels) {
            val id = channel.sensorId
            val sample = samples[id]?.takeIf { channel.enabled && id !in result.missing }
            val points = sample?.points.orEmpty()
            if (channel.snapTargets !== points) {
                channel.snapTargets = points
                channel.labels = sample?.labels.orEmpty()
                channel.clusters = Sr71Analysis.clusterTargets(points)
            }
            if (simulation) {
                channel.measCount = sample?.sequence ?: -1
                if (sample != null) channel.lastTraffic = time
            }
            connViews[channel]?.let { indicator ->
                indicator.text = channel.name.first().toString() + "·" + when {
                    !channel.enabled -> "关"
                    sample == null -> "×"
                    else -> "●"
                }
                indicator.setTextColor(when {
                    !channel.enabled -> HudStyle.TXT_DIM
                    sample == null -> HudStyle.DANGER
                    else -> HudStyle.NEON
                })
            }
        }
        val current = activeChan
        val targets = current.snapTargets
        radar.targets = targets
        radar.labels = current.labels
        radar.clusters = current.clusters
        radar.trails = if (targets.isEmpty()) emptyMap() else distanceCycles.trails(current.sensorId)
        val levels = targets.associate { point ->
            point.objId to RadarDistancePolicy.match(point, current.labels[point.objId]?.first,
                selection.detectPerson, selection.detectStationary)
        }
        radar.intruderIds = levels.filterValues { it == RadarAlert.SECOND }.keys
        radar.warningIds = levels.filterValues { it == RadarAlert.FIRST }.keys
        // Regions remain available for drawing and inspection. Only range decides the alarm.
        checkIntrusion(current)
        radar.regionState = current.regionState
        radar.softRegions = current.softRegions.mapIndexed { index, zone ->
            RadarHudView.SoftRegionUI(
                pts = zone.pts, color = HudStyle.REGION_COLORS[index % 3],
                trigColor = HudStyle.ACTION_TRIG_COLOR[zone.action] ?: HudStyle.DANGER,
                label = "区域${index + 1}", hasIntruders = zone.intruders.isNotEmpty()
            )
        }
        radar.connected = current.enabled && current.sensorId !in result.missing
        radar.offHint = when {
            !current.enabled -> "${current.name}已关闭"
            current.sensorId in result.missing -> "等待${current.name}完整目标数据"
            else -> null
        }
        val near = decision.nearest[current.sensorId]
        prox.nearest = near?.range
        prox.invalidate()
        tvNearest.text = near?.let { "%.1f m".format(java.util.Locale.US, it.range) } ?: "—"
        tvNearest.setTextColor(when (near?.let { RadarAlert.forPoint(it.distLong, it.distLat) }) {
            RadarAlert.SECOND -> HudStyle.DANGER
            RadarAlert.FIRST -> HudStyle.AMBER
            RadarAlert.CLEAR -> HudStyle.NEON
            null -> HudStyle.TXT_DIM
        })
        tvCount.text = "目标 ${targets.size} 个"

        if (!simulation) publishBoardOutputs(decision, System.currentTimeMillis())
        val pending = detection.next
        val otherIds = (decision.waiting + decision.levels.filterValues { it == 2 }.keys) - setOfNotNull(pending)
        brakeConfirmation.showFor(pending, chanMap[pending]?.name.orEmpty(),
            otherIds.joinToString("、") { chanMap.getValue(it).name })

        val faults = faultHistory.update(time, selection.enabledRadarIds, result.missing,
            channels.associate { it.sensorId to it.lastTraffic }, ppi?.fault == true) { id, cause, active ->
            if (!simulation) {
                val source = chanMap[id]?.name ?: "PLC 485"
                logRaw("$source $cause " + if (active) "故障" else "恢复")
                try { alarmLog.fault(source, cause, active) }
                catch (e: java.io.IOException) { logRaw("故障日志写入失败 ${e.message}") }
            }
        }
        val offline = result.missing.filter { faults[it] == "通信离线" }
        val missing = result.missing - offline.toSet()
        fun names(ids: Collection<Int>) = ids.joinToString("") { chanMap.getValue(it).name.take(1) }
        val faultText = buildString {
            if (offline.isNotEmpty()) append("  离线 " + names(offline))
            if (missing.isNotEmpty()) append("  缺数据 " + names(missing))
            if (0 in faults) append("  485 通信故障")
        }
        val can = if (simulation) "模拟 · 未接硬件" else
            "${AppConfig.canBitrate / 1000}K ▪ 帧${current.frameCount} ▪ 周期${current.measCount}"
        if (tvCanInfo.text != can) tvCanInfo.text = can
        val name = chanMap[result.direction]?.name?.firstOrNull()
        val hit = result.closest?.let { "$name %.2f m".format(java.util.Locale.US, it.range) }.orEmpty()
        val message = when {
            pending != null -> "二级提醒  ${chanMap.getValue(pending).name} · 等待人工确认"
            selection.enabledRadarIds.isEmpty() -> "四路检测均已关闭"
            !result.monitoring -> "检测类别均已关闭"
            result.alert == null -> "状态未知"
            else -> {
                val alarm = if (level > 0) "报警器开" else "报警器关"
                val brake = if (level == 2) "请求制动" else "不请求制动"
                "${result.alert.title}  $hit   $alarm · $brake"
            }
        }
        val indication = when {
            !decision.writeBrakeBit -> if (simulation) "  电压未定" else "  控制位未更新"
            simulation && result.missing.isNotEmpty() && level < 2 -> "  电压未定"
            simulation -> if (level == 2) "  模拟 0V" else "  模拟 24V"
            else -> ""
        }
        val status = message + indication + faultText
        if (tvRangeInfo.text != status) tvRangeInfo.text = status
        tvRangeInfo.setTextColor(if (level == 0 && faultText.isNotEmpty()) HudStyle.AMBER else color)
        val logged = if (level == 0 && result.alert == null) -1 else level
        if (!simulation && logged != alarmLevel) alarmLog.onLevelChange(alarmLevel, logged, status)
        alarmLevel = logged
        if (level > 0) {
            val live = if (result.alert == RadarAlert.SECOND) "  " + hit else ""
            banner.text = if (pending != null) "二级 · 等待人工确认" + live
                else if (level == 2) "二级提醒  $hit  报警并请求制动" else "一级提醒  $hit  仅报警"
            banner.level = level
            banner.flash = level == 1 || flash
            banner.off = (banner.off + if (level == 2) 2f else 1f) % 10000f
            banner.visibility = View.VISIBLE
            banner.invalidate()
        } else banner.visibility = View.GONE
        radar.invalidate()
    }

    // ================= 定时刷新（50ms） =================

    private fun tick() {
        try {
            tickImpl()
        } catch (e: Exception) {
            radar.tickFrame()
        }
    }

    private fun updateRangeInfo() {
        if (!::tvRangeInfo.isInitialized || tvRangeInfo.text.isNotEmpty()) return
        tvRangeInfo.text = "${activeChan.name} ▪ 视野 ${radar.viewRange.toInt()}M" +
                           " ▪ 目标 ${activeChan.snapTargets.size}"
    }

    private fun tickImpl() {
        val now = System.currentTimeMillis()

        // 看门狗心跳（1s 一次，跨进程文件，UI 卡死/崩溃由 WatchdogService 自愈）
        if (now - lastBeatTs >= 1000) {
            lastBeatTs = now
            WatchdogService.beat(this)
        }

        // 录像红点指示
        videoFront.setRecording(recFront.recording)
        videoRear.setRecording(recRear.recording)

        // 顶栏：时钟 + 四雷达连接指示
        tvClock.text = clockFmt.format(Date())
        for ((ch, tv) in connViews) {
            val a = ch.alive(now)
            tv.text = "${ch.name.first()}·" +
                      (if (!ch.enabled) "关" else if (a) "●" else "×")
            tv.setTextColor(when {
                !ch.enabled -> HudStyle.TXT_DIM
                a -> HudStyle.NEON
                else -> HudStyle.DANGER
            })
        }

        // 各通道上线后自动激活默认硬件区域
        for (ch in channels) {
            if (ch.enabled && ch.alive(now) && ch.measCount >= 0 &&
                ch.regionAppliedSeq != ch.measCount && now - ch.lastFrameTs < 2000 &&
                ch.regionAppliedSeq == -1 && now - connectTs > 2000) {
                ch.regionAppliedSeq = ch.measCount
                applyDefaultRegion(ch)
            }
        }

        // 显示通道无数据时，按前/后/左/右顺序切到另一台已开启且在线的雷达
        // （启动 5 秒宽限 + 连续 1.5 秒无数据才切，避免启动瞬间数据未就绪误切）
        val other = channels.firstOrNull {
            it != activeChan && it.enabled && it.alive(now)
        }
        if (activeChan.alive(now)) {
            inactiveSince = 0L
        } else if (inactiveSince == 0L) {
            inactiveSince = now
        }
        if (now - bootTs > 5000 && inactiveSince > 0 && now - inactiveSince > 1500 &&
            other != null && activeChan.snapTargets.isEmpty()) {
            showChannel(other)
            inactiveSince = 0L
        }

        blinkN++
        if (blinkN >= 10) { blinkN = 0; blink = !blink }
        radar.blink = blink
        if (++flashN >= 5) { flashN = 0; flash = !flash }
        renderDistance(simulation = false)
        if (curPanel == "status") refreshStatusPanel()
        if (curPanel == "target" && table != null && now - lastTableTs >= 500) {
            lastTableTs = now
            updateTable(activeChan.snapTargets)
        }

        // AI 状态行（设置面板打开时刷新）
        tvAiStatus?.let { tv ->
            val eng = aiEngine
            val txt = if (eng == null) {
                "AI 模型加载中…"
            } else {
                val f = videoFront
                val r = videoRear
                "模型 YOLOv8n/416　▏前 " +
                    (if (f.aiEnabled) "${f.aiMs}ms/${f.aiDets.size}目标" else "关") +
                    "　▏后 " +
                    (if (r.aiEnabled) "${r.aiMs}ms/${r.aiDets.size}目标" else "关")
            }
            if (tv.text.toString() != txt) tv.text = txt
        }
        radar.tickFrame()
    }

    private fun refreshStatusPanel() {
        stConn?.text = chanConnText(activeChan)
        stConn?.setTextColor(chanConnColor(activeChan))
        if (activeChan.versionText.isNotEmpty()) stFw?.text = activeChan.versionText
        stRegion?.text = activeChan.regionState?.let { "区域${it.regionId} 激活" } ?: "未激活"
    }

    private fun updateTable(targets: List<Sr71Protocol.RadarTarget>) {
        val tb = table ?: return
        tb.removeAllViews()
        val headerRow = TableRow(this)
        for (h in listOf("ID", "距离m", "角度°", "速度m/s", "宽m", "推断")) {
            val t = TextView(this)
            t.text = h; t.textSize = 11f
            t.setTextColor(Color.parseColor("#9FB3C8"))
            t.typeface = Typeface.DEFAULT_BOLD
            t.gravity = Gravity.CENTER
            t.setPadding(2, 2, 2, 2)
            headerRow.addView(t, TableRow.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        headerRow.setBackgroundColor(Color.parseColor("#16242F"))
        tb.addView(headerRow)
        val ch = activeChan
        for (t in targets.sortedBy { it.range }) {
            val (label, spd) = ch.labels[t.objId] ?: ("" to 0.0)
            val cl = ch.clusters.firstOrNull { c -> c.points.any { it.objId == t.objId } }
            val wTxt = cl?.let { "%.1f".format(maxOf(it.width, 0.3)) } ?: "—"
            val vals = listOf(
                t.objId.toString(), "%.2f".format(t.range), "%.1f".format(t.angle),
                "%.2f".format(spd), wTxt, label)
            val row = TableRow(this)
            vals.forEachIndexed { j, v ->
                val tv = TextView(this)
                tv.text = v; tv.textSize = 11f
                tv.setTextColor(HudStyle.TXT)
                tv.gravity = Gravity.CENTER
                tv.setPadding(2, 2, 2, 2)
                if (j == 5) HudStyle.LABEL_COLORS[v]?.let { tv.setTextColor(it) }
                row.addView(tv, TableRow.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            tb.addView(row)
        }
    }

    // ================= 日志 =================

    private val logBuf = ArrayDeque<String>()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val clockFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private fun logRaw(msg: String) {
        handler.post {
            logBuf.addLast("${timeFmt.format(Date())} $msg")
            while (logBuf.size > 200) logBuf.removeFirst()
            val lt = logTxt
            if (lt != null && curPanel == "log") {
                lt.text = logBuf.joinToString("\n")
                val layout = lt.layout
                if (layout != null) {
                    lt.scrollTo(0, layout.getLineTop(lt.lineCount) - lt.height)
                }
            }
        }
    }

    private fun fmt(v: Double): String = String.format(Locale.US, "%.1f", v)
}
