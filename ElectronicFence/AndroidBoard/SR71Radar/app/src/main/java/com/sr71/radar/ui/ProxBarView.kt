package com.sr71.radar.ui

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View

/** 最近距离 24 段仪表条（纯段位条，标签/数值由外部 TextView 呈现）：越近亮越多，绿→琥珀→红 */
class ProxBarView @JvmOverloads constructor(
    ctx: Context, attrs: AttributeSet? = null
) : View(ctx, attrs) {

    var nearest: Double? = null
    var viewRange = 12.0

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat(); val h = height.toFloat()
        val nSeg = 24; val gap = 2f
        val segW = (w - (nSeg - 1) * gap) / nSeg
        val ratio = nearest?.let { (1.0 - it / viewRange).coerceIn(0.0, 1.0) } ?: 0.0
        val lit = (ratio * nSeg).toInt()
        p.style = Paint.Style.FILL
        for (i in 0 until nSeg) {
            val x = i * (segW + gap)
            val t = i / (nSeg - 1f)
            p.color = if (i < lit) {
                if (t < 0.6f) HudStyle.blend(HudStyle.NEON, HudStyle.AMBER, minOf(1f, t * 1.6f))
                else HudStyle.blend(HudStyle.AMBER, HudStyle.DANGER, (t - 0.6f) / 0.4f)
            } else Color.parseColor("#14202C")
            rect.set(x, 0f, x + segW, h)
            canvas.drawRoundRect(rect, 2f, 2f, p)
        }
    }
}
