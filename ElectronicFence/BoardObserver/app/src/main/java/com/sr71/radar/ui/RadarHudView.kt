package com.sr71.radar.ui

import com.sr71.radar.control.Sr71Analysis
import com.sr71.radar.protocol.Sr71Protocol
import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import kotlin.math.*

/** SR71Radar 1.5.1 原版雷达绘图。观测程序不使用区域绘制和入侵输出。 */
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
    var modeText = "OFFLINE"
    var selectedId = -1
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

    // ---------- 动画状态 ----------
    private var sweepDeg = -60.0
    private var sweepDir = 1
    private var pulse = 0.0

    /** 每 50ms 由 MainActivity 调用一次，推进动画并重绘 */
    fun tickFrame() {
        sweepDeg += sweepDir * 2.2
        if (sweepDeg >= 60) { sweepDeg = 60.0; sweepDir = -1 }
        else if (sweepDeg <= -60) { sweepDeg = -60.0; sweepDir = 1 }
        pulse += 0.25
        invalidate()
    }

    private var cx = 400f; private var cy = 600f; private var scale = 20f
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
    private val dash43 = floatArrayOf(4f, 3f)
    private val dash23 = floatArrayOf(2f, 3f)
    private val viewCorners = Array(4) { FloatArray(4) }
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
            canvas.drawText("${rM}m", cx + (if (rM.toFloat() == vr) 22f else 8f), ry, monoP)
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
        val dotColor = when(modeText) {
            "LIVE" -> HudStyle.NEON
            "OFFLINE" -> HudStyle.TXT_DIM
            else -> HudStyle.AMBER
        }
        fill.color = if (blink) dotColor else HudStyle.withAlpha(dotColor,75)
        canvas.drawCircle(m + 14f, m + 14f, 5f, fill)
        monoP.color = dotColor; monoP.textSize = 20f
        monoP.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        canvas.drawText(modeText, m + 26f, m + 20f, monoP)
        monoP.typeface = Typeface.MONOSPACE

        // ---- 机车图标（原点；后雷达模式翻转 180°） ----
        if (dirDown) {
            canvas.save()
            canvas.scale(1f, -1f, cx, cy)
            drawVehicle(canvas)
            canvas.restore()
        } else {
            drawVehicle(canvas)
        }

        // ---- 点簇框 + 估算尺寸 ----
        drawClusters(canvas, s, vr.toDouble())

        // ---- 轨迹拖尾 ----
        drawTrails(canvas, s, vr.toDouble())

        // ---- 目标点 ----
        drawTargets(canvas, s, vr.toDouble())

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
            val col = HudStyle.LABEL_COLORS[label] ?: HudStyle.TXT
            val r = if (selectedId == t.objId) 9f else 7f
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
            stroke.color = HudStyle.TXT; stroke.strokeWidth = 1.2f
            canvas.drawCircle(x, y, r, stroke)
            // 选择光圈仅表示右栏的当前目标。
            if (selectedId == t.objId) {
                val pr = r + 10f + 4f * sin(pulse).toFloat()
                stroke.color = HudStyle.withAlpha(col, 220)
                stroke.strokeWidth = 2f
                canvas.drawCircle(x, y, pr, stroke)
            }
            // 标签胶囊
            var tag = "${t.objId}·$label"
            if (spd >= Sr71Analysis.SPEED_STATIC) tag += " %.1fm/s".format(spd)
            txtP.textSize = 18f; txtP.color = HudStyle.TXT
            val sw = txtP.measureText(tag) + 14f
            val lx = if (x + 11f + sw < width - 8f) x + 11f else maxOf(8f, x - 11f - sw)
            HudStyle.drawPill(canvas, lx, y - 26f, tag, txtP, col,
                              Color.argb(190, 5, 9, 15), 7f)
        }
    }
}
