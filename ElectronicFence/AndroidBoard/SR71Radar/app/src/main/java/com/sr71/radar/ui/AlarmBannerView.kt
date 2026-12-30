package com.sr71.radar.ui

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View

/**
 * 报警横幅（Win 版 AlarmBanner 移植）：工业 hazard 滚动斜纹 + 闪烁 + 投影文字
 * 等级：1 提醒(琥珀) / 2 报警(红) / 3 制动(深红)
 */
class AlarmBannerView @JvmOverloads constructor(
    ctx: Context, attrs: AttributeSet? = null
) : View(ctx, attrs) {

    companion object {
        /** 等级 → (底色, 闪烁深色, 文字色) */
        val STYLES = mapOf(
            1 to Triple(Color.parseColor("#B8820A"), Color.parseColor("#6B4E00"),
                        Color.parseColor("#1A1200")),
            2 to Triple(HudStyle.DANGER, HudStyle.DANGER_DARK, Color.WHITE),
            3 to Triple(HudStyle.DANGER, Color.parseColor("#5A0014"), Color.WHITE),
        )
    }

    var text = ""
    var flash = false
    var level = 2
    var off = 0f

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 25f; typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.1f
    }
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat(); val h = height.toFloat()
        val (base, dark, txtc) = STYLES[level] ?: STYLES.getValue(2)
        p.style = Paint.Style.FILL
        p.color = if (flash) base else dark
        canvas.drawRect(0f, 0f, w, h, p)
        // 滚动斜纹
        p.color = Color.argb(70, 0, 0, 0)
        path.reset()
        val step = 36f
        var x = -h + (off % step)
        while (x < w + h) {
            path.moveTo(x, h)
            path.lineTo(x + 14f, h)
            path.lineTo(x + 14f + h, 0f)
            path.lineTo(x + h, 0f)
            path.close()
            x += step
        }
        canvas.drawPath(path, p)
        // 上下高光线
        p.color = Color.argb(70, 255, 255, 255)
        canvas.drawRect(0f, 0f, w, 1f, p)
        canvas.drawRect(0f, h - 1f, w, h, p)
        // 文字（带投影）
        tp.color = Color.argb(130, 0, 0, 0)
        HudStyle.drawCentered(canvas, w / 2f + 2f, h / 2f + 2f, text, tp)
        tp.color = txtc
        HudStyle.drawCentered(canvas, w / 2f, h / 2f, text, tp)
    }
}
