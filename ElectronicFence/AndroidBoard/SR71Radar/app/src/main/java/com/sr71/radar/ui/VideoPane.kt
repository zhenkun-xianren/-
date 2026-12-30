package com.sr71.radar.ui

import com.sr71.radar.ai.AiDet
import com.sr71.radar.ai.AiNames
import com.sr71.radar.ai.PoseDefs
import com.sr71.radar.ai.PosePerson

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import kotlin.math.abs

/**
 * RTSP 视频窗（海康摄像头）：小窗悬浮雷达图角落，点击切换全屏主显示。
 * 状态：连接中… / 播放中（隐藏提示）/ 失败自动重连。
 * 集成 AI 视觉：TextureView 取帧 → 人员/车辆/异物检测框 + 轨道走廊区域叠加，
 * 绘制模式下在画面上点选轨道区域角点。
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class VideoPane(ctx: Context) : FrameLayout(ctx), Player.Listener {

    var title = "视频"
    var url = ""
    var isFullscreen = false
        private set
    var onToggleFull: ((VideoPane) -> Unit)? = null

    // ---- AI 视觉状态（工作线程写入，UI 线程读取） ----
    @Volatile var aiEnabled = false
    @Volatile var aiConf = 0.35f
    @Volatile var corridor: List<Pair<Float, Float>>? = null   // 归一化多边形
    @Volatile var aiDets: List<AiDet> = emptyList()
    @Volatile var aiPoses: List<PosePerson> = emptyList()
    @Volatile var aiMs = 0L
    @Volatile var aiStatus = ""
    @Volatile var videoW = 0
    @Volatile var videoH = 0
    var onCorridorDrawn: ((VideoPane, List<Pair<Float, Float>>) -> Unit)? = null

    private var player: ExoPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val retry = Runnable { start() }

    private val textureView = TextureView(ctx)
    private val arf = AspectRatioFrameLayout(ctx).apply {
        setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT)
        addView(textureView, LayoutParams(LayoutParams.MATCH_PARENT,
                                          LayoutParams.MATCH_PARENT))
    }
    private val overlay = AiOverlay(ctx, this)
    private val titleTxt = TextView(ctx).apply {
        textSize = 11f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(HudStyle.TXT)
        val bg = GradientDrawable()
        bg.setColor(Color.argb(180, 5, 9, 15))
        bg.cornerRadius = 6f
        background = bg
        setPadding(8, 3, 8, 3)
    }
    private val statusTxt = TextView(ctx).apply {
        textSize = 12f
        setTextColor(HudStyle.TXT_DIM)
        gravity = Gravity.CENTER
        text = "未连接"
    }

    init {
        setBackgroundColor(Color.BLACK)
        addView(arf, LayoutParams(LayoutParams.MATCH_PARENT,
                                  LayoutParams.MATCH_PARENT))
        addView(statusTxt, LayoutParams(LayoutParams.MATCH_PARENT,
                                        LayoutParams.MATCH_PARENT))
        addView(overlay, LayoutParams(LayoutParams.MATCH_PARENT,
                                      LayoutParams.MATCH_PARENT))
        val tlp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        tlp.gravity = Gravity.TOP or Gravity.LEFT
        tlp.setMargins(6, 6, 0, 0)
        addView(titleTxt, tlp)
        // 边框
        val bd = GradientDrawable()
        bd.setColor(Color.TRANSPARENT)
        bd.setStroke(2, HudStyle.GRID_MAJOR)
        bd.cornerRadius = 4f
        foreground = bd
        setOnClickListener {
            if (!overlay.drawMode) onToggleFull?.invoke(this)
        }
    }

    fun bind(title: String, url: String) {
        this.title = title
        this.url = url
        titleTxt.text = title
        start()
    }

    fun start() {
        if (url.isEmpty()) return
        handler.removeCallbacks(retry)
        val p = player ?: ExoPlayer.Builder(context)
            // 实时流缓冲：250ms 极限值在四核 A55 上被 CPU 抢占即 underrun 慢放，
            // 900ms 又偏大、抖动后回追慢导致延迟常驻 2-3s。
            // 折中 500ms 目标 + 1.10 倍速回追：抖动产生的欠账约 10s 内消化完。
            .setLoadControl(DefaultLoadControl.Builder()
                .setBufferDurationsMs(500, 1500, 0, 400)
                .build())
            .build().also {
            player = it
            it.setVideoTextureView(textureView)
            // 彻底禁用音频轨：本窗音量恒为 0；不解码/输出音频后，
            // 播放器改走系统时钟，蜂鸣器(AudioTrack)报警时不再拖慢视频
            it.trackSelectionParameters = it.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_AUDIO, true)
                .build()
            it.volume = 0f            // 展览/车载默认静音
            it.addListener(this)
        }
        statusTxt.visibility = View.VISIBLE
        statusTxt.text = "连接中…"
        // 强制 TCP 传输（UDP 在该交换机上丢包导致卡顿/花屏）
        val src = RtspMediaSource.Factory().setForceUseRtpTcp(true)
            .createMediaSource(
                MediaItem.Builder().setUri(url)
                    // 直播偏移：目标 500ms，上限 1s 封顶；落后时 1.10 倍速回追，
                    // 避免抖动后延迟常驻（旧 max 2s + 1.04 回追要 25s+ 才消化）
                    .setLiveConfiguration(MediaItem.LiveConfiguration.Builder()
                        .setTargetOffsetMs(500)
                        .setMinOffsetMs(250)
                        .setMaxOffsetMs(1000)
                        .setMinPlaybackSpeed(0.95f)
                        .setMaxPlaybackSpeed(1.10f)
                        .build())
                    .build())
        p.setMediaSource(src)
        p.prepare()
        p.playWhenReady = true
        startLatencyProbe()
    }

    // ---- 延迟探针：每 5 秒上报一次实际直播偏移，供延迟调优实测 ----
    // P1 稳定性：相机断流/解码器楔死后 ExoPlayer
    // 不回调 onPlayerError / STATE_ENDED——1.2.8 首版检测要求 STATE_READY，
    // 但实测楔死后播放器停在 STATE_BUFFERING（缓冲恒 55ms 不还账），检测
    // 未触发、视频再次定格 34 分钟（crash_watch.log.01 实证，09:08:18 起）。
    // 现改为：playWhenReady 且播放位置连续不前进且缓冲接近空且已播过 →
    // 连续 3 个周期（15s）后整体重建播放器重连。hasPlayed 约束防止首次
    // 连接慢（>20s）时被误判成僵死造成重启循环；IDLE 态（连接失败）仍走
    // onPlayerError 的既有重试路径。复用旧 player 救不回系统解码器里
    // wedged 的缓冲队列，必须新建。
    private var lastPosMs = -1L
    private var stallTicks = 0
    private var hasPlayed = false

    private val latencyProbe = object : Runnable {
        override fun run() {
            val pl = player
            if (pl != null) {
                if (pl.isPlaying) hasPlayed = true
                val off = pl.currentLiveOffset
                val offTxt = if (off == androidx.media3.common.C.TIME_UNSET.toLong())
                    "未知" else "${off}ms"
                android.util.Log.i("SR71Video",
                    "$title 播放中=${pl.isPlaying} 状态=${pl.playbackState} " +
                    "缓冲=${pl.totalBufferedDuration}ms 直播偏移=$offTxt")
                val pos = pl.currentPosition
                val stalled = hasPlayed && pl.playWhenReady &&
                    pl.playbackState != Player.STATE_IDLE &&
                    pl.totalBufferedDuration < 200 &&
                    pos == lastPosMs
                stallTicks = if (stalled) stallTicks + 1 else 0
                if (stallTicks >= 3) {
                    stallTicks = 0
                    lastPosMs = -1
                    hasPlayed = false
                    android.util.Log.w("SR71Video",
                        "$title 流僵死（状态=${pl.playbackState} 位置 ${pos}ms " +
                        "停留 15s+，缓冲空），重建播放器重连")
                    statusTxt.text = "视频卡死，重连中…"
                    statusTxt.visibility = View.VISIBLE
                    releasePlayer()
                    start()
                    return   // start() 已重新调度探针，避免重复 post 导致加倍计数
                }
                lastPosMs = pos
            }
            handler.postDelayed(this, 5000)
        }
    }

    private fun startLatencyProbe() {
        handler.removeCallbacks(latencyProbe)
        handler.postDelayed(latencyProbe, 5000)
    }

    fun toggleFullscreen(): Boolean {
        isFullscreen = !isFullscreen
        refreshTitle()
        return isFullscreen
    }

    private var recOn = false
    fun setRecording(on: Boolean) {
        if (on == recOn) return
        recOn = on
        refreshTitle()
    }

    private fun refreshTitle() {
        val base = if (isFullscreen) "$title · 点击还原" else title
        if (recOn) {
            titleTxt.text = "●REC $base"
            titleTxt.setTextColor(Color.parseColor("#FF5252"))
        } else {
            titleTxt.text = base
            titleTxt.setTextColor(HudStyle.TXT)
        }
    }

    fun releasePlayer() {
        handler.removeCallbacks(retry)
        handler.removeCallbacks(latencyProbe)
        player?.clearVideoTextureView(textureView)
        player?.release()
        player = null
    }

    // ---------- AI 接口 ----------

    /** 供 AI 线程取最新一帧（降采样位图，用完需 recycle）。无帧返回 null。
     *  注意1：必须降采样——全尺寸 GPU 回读会顶住 SurfaceTexture，直接造成视频卡顿。
     *  注意2（P0 稳定性）：getBitmap 必须串行到主线程执行。
     *  AI 线程并发 getBitmap 与主线程 HWUI 绘制同一 TextureView，可能导致主线程
     *  SIGBUS 死于 libhwui DeferredLayerUpdater::setPaint（TextureView.draw 链）。
     *  返回位图可能小于视频原始分辨率，调用方需自行换算坐标。 */
    fun grabFrame(): Bitmap? {
        val w = videoW
        val h = videoH
        if (w <= 0 || h <= 0 || !textureView.isAvailable) return null
        // AI 模型输入只有 416，取帧宽度压到 640 足够，回读数据量降到 1/9 以下
        val sw: Int
        val sh: Int
        if (w > 640) {
            sw = 640
            sh = (h * 640f / w).toInt().coerceAtLeast(1)
        } else {
            sw = w
            sh = h
        }
        val bmp = runOnUiSync(600) { doGrab(sw, sh) }
        return bmp
    }

    /** 把 GPU 回读调度到主线程执行，与工作线程串行化（超时返回 null，不阻塞 AI 循环） */
    private fun <T> runOnUiSync(timeoutMs: Long, block: () -> T): T? {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            return block()
        }
        val latch = java.util.concurrent.CountDownLatch(1)
        var result: T? = null
        handler.post {
            try { result = block() } catch (_: Throwable) { }
            latch.countDown()
        }
        try { latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS) }
        catch (_: InterruptedException) { }
        return result
    }

    private fun doGrab(sw: Int, sh: Int): Bitmap? =
        try { textureView.getBitmap(sw, sh) } catch (_: Throwable) { null }

    /** AI 线程回写检测结果。 */
    fun updateAi(dets: List<AiDet>, ms: Long, poses: List<PosePerson> = emptyList()) {
        aiDets = dets
        aiPoses = poses
        aiMs = ms
        aiStatus = ""
        post { overlay.invalidate() }
    }

    fun postAiStatus(s: String) {
        aiStatus = s
        post { overlay.invalidate() }
    }

    /** (闯入人员数, 闯入异物/车辆数) */
    fun aiIntrusions(): Pair<Int, Int> {
        if (!aiEnabled) return 0 to 0
        var p = 0
        var o = 0
        for (d in aiDets) {
            if (!d.intruder) continue
            if (d.cat == 0) p++ else o++
        }
        return p to o
    }

    fun startCorridorDraw(): Boolean {
        if (videoW <= 0) return false
        overlay.beginDraw()
        return true
    }

    fun cancelCorridorDraw() {
        overlay.cancelDraw()
    }

    fun isCorridorDrawing() = overlay.drawMode

    internal fun finishCorridorDraw(pts: List<Pair<Float, Float>>) {
        onCorridorDrawn?.invoke(this, pts)
    }

    internal fun videoRectOnView(): RectF? {
        if (videoW <= 0 || videoH <= 0) return null
        // TextureView 在 AspectRatioFrameLayout 内的实际显示区域（居中适配）
        val l = (arf.left + textureView.left).toFloat()
        val t = (arf.top + textureView.top).toFloat()
        return RectF(l, t, l + textureView.width, t + textureView.height)
    }

    override fun onPlaybackStateChanged(state: Int) {
        when (state) {
            Player.STATE_READY -> statusTxt.visibility = View.GONE
            Player.STATE_BUFFERING -> {
                statusTxt.text = "缓冲中…"
                statusTxt.visibility = View.VISIBLE
            }
            Player.STATE_ENDED -> {
                statusTxt.text = "流结束，重连中…"
                statusTxt.visibility = View.VISIBLE
                handler.postDelayed(retry, 3000)
            }
        }
    }

    override fun onVideoSizeChanged(videoSize: VideoSize) {
        if (videoSize.width <= 0 || videoSize.height <= 0) return
        videoW = videoSize.width
        videoH = videoSize.height
        arf.setAspectRatio(videoSize.width * videoSize.pixelWidthHeightRatio /
                           videoSize.height)
    }

    override fun onPlayerError(error: PlaybackException) {
        statusTxt.text = "连接失败，3s 后重试"
        statusTxt.visibility = View.VISIBLE
        handler.postDelayed(retry, 3000)
    }

    // ---------- AI 叠加层（检测框 / 轨道走廊 / 区域绘制） ----------

    inner class AiOverlay(ctx: Context, private val pane: VideoPane) : View(ctx) {
        var drawMode = false
            private set
        private val pts = mutableListOf<Pair<Float, Float>>()
        private var doneRect: RectF? = null
        private var cancelRect: RectF? = null
        private val dp = resources.displayMetrics.density

        private val pBox = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * dp
        }
        private val pFill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 11f * dp
            typeface = Typeface.DEFAULT_BOLD
        }
        private val pDim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 10f * dp
        }
        // ---- P1 零分配绘制：复用路径/虚线/角括号/矩形（原实现每帧新建） ----
        private val corPath = Path()
        private val corDash = DashPathEffect(floatArrayOf(14f, 10f), 0f)
        private val drawDash = DashPathEffect(floatArrayOf(12f, 8f), 0f)
        private val detCorners = arrayOf(FloatArray(4), FloatArray(4))
        private var detCornerIdx = 0
        private val scratchRect = RectF()

        fun beginDraw() {
            drawMode = true
            pts.clear()
            invalidate()
        }

        fun cancelDraw() {
            drawMode = false
            pts.clear()
            invalidate()
        }

        private fun toView(rect: RectF, nx: Float, ny: Float) =
            rect.left + nx * rect.width() to rect.top + ny * rect.height()

        override fun onDraw(c: Canvas) {
            val rect = pane.videoRectOnView()
            // ---- 轨道/走廊区域 ----
            val cor = pane.corridor
            if (cor != null && rect != null) {
                corPath.reset()
                cor.forEachIndexed { i, (nx, ny) ->
                    val (x, y) = toView(rect, nx, ny)
                    if (i == 0) corPath.moveTo(x, y) else corPath.lineTo(x, y)
                }
                corPath.close()
                pFill.style = Paint.Style.FILL
                pFill.color = Color.argb(36, 0, 229, 255)
                c.drawPath(corPath, pFill)
                pBox.color = HudStyle.ACCENT
                pBox.pathEffect = corDash
                c.drawPath(corPath, pBox)
                pBox.pathEffect = null
                // 区域名
                val cx = cor.map { it.first }.average().toFloat()
                val cy = cor.map { it.second }.average().toFloat()
                val (lx, ly) = toView(rect, cx, cy)
                pText.color = HudStyle.ACCENT
                val lab = "轨道/走廊"
                c.drawText(lab, lx - pText.measureText(lab) / 2, ly, pText)
            }
            // ---- AI 检测框（四角括号 + 标签） ----
            if (pane.aiEnabled && rect != null && pane.videoW > 0) {
                val vw = pane.videoW.toFloat()
                val vh = pane.videoH.toFloat()
                for (d in pane.aiDets) {
                    val (vx1, vy1) = toView(rect, d.x1 / vw, d.y1 / vh)
                    val (vx2, vy2) = toView(rect, d.x2 / vw, d.y2 / vh)
                    val color = when {
                        d.intruder -> Color.parseColor("#FF1744")
                        d.cat == 0 -> Color.parseColor("#69F0AE")
                        d.cat == 1 -> Color.parseColor("#2196F3")
                        else -> HudStyle.AMBER
                    }
                    val bw = vx2 - vx1
                    val bh = vy2 - vy1
                    val cl = minOf(16f * dp, bw / 3, bh / 3).coerceAtLeast(6f * dp)
                    pBox.color = color
                    pBox.strokeWidth = (if (d.intruder) 3f else 2.5f) * dp
                    val q = detCorners[detCornerIdx]
                    detCornerIdx = detCornerIdx xor 1
                    q[0] = vx1; q[1] = vy1; q[2] = 1f; q[3] = 1f
                    c.drawLine(q[0], q[1], q[0] + q[2] * cl, q[1], pBox)
                    c.drawLine(q[0], q[1], q[0], q[1] + q[3] * cl, pBox)
                    q[0] = vx2; q[1] = vy1; q[2] = -1f; q[3] = 1f
                    c.drawLine(q[0], q[1], q[0] + q[2] * cl, q[1], pBox)
                    c.drawLine(q[0], q[1], q[0], q[1] + q[3] * cl, pBox)
                    q[0] = vx1; q[1] = vy2; q[2] = 1f; q[3] = -1f
                    c.drawLine(q[0], q[1], q[0] + q[2] * cl, q[1], pBox)
                    c.drawLine(q[0], q[1], q[0], q[1] + q[3] * cl, pBox)
                    q[0] = vx2; q[1] = vy2; q[2] = -1f; q[3] = -1f
                    c.drawLine(q[0], q[1], q[0] + q[2] * cl, q[1], pBox)
                    c.drawLine(q[0], q[1], q[0], q[1] + q[3] * cl, pBox)
                    val name = if (d.cat == 2) d.name else AiNames.CAT[d.cat]
                    val label = "${if (d.intruder) "闯入·" else ""}$name " +
                                "%.2f".format(d.conf)
                    val tw = pText.measureText(label) + 8 * dp
                    val th = 16f * dp
                    var ly = vy1 - th - 3 * dp
                    if (ly < rect.top + 2) ly = vy2 + 3 * dp
                    pFill.style = Paint.Style.FILL
                    pFill.color = color
                    c.drawRect(vx1, ly, vx1 + tw, ly + th, pFill)
                    pText.color = Color.parseColor("#05090F")
                    c.drawText(label, vx1 + 4 * dp, ly + th - 4.5f * dp, pText)
                }
                // ---- 人员骨骼（姿态估计：四肢 + 躯干 + 头部跟随） ----
                for (person in pane.aiPoses) {
                    val kp = person.kpts
                    fun kx(i: Int) = rect.left + kp[i * 3] / vw * rect.width()
                    fun ky(i: Int) = rect.top + kp[i * 3 + 1] / vh * rect.height()
                    fun kv(i: Int) = kp[i * 3 + 2]
                    // 躯干与四肢连线（青色）
                    pBox.color = HudStyle.ACCENT
                    pBox.strokeWidth = 2f * dp
                    for ((a, b) in PoseDefs.BONES) {
                        if (kv(a) > PoseDefs.VIS_THR && kv(b) > PoseDefs.VIS_THR) {
                            c.drawLine(kx(a), ky(a), kx(b), ky(b), pBox)
                        }
                    }
                    // 关节点（绿色）
                    pFill.style = Paint.Style.FILL
                    pFill.color = Color.parseColor("#69F0AE")
                    for (i in 0 until 17) {
                        if (kv(i) > PoseDefs.VIS_THR) {
                            c.drawCircle(kx(i), ky(i), 3.5f * dp, pFill)
                        }
                    }
                    // 头部圈（以鼻子为圆心）
                    if (kv(0) > PoseDefs.VIS_THR) {
                        val hr = maxOf(8f * dp,
                            0.16f * (person.x2 - person.x1) / vw * rect.width())
                        pBox.color = Color.parseColor("#69F0AE")
                        pBox.strokeWidth = 2f * dp
                        c.drawCircle(kx(0), ky(0), hr, pBox)
                    }
                }
                // 状态行（画面底部）
                pFill.color = Color.argb(170, 5, 9, 15)
                c.drawRect(rect.left, rect.bottom - 18 * dp, rect.right,
                           rect.bottom, pFill)
                val st = pane.aiStatus.ifEmpty {
                    "AI 检测中 · ${pane.aiMs}ms · 目标 ${pane.aiDets.size}"
                }
                pDim.color = if (pane.aiStatus.isEmpty())
                    Color.parseColor("#69F0AE") else HudStyle.AMBER
                c.drawText(st, rect.left + 5 * dp, rect.bottom - 5.5f * dp, pDim)
            }
            // ---- 轨道区域绘制过程 ----
            if (drawMode) {
                // 顶部提示
                val hint = "点选轨道/走廊角点（≥3 个），再点「完成」"
                pText.color = HudStyle.ACCENT
                val hw = pText.measureText(hint)
                pFill.color = Color.argb(200, 11, 20, 29)
                val hy = 34f * dp
                scratchRect.set(width / 2 - hw / 2 - 10 * dp, hy - 16 * dp,
                                width / 2 + hw / 2 + 10 * dp, hy + 8 * dp)
                c.drawRoundRect(scratchRect, 8 * dp, 8 * dp, pFill)
                c.drawText(hint, width / 2 - hw / 2, hy, pText)
                // 已有点与连线
                if (rect != null) {
                    pBox.color = HudStyle.ACCENT
                    pBox.strokeWidth = 2f * dp
                    pBox.pathEffect = drawDash
                    var prev: Pair<Float, Float>? = null
                    for ((nx, ny) in pts) {
                        val (x, y) = toView(rect, nx, ny)
                        prev?.let { c.drawLine(it.first, it.second, x, y, pBox) }
                        pFill.color = HudStyle.ACCENT
                        c.drawCircle(x, y, 5f * dp, pFill)
                        prev = x to y
                    }
                    pBox.pathEffect = null
                }
                // 完成 / 取消按钮（右上）
                val bw2 = 76f * dp
                val bh2 = 34f * dp
                val m = 10f * dp
                val cy2 = m + 4 * dp
                val okR = RectF(width - m - bw2 - bw2 - m, cy2,
                                width - m - bw2 - m, cy2 + bh2)
                val noR = RectF(width - m - bw2, cy2, width - m, cy2 + bh2)
                doneRect = okR
                cancelRect = noR
                pText.textSize = 13f * dp
                val okOn = pts.size >= 3
                pFill.color = if (okOn) Color.parseColor("#0E5A46")
                else Color.parseColor("#26313C")
                c.drawRoundRect(okR, 8 * dp, 8 * dp, pFill)
                pText.color = if (okOn) Color.parseColor("#69F0AE") else HudStyle.TXT_DIM
                c.drawText("✔ 完成", okR.left + 12 * dp, okR.centerY() + 5 * dp, pText)
                pFill.color = Color.parseColor("#4A1A24")
                c.drawRoundRect(noR, 8 * dp, 8 * dp, pFill)
                pText.color = Color.parseColor("#FF5252")
                c.drawText("✖ 取消", noR.left + 12 * dp, noR.centerY() + 5 * dp, pText)
                pText.textSize = 11f * dp
            }
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (!drawMode) return false
            if (ev.action != MotionEvent.ACTION_UP) return true
            val x = ev.x
            val y = ev.y
            doneRect?.let {
                if (it.contains(x, y)) {
                    if (pts.size >= 3) {
                        val out = pts.toList()
                        drawMode = false
                        pts.clear()
                        invalidate()
                        pane.finishCorridorDraw(out)
                    }
                    return true
                }
            }
            cancelRect?.let {
                if (it.contains(x, y)) {
                    cancelDraw()
                    return true
                }
            }
            val rect = pane.videoRectOnView() ?: return true
            if (rect.contains(x, y)) {
                val nx = ((x - rect.left) / rect.width()).coerceIn(0f, 1f)
                val ny = ((y - rect.top) / rect.height()).coerceIn(0f, 1f)
                if (pts.size < 8) pts.add(nx to ny)
                invalidate()
            }
            return true
        }
    }
}
