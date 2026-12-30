package com.sr71.radar.ui

import com.sr71.radar.control.Sr71Analysis

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF

/**
 * HUD 科幻风配色与绘图工具（与 Win 版 radar_gui_qt.py 完全一致）
 */
object HudStyle {
    val BG = Color.parseColor("#05090F")
    val PANEL = Color.parseColor("#0B141D")
    val PANEL_EDGE = Color.parseColor("#1C3245")
    val SECTOR = Color.parseColor("#081019")
    val GRID = Color.parseColor("#1B2A3A")
    val GRID_MAJOR = Color.parseColor("#2C4256")
    val ACCENT = Color.parseColor("#00E5FF")
    val NEON = Color.parseColor("#39FF14")
    val AMBER = Color.parseColor("#FFB300")
    val GOLD = Color.parseColor("#E8B54D")
    val TXT = Color.parseColor("#ECEFF1")
    val TXT_DIM = Color.parseColor("#6E8296")
    val DANGER = Color.parseColor("#FF1744")
    val DANGER_DARK = Color.parseColor("#8C0F28")

    val LABEL_COLORS = mapOf(
        Sr71Analysis.LABEL_STATIC to Color.parseColor("#4CAF50"),
        Sr71Analysis.LABEL_PERSON to Color.parseColor("#FF9800"),
        Sr71Analysis.LABEL_CAR to Color.parseColor("#AB47BC"),
        Sr71Analysis.LABEL_UNKNOWN to Color.parseColor("#FFFFFF"),
    )

    val REGION_COLORS = intArrayOf(
        Color.parseColor("#00E5FF"), Color.parseColor("#FFB300"), Color.parseColor("#AB47BC"))
    val REGION_ACTIONS = arrayOf("提醒", "报警", "制动")
    val ACTION_LEVEL = mapOf("提醒" to 1, "报警" to 2, "制动" to 3)
    val ACTION_TRIG_COLOR = mapOf("提醒" to AMBER, "报警" to DANGER, "制动" to DANGER)
    const val MAX_SOFT_REGIONS = 3

    fun blend(c1: Int, c2: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * f).toInt(),
            (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * f).toInt(),
            (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * f).toInt())
    }

    fun withAlpha(c: Int, a: Int): Int =
        (c and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)

    /** 以 (cx, cy) 为圆心画居中文字（cy 为文字垂直中心） */
    fun drawCentered(c: Canvas, cx: Float, cy: Float, text: String, p: Paint) {
        val fm = p.fontMetrics
        val base = cy - (fm.ascent + fm.descent) / 2f
        c.drawText(text, cx - p.measureText(text) / 2f, base, p)
    }

    /** 画胶囊标签：圆角底 + 边框 + 居中文字，返回占用宽度 */
    fun drawPill(c: Canvas, x: Float, y: Float, text: String, textPaint: Paint,
                 borderColor: Int, bgColor: Int, padH: Float = 10f): Float {
        val tw = textPaint.measureText(text)
        val th = textPaint.textSize * 1.55f
        val rect = RectF(x, y, x + tw + padH * 2, y + th)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL; color = bgColor
        }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.5f; color = borderColor
        }
        c.drawRoundRect(rect, 8f, 8f, fill)
        c.drawRoundRect(rect, 8f, 8f, stroke)
        drawCentered(c, rect.centerX(), rect.centerY(), text, textPaint)
        return rect.width()
    }
}
