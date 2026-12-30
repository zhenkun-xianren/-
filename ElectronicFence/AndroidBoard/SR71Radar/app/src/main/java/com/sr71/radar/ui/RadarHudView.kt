package com.sr71.radar.ui

import com.sr71.radar.control.Sr71Analysis
import com.sr71.radar.protocol.Sr71Protocol

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.*

/**
 * 雷达 HUD 主视图（Win 版 RadarWidget 的安卓移植，绘制逻辑逐段对应）
 * ===============================================================
 * 扇形视场 ±60°、距离环、罗盘刻度、48 层渐隐扫描光扇、目标辉光 + 胶囊标签、
 * 入侵脉冲环、轨迹拖尾、点簇尺寸框、硬件区域（四角方位标注）、
 * 软件手绘区域（矩形拖拽 / 多边形逐点）、取景器四角、底部 HUD。
 *
 * 触屏画区域：
 * - rect 模式：按下拖出矩形，松开完成
 * - poly 模式：逐点单击加角点（≥3），由外部"完成"按钮调用 finishPoly() 确认
 */
class RadarHudView @JvmOverloads constructor(
    ctx: Context, attrs: AttributeSet? = null
) : View(ctx, attrs) {

    // ---------- 外部状态（MainActivity 每帧赋值） ----------
    var viewRange = 12.0
        set(v) { field = v; invalidate() }
    var targets: List<Sr71Protocol.RadarTarget> = emptyList()
    var labels: Map<Int, Pair<String, Double>> = emptyMap()
    var trails: Map<Int, List<List<Pair<Double, Double>>>> = emptyMap()
    var clusters: List<Sr71Analysis.Cluster> = emptyList()
    var regionState: Sr71Protocol.RegionState? = null
    var softRegions: List<SoftRegionUI> = emptyList()
    var warningIds: Set<Int> = emptySet()
    var intruderIds: Set<Int> = emptySet()
    var connected = false
    var blink = false
    /** 后雷达模式：扇形朝下（车头朝下的后视视角） */
    var dirDown = false
        set(v) { field = v; invalidate() }
    /** 雷达输出已关闭/无数据时显示占位文字 */
    var offHint: String? = null

    /** 米制纵向坐标 → 画布 y（dirDown 时镜像） */
    private fun yM(lo: Double, s: Float): Float =
        if (dirDown) cy + (lo * s).toFloat() else cy - (lo * s).toFloat()

    /** 软件区域绘制态（颜色/触发色/标签由 MainActivity 计算好） */
    data class SoftRegionUI(
        val pts: List<Pair<Double, Double>>,   // (纵向 long, 横向 lat)
        val color: Int,
        val trigColor: Int,
        val label: String,
        val hasIntruders: Boolean,
    )

    // ---------- 动画状态 ----------
    private var sweepDeg = -60.0
    private var sweepDir = 1
    private var dashOff = 0f
    private var pulse = 0.0

    /** 每 50ms 由 MainActivity 调用一次，推进动画并重绘 */
    fun tickFrame() {
        sweepDeg += sweepDir * 2.2
        if (sweepDeg >= 60) { sweepDeg = 60.0; sweepDir = -1 }
        else if (sweepDeg <= -60) { sweepDeg = -60.0; sweepDir = 1 }
        dashOff = (dashOff + 0.8f) % 20f
        pulse += 0.25
        invalidate()
    }

    // ---------- 鼠标画区域 ----------
    var drawMode: String? = null          // null / "rect" / "poly"
        private set
    val drawPts = mutableListOf<Pair<Double, Double>>()
    private var dragStart: Pair<Double, Double>? = null
    private var hover: Pair<Double, Double>? = null

    var onRegionDrawn: ((List<Pair<Double, Double>>) -> Unit)? = null
    var onDrawModeChanged: ((String?) -> Unit)? = null

    fun startDraw(mode: String) {
        drawMode = mode
        drawPts.clear()
        dragStart = null
        hover = null
        onDrawModeChanged?.invoke(mode)
        invalidate()
    }

    fun cancelDraw() {
        drawMode = null
        drawPts.clear()
        dragStart = null
        hover = null
        onDrawModeChanged?.invoke(null)
        invalidate()
    }

    fun canFinishPoly(): Boolean = drawMode == "poly" && drawPts.size >= 3

    fun finishPoly() {
        if (canFinishPoly()) {
            onRegionDrawn?.invoke(drawPts.toList())
        }
        cancelDraw()
    }

    // ---------- 坐标换算 ----------
    private var cx = 400f; private var cy = 600f; private var scale = 20f

    private fun toRadar(x: Float, y: Float): Pair<Double, Double> {
        val lo = if (dirDown) (y - cy) / scale else (cy - y) / scale
        return lo.toDouble() to ((x - cx) / scale.toDouble())
    }

    private fun insideSector(lo: Double, la: Double): Boolean =
        lo in 0.3..viewRange && abs(Math.toDegrees(atan2(la, lo))) <= 60

    // ---------- 触屏事件 ----------
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val mode = drawMode ?: return super.onTouchEvent(e)
        val (lo, la) = toRadar(e.x, e.y)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!insideSector(lo, la)) return true
                if (mode == "rect") {
                    dragStart = lo to la
                    drawPts.clear(); drawPts.add(lo to la); drawPts.add(lo to la)
                } else {
                    drawPts.add(lo to la)
                    onDrawModeChanged?.invoke(mode)   // 刷新"完成"按钮可用态
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (mode == "rect" && dragStart != null) {
                    if (insideSector(lo, la)) {
                        drawPts[1] = lo to la
                    }
                } else {
                    hover = lo to la
                }
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                if (mode == "rect" && dragStart != null) {
                    val (l1, t1) = dragStart!!
                    val (l2, t2) = if (insideSector(lo, la)) lo to la
                                   else drawPts.last()
                    dragStart = null
                    val loMin = minOf(l1, l2); val loMax = maxOf(l1, l2)
                    val laMin = minOf(t1, t2); val laMax = maxOf(t1, t2)
                    if (loMax - loMin >= 0.5 && laMax - laMin >= 0.5) {
                        onRegionDrawn?.invoke(listOf(
                            loMin to laMin, loMin to laMax,
                            loMax to laMax, loMax to laMin))
                        cancelDraw()
                    } else {
                        drawPts.clear()
                        invalidate()
                    }
                }
            }
        }
        return true
    }

    // ---------- 画笔（复用，避免 onDraw 分配） ----------
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = HudStyle.TXT; textSize = 22f; typeface = Typeface.DEFAULT_BOLD
    }
    private val monoP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = HudStyle.TXT_DIM; textSize = 17f; typeface = Typeface.MONOSPACE
    }
    private val tmpRect = RectF()
    private val tmpPath = Path()
    // ---- P1 零分配绘制：虚线间隔/角括号/坐标点全部复用（onDraw 20Hz，原实现每帧大量小对象分配） ----
    private val dash64 = floatArrayOf(6f, 4f)
    private val dash43 = floatArrayOf(4f, 3f)
    private val dash23 = floatArrayOf(2f, 3f)
    private val viewCorners = Array(4) { FloatArray(4) }
    private val regionCorners = Array(4) { FloatArray(4) }
    private val ptPool = arrayOf(PointF(), PointF(), PointF(), PointF())
    private var ptIdx = 0
    private val crossDirs = arrayOf(1f to 0f, -1f to 0f, 0f to 1f, 0f to -1f)

    private fun pt(aDeg: Double, r: Float): PointF {
        val rad = Math.toRadians(aDeg)
        val dy = r * cos(rad).toFloat()
        val p = ptPool[ptIdx]
        ptIdx = (ptIdx + 1) and 3
        p.set(cx + r * sin(rad).toFloat(),
              if (dirDown) cy + dy else cy - dy)
        return p
    }

    /** Qt drawPie/drawArc（0°=3 点钟逆时针）→ 安卓 drawArc（0°=3 点钟顺时针） */
    private fun arcQt(rect: RectF, startQtDeg: Float, spanDeg: Float,
                      useCenter: Boolean, paint: Paint) {
        canvasSafeDrawArc(rect, -(startQtDeg + spanDeg), spanDeg, useCenter, paint)
    }

    private var canvasRef: Canvas? = null
    private fun canvasSafeDrawArc(rect: RectF, start: Float, sweep: Float,
                                  useCenter: Boolean, paint: Paint) {
        canvasRef?.drawArc(rect, start, sweep, useCenter, paint)
    }

    // ---------- 主绘制 ----------
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvasRef = canvas
        val w = width.toFloat(); val h = height.toFloat()
        val vr = viewRange.toFloat()

        // ---- 背景渐变 + 点阵纹理 ----
        fill.shader = LinearGradient(0f, 0f, 0f, h,
            Color.parseColor("#0A1522"), HudStyle.BG, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, fill)
        fill.shader = null
        fill.color = Color.parseColor("#0E1D2C")
        var gx = 20f
        while (gx < w) {
            var gy = 20f
            while (gy < h) {
                canvas.drawRect(gx, gy, gx + 2f, gy + 2f, fill)
                gy += 36f
            }
            gx += 36f
        }

        cx = w / 2f
        cy = if (dirDown) 90f else h - 90f
        // 扇形半角 60°：横向约束按 sin60°≈0.866 算，纵向给顶部横幅/底部原点各留边距
        val s = minOf((w - 40f) / (vr * 1.732f), (h - 210f) / vr.toFloat())
        scale = s
        val rr = (vr * s).toFloat()
        val arcStart = if (dirDown) 210f else 30f

        // ---- 扇形探测区（径向渐变） ----
        fill.shader = RadialGradient(cx, cy, rr,
            intArrayOf(Color.parseColor("#0D1E2C"), Color.parseColor("#0A1722"),
                       Color.parseColor("#060D15")),
            floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
        tmpRect.set(cx - rr, cy - rr, cx + rr, cy + rr)
        arcQt(tmpRect, arcStart, 120f, true, fill)
        fill.shader = null

        // ---- 距离环 ----
        val step = if (vr <= 12) 2 else 4
        var rM = step
        while (rM <= vr.toInt()) {
            val r0 = rM * s
            val major = rM % (step * 2) == 0
            stroke.color = if (major) HudStyle.GRID_MAJOR else HudStyle.GRID
            stroke.strokeWidth = if (major) 1.4f else 1f
            stroke.pathEffect = null
            tmpRect.set(cx - r0, cy - r0, cx + r0, cy + r0)
            arcQt(tmpRect, arcStart, 120f, false, stroke)
            monoP.textSize = 17f; monoP.color = HudStyle.TXT_DIM
            val ry = if (dirDown) cy + r0 + 14f else cy - r0 - 4f
            canvas.drawText("${rM}m", cx + 8f, ry, monoP)
            rM += step
        }

        // ---- 角度辐射线 + 罗盘刻度 ----
        var a = -60
        while (a <= 60) {
            stroke.color = HudStyle.GRID; stroke.strokeWidth = 1f
            val e = pt(a.toDouble(), rr)
            canvas.drawLine(cx, cy, e.x, e.y, stroke)
            monoP.textSize = 17f; monoP.color = HudStyle.TXT_DIM
            val lp = pt(a.toDouble(), rr + 16f)
            HudStyle.drawCentered(canvas, lp.x, lp.y + 6f, "$a°", monoP)
            a += 15
        }
        // 外圈刻度齿
        a = -60
        while (a <= 60) {
            val major = a % 15 == 0
            val ln = if (major) 10f else 5f
            stroke.color = if (major) HudStyle.blend(HudStyle.ACCENT, HudStyle.BG, 0.25f)
                           else HudStyle.GRID_MAJOR
            stroke.strokeWidth = if (major) 2f else 1f
            val p1 = pt(a.toDouble(), rr - ln); val p2 = pt(a.toDouble(), rr)
            canvas.drawLine(p1.x, p1.y, p2.x, p2.y, stroke)
            a += 5
        }
        // 外圈加亮 + 双辉光环
        stroke.color = HudStyle.ACCENT; stroke.strokeWidth = 2.2f
        tmpRect.set(cx - rr, cy - rr, cx + rr, cy + rr)
        arcQt(tmpRect, arcStart, 120f, false, stroke)
        stroke.color = HudStyle.withAlpha(HudStyle.ACCENT, 60); stroke.strokeWidth = 1.2f
        tmpRect.set(cx - rr - 7, cy - rr - 7, cx + rr + 7, cy + rr + 7)
        arcQt(tmpRect, arcStart, 120f, false, stroke)
        stroke.color = HudStyle.withAlpha(HudStyle.ACCENT, 35); stroke.strokeWidth = 1f
        tmpRect.set(cx - rr - 14, cy - rr - 14, cx + rr + 14, cy + rr + 14)
        arcQt(tmpRect, arcStart, 120f, false, stroke)

        // ---- 扫描拖尾（楔形 + 48 条渐隐线 + 头部辉光） ----
        val span = 14f
        val startQt = (if (dirDown) 270.0 else 90.0) -
                      sweepDeg + (if (sweepDir == 1) 0.0 else -span.toDouble())
        fill.color = HudStyle.withAlpha(HudStyle.ACCENT, 13)
        tmpRect.set(cx - rr, cy - rr, cx + rr, cy + rr)
        arcQt(tmpRect, startQt.toFloat(), span, true, fill)
        for (i in 0 until 48) {
            val deg = sweepDeg - sweepDir * i * 0.3
            if (abs(deg) > 60) continue
            stroke.color = HudStyle.withAlpha(HudStyle.ACCENT,
                (190 * (1 - i / 48.0).pow(1.8)).toInt())
            stroke.strokeWidth = if (i == 0) 2.4f else 1.0f
            val e = pt(deg, rr)
            canvas.drawLine(cx, cy, e.x, e.y, stroke)
        }
        val hp = pt(sweepDeg, rr)
        fill.shader = RadialGradient(hp.x, hp.y, 14f,
            HudStyle.withAlpha(HudStyle.ACCENT, 220),
            HudStyle.withAlpha(HudStyle.ACCENT, 0), Shader.TileMode.CLAMP)
        canvas.drawCircle(hp.x, hp.y, 14f, fill)
        fill.shader = null
        fill.color = Color.parseColor("#EFFFFF")
        canvas.drawCircle(hp.x, hp.y, 3f, fill)

        // ---- 圆角 bezel 内框 ----
        stroke.color = Color.parseColor("#16283A"); stroke.strokeWidth = 1.5f
        stroke.pathEffect = null
        tmpRect.set(6f, 6f, w - 6f, h - 6f)
        canvas.drawRoundRect(tmpRect, 12f, 12f, stroke)

        // ---- 取景器四角 + LIVE ----
        val m = 14f; val arm = 26f
        stroke.color = Color.parseColor("#2C4256"); stroke.strokeWidth = 3f
        viewCorners[0][0] = m; viewCorners[0][1] = m
        viewCorners[1][0] = w - m; viewCorners[1][1] = m
        viewCorners[2][0] = m; viewCorners[2][1] = h - m
        viewCorners[3][0] = w - m; viewCorners[3][1] = h - m
        viewCorners[0][2] = 1f; viewCorners[0][3] = 1f
        viewCorners[1][2] = -1f; viewCorners[1][3] = 1f
        viewCorners[2][2] = 1f; viewCorners[2][3] = -1f
        viewCorners[3][2] = -1f; viewCorners[3][3] = -1f
        for (q in viewCorners) {
            canvas.drawLine(q[0], q[1], q[0] + arm * q[2], q[1], stroke)
            canvas.drawLine(q[0], q[1], q[0], q[1] + arm * q[3], stroke)
        }
        fill.color = if (blink) HudStyle.NEON else Color.parseColor("#12301A")
        canvas.drawCircle(m + 14f, m + 14f, 5f, fill)
        monoP.color = HudStyle.NEON; monoP.textSize = 20f
        monoP.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        canvas.drawText(if (connected) "LIVE" else "OFFLINE", m + 26f, m + 20f, monoP)
        monoP.typeface = Typeface.MONOSPACE

        // Distance guides are fixed in metres at every zoom and for either sensor orientation.
        if (connected) {
            drawThreshold(canvas, arcStart, s * 5f, HudStyle.AMBER, "5 m  一级")
            drawThreshold(canvas, arcStart, s * 3f, HudStyle.DANGER, "3 m  二级")
        }

        // ---- 机车图标（原点；后雷达模式翻转 180°） ----
        if (dirDown) {
            canvas.save()
            canvas.scale(1f, -1f, cx, cy)
            drawVehicle(canvas)
            canvas.restore()
        } else {
            drawVehicle(canvas)
        }

        // ---- 硬件检测区域框 ----
        drawHwRegion(canvas, s)

        // ---- 软件手绘报警区域 ----
        drawSoftRegions(canvas, s)

        // ---- 绘制中的预览 ----
        drawPreview(canvas, s, w)

        // ---- 点簇框 + 估算尺寸 ----
        drawClusters(canvas, s, vr.toDouble())

        // ---- 轨迹拖尾 ----
        drawTrails(canvas, s, vr.toDouble())

        // ---- 目标点 ----
        drawTargets(canvas, s, vr.toDouble())

        // ---- 入侵红色告警边框 ----
        if (intruderIds.isNotEmpty() || warningIds.isNotEmpty()) {
            stroke.color = HudStyle.withAlpha(if (intruderIds.isNotEmpty()) HudStyle.DANGER else HudStyle.AMBER, 140)
            stroke.strokeWidth = 5f; stroke.pathEffect = null
            canvas.drawRect(3f, 3f, w - 3f, h - 3f, stroke)
        }

        // ---- 雷达关闭/无数据占位提示 ----
        offHint?.let { hint ->
            fill.color = Color.argb(140, 5, 9, 15)
            tmpRect.set(cx - 260f, h / 2f - 34f, cx + 260f, h / 2f + 34f)
            canvas.drawRoundRect(tmpRect, 12f, 12f, fill)
            stroke.color = HudStyle.TXT_DIM; stroke.strokeWidth = 1f
            stroke.pathEffect = null
            canvas.drawRoundRect(tmpRect, 12f, 12f, stroke)
            txtP.textSize = 24f; txtP.color = HudStyle.TXT_DIM
            HudStyle.drawCentered(canvas, cx, h / 2f, hint, txtP)
        }
        canvasRef = null
    }

    private val thresholdDash = DashPathEffect(floatArrayOf(7f, 5f), 0f)
    private fun drawThreshold(canvas: Canvas, angle: Float, radius: Float, color: Int, label: String) {
        tmpRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
        stroke.strokeWidth = 1.8f
        stroke.pathEffect = thresholdDash
        stroke.color = HudStyle.withAlpha(color, 205)
        arcQt(tmpRect, angle, 120f, false, stroke)
        stroke.pathEffect = null
        val anchor = pt(-60.0, radius)
        txtP.color = color
        txtP.textSize = 15f
        val width = txtP.measureText(label)
        canvas.drawText(label, anchor.x - width - 10f, anchor.y + 5f, txtP)
    }

    private fun drawVehicle(canvas: Canvas) {
        fill.shader = RadialGradient(cx, cy + 6f, 40f,
            HudStyle.withAlpha(HudStyle.ACCENT, 60),
            HudStyle.withAlpha(HudStyle.ACCENT, 0), Shader.TileMode.CLAMP)
        canvas.drawOval(cx - 40f, cy + 6f - 22f, cx + 40f, cy + 6f + 22f, fill)
        fill.shader = null
        stroke.color = HudStyle.GOLD; stroke.strokeWidth = 2f
        fill.color = Color.parseColor("#15212C")
        tmpRect.set(cx - 17f, cy - 4f, cx + 17f, cy + 9f)
        canvas.drawRoundRect(tmpRect, 3f, 3f, fill)
        canvas.drawRoundRect(tmpRect, 3f, 3f, stroke)
        tmpRect.set(cx + 3f, cy - 15f, cx + 17f, cy - 4f)
        canvas.drawRoundRect(tmpRect, 2f, 2f, fill)
        canvas.drawRoundRect(tmpRect, 2f, 2f, stroke)
        stroke.color = HudStyle.ACCENT; stroke.strokeWidth = 1.5f
        canvas.drawLine(cx - 17f, cy + 2f, cx + 17f, cy + 2f, stroke)
        stroke.color = HudStyle.GOLD; stroke.strokeWidth = 2f
        fill.color = HudStyle.PANEL
        canvas.drawCircle(cx - 11f, cy + 9f, 5.5f, fill)
        canvas.drawCircle(cx - 11f, cy + 9f, 5.5f, stroke)
        canvas.drawCircle(cx + 7f, cy + 9f, 5.5f, fill)
        canvas.drawCircle(cx + 7f, cy + 9f, 5.5f, stroke)
        fill.color = HudStyle.ACCENT
        canvas.drawCircle(cx + 10f, cy - 12f, 2f, fill)
    }

    private fun drawHwRegion(canvas: Canvas, s: Float) {
        val rs = regionState ?: return
        if (rs.p2Long <= rs.p1Long) return
        val x1 = cx + (rs.p1Lat * s).toFloat(); val y1 = yM(rs.p1Long, s)
        val x2 = cx + (rs.p2Lat * s).toFloat(); val y2 = yM(rs.p2Long, s)
        val rx1 = minOf(x1, x2); val rx2 = maxOf(x1, x2)
        val ry1 = minOf(y1, y2); val ry2 = maxOf(y1, y2)
        val intr = intruderIds.isNotEmpty()
        val col = if (intr) HudStyle.DANGER else HudStyle.ACCENT
        fill.color = HudStyle.withAlpha(col, if (intr) 46 else 18)
        canvas.drawRect(rx1, ry1, rx2, ry2, fill)
        stroke.color = col; stroke.strokeWidth = 2f
        stroke.pathEffect = DashPathEffect(dash64, dashOff)
        canvas.drawRect(rx1, ry1, rx2, ry2, stroke)
        stroke.pathEffect = null
        // 四角括号
        stroke.strokeWidth = 3.5f
        val L = 14f
        regionCorners[0][0] = rx1; regionCorners[0][1] = ry1
        regionCorners[1][0] = rx2; regionCorners[1][1] = ry1
        regionCorners[2][0] = rx1; regionCorners[2][1] = ry2
        regionCorners[3][0] = rx2; regionCorners[3][1] = ry2
        regionCorners[0][2] = 1f; regionCorners[0][3] = 1f
        regionCorners[1][2] = -1f; regionCorners[1][3] = 1f
        regionCorners[2][2] = 1f; regionCorners[2][3] = -1f
        regionCorners[3][2] = -1f; regionCorners[3][3] = -1f
        for (q in regionCorners) {
            canvas.drawLine(q[0], q[1], q[0] + L * q[2], q[1], stroke)
            canvas.drawLine(q[0], q[1], q[0], q[1] + L * q[3], stroke)
        }
        // 区域标题（后雷达模式改放区域下方）
        txtP.textSize = 20f; txtP.color = col
        HudStyle.drawCentered(canvas, (rx1 + rx2) / 2f,
                              if (dirDown) ry2 + 32f else ry1 - 14f,
                              "检测区域 ${rs.regionId}", txtP)
        // 四角方位标注（左前/右前/左后/右后，以机车朝向为准；P1=右后，P2=左前）
        val corners = arrayOf(
            CornerTag("左前(P2)", rs.p2Long, rs.p2Lat, -1, -1),
            CornerTag("右前", rs.p2Long, rs.p1Lat, 1, -1),
            CornerTag("左后", rs.p1Long, rs.p2Lat, -1, 1),
            CornerTag("右后(P1)", rs.p1Long, rs.p1Lat, 1, 1),
        )
        monoP.textSize = 16f
        monoP.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        for (ct in corners) {
            val lx = cx + (ct.la * s).toFloat()
            val ly = yM(ct.lo, s)
            stroke.color = col; stroke.strokeWidth = 2f
            fill.color = HudStyle.BG
            canvas.drawCircle(lx, ly, 4.5f, fill)
            canvas.drawCircle(lx, ly, 4.5f, stroke)
            fill.color = col
            canvas.drawCircle(lx, ly, 2f, fill)
            val txt = "${ct.name} 纵%.1f 横%+.1f".format(ct.lo, ct.la)
            val tw = monoP.measureText(txt) + 10f
            val px = if (ct.sx > 0) lx + 8f else lx - 8f - tw
            val py = if (ct.sy > 0) ly + 4f else ly - 22f
            fill.color = Color.argb(200, 5, 9, 15)
            stroke.color = col; stroke.strokeWidth = 1f
            tmpRect.set(px, py, px + tw, py + 18f)
            canvas.drawRoundRect(tmpRect, 4f, 4f, fill)
            canvas.drawRoundRect(tmpRect, 4f, 4f, stroke)
            monoP.color = HudStyle.TXT
            HudStyle.drawCentered(canvas, tmpRect.centerX(), tmpRect.centerY(), txt, monoP)
        }
        monoP.typeface = Typeface.MONOSPACE
    }

    private data class CornerTag(val name: String, val lo: Double, val la: Double,
                                 val sx: Int, val sy: Int)

    private fun drawSoftRegions(canvas: Canvas, s: Float) {
        for (reg in softRegions) {
            if (reg.pts.size < 3) continue
            tmpPath.reset()
            reg.pts.forEachIndexed { i, (lo, la) ->
                val px = cx + (la * s).toFloat()
                val py = yM(lo, s)
                if (i == 0) tmpPath.moveTo(px, py) else tmpPath.lineTo(px, py)
            }
            tmpPath.close()
            val col = if (reg.hasIntruders) reg.trigColor else reg.color
            fill.color = HudStyle.withAlpha(col, if (reg.hasIntruders) 46 else 20)
            canvas.drawPath(tmpPath, fill)
            stroke.color = col; stroke.strokeWidth = 2f
            stroke.pathEffect = DashPathEffect(dash64, dashOff)
            canvas.drawPath(tmpPath, stroke)
            stroke.pathEffect = null
            fill.color = col
            var cxp = 0f; var top = Float.MAX_VALUE
            for ((lo, la) in reg.pts) {
                val px = cx + (la * s).toFloat()
                val py = yM(lo, s)
                canvas.drawCircle(px, py, 3.5f, fill)
                cxp += px; top = minOf(top, py)
            }
            cxp /= reg.pts.size
            txtP.textSize = 20f; txtP.color = col
            HudStyle.drawCentered(canvas, cxp, top - 16f, reg.label, txtP)
        }
    }

    private fun drawPreview(canvas: Canvas, s: Float, w: Float) {
        if (drawPts.isEmpty()) return
        val pv = drawPts.map { (lo, la) ->
            PointF(cx + (la * s).toFloat(), yM(lo, s))
        }
        stroke.color = HudStyle.NEON; stroke.strokeWidth = 1.8f
        stroke.pathEffect = DashPathEffect(dash43, 0f)
        if (drawMode == "rect" && pv.size == 2) {
            tmpRect.set(minOf(pv[0].x, pv[1].x), minOf(pv[0].y, pv[1].y),
                        maxOf(pv[0].x, pv[1].x), maxOf(pv[0].y, pv[1].y))
            canvas.drawRect(tmpRect, stroke)
        } else {
            for (i in 0 until pv.size - 1) {
                canvas.drawLine(pv[i].x, pv[i].y, pv[i + 1].x, pv[i + 1].y, stroke)
            }
            hover?.let { (lo, la) ->
                val hx = cx + (la * s).toFloat(); val hy = yM(lo, s)
                if (pv.isNotEmpty()) canvas.drawLine(pv.last().x, pv.last().y, hx, hy, stroke)
            }
        }
        stroke.pathEffect = null
        fill.color = HudStyle.NEON
        for (q in pv) canvas.drawCircle(q.x, q.y, 3f, fill)
        // 操作提示
        val tip = if (drawMode == "rect") "拖动后松开完成矩形，点“取消”退出"
                  else "单击添加角点（≥3 个，可画梯形），点上方“✔ 完成”确认"
        txtP.textSize = 20f; txtP.color = HudStyle.NEON
        HudStyle.drawCentered(canvas, w / 2f, 44f, tip, txtP)
    }

    private fun drawClusters(canvas: Canvas, s: Float, vr: Double) {
        stroke.color = Color.parseColor("#546E7A"); stroke.strokeWidth = 1f
        stroke.pathEffect = DashPathEffect(dash23, 0f)
        for (cl in clusters) {
            if (cl.cxLong > vr + 0.5) continue
            val hw = maxOf(cl.width / 2, 0.3)
            val hd = maxOf(cl.depth / 2, 0.3)
            val x1 = cx + ((cl.cxLat - hw) * s).toFloat()
            val x2 = cx + ((cl.cxLat + hw) * s).toFloat()
            val y1 = yM(cl.cxLong + hd, s)
            val y2 = yM(cl.cxLong - hd, s)
            tmpRect.set(minOf(x1, x2), minOf(y1, y2), maxOf(x1, x2), maxOf(y1, y2))
            canvas.drawRect(tmpRect, stroke)
        }
        stroke.pathEffect = null
    }

    private fun drawTrails(canvas: Canvas, s: Float, vr: Double) {
        stroke.strokeWidth = 2f
        stroke.pathEffect = DashPathEffect(dash43, 0f)
        for ((oid, segs) in trails) {
            val label = labels[oid]?.first ?: Sr71Analysis.LABEL_UNKNOWN
            if (label == Sr71Analysis.LABEL_STATIC) continue
            val base = HudStyle.LABEL_COLORS[label] ?: 0xFFFFFF
            stroke.color = HudStyle.withAlpha(base, 170)
            for (seg in segs) {
                if (seg.size < 5) continue
                tmpPath.reset()
                var ok = true
                seg.forEachIndexed { j, (dl, dt) ->
                    if (dl > vr + 0.5) { ok = false; return@forEachIndexed }
                    val x = cx + (dt * s).toFloat()
                    val y = yM(dl, s)
                    if (j == 0) tmpPath.moveTo(x, y) else tmpPath.lineTo(x, y)
                }
                if (ok) canvas.drawPath(tmpPath, stroke)
            }
        }
        stroke.pathEffect = null
    }

    private fun drawTargets(canvas: Canvas, s: Float, vr: Double) {
        for (t in targets) {
            if (t.distLong > vr + 0.5) continue
            val x = cx + (t.distLat * s).toFloat()
            val y = yM(t.distLong, s)
            if (y < -20f || y > height + 20f) continue
            val (label, spd) = labels[t.objId] ?: (Sr71Analysis.LABEL_UNKNOWN to 0.0)
            val isIntr = intruderIds.contains(t.objId)
            val col = if (isIntr) HudStyle.DANGER
                      else if (t.objId in warningIds) HudStyle.AMBER
                      else (HudStyle.LABEL_COLORS[label] ?: 0xFFFFFF)
            val r = if (isIntr) 10f else 7f
            // 辉光（P1：纯色双层圆替代每帧新建 RadialGradient，效果等效且零分配）
            fill.shader = null
            fill.color = HudStyle.withAlpha(col, 42)
            canvas.drawCircle(x, y, r + 16f, fill)
            fill.color = HudStyle.withAlpha(col, 95)
            canvas.drawCircle(x, y, r + 7f, fill)
            // 准星刻线
            stroke.color = col; stroke.strokeWidth = 1.4f; stroke.pathEffect = null
            for (d in crossDirs) {
                canvas.drawLine(x + d.first * (r + 4), y + d.second * (r + 4),
                                x + d.first * (r + 9), y + d.second * (r + 9), stroke)
            }
            // 本体
            fill.color = col
            canvas.drawCircle(x, y, r, fill)
            stroke.color = 0xFFFFFF; stroke.strokeWidth = if (isIntr) 2f else 1.2f
            canvas.drawCircle(x, y, r, stroke)
            // 入侵脉冲环
            if (isIntr) {
                val pr = r + 10f + 4f * sin(pulse).toFloat()
                stroke.color = HudStyle.withAlpha(HudStyle.DANGER, 120)
                stroke.strokeWidth = 2f
                canvas.drawCircle(x, y, pr, stroke)
            }
            // 标签胶囊
            var tag = "${t.objId}·$label"
            if (spd >= Sr71Analysis.SPEED_STATIC) tag += " %.1fm/s".format(spd)
            txtP.textSize = 18f; txtP.color = HudStyle.TXT
            HudStyle.drawPill(canvas, x + 11f, y - 26f, tag, txtP, col,
                              Color.argb(190, 5, 9, 15), 7f)
        }
    }
}
