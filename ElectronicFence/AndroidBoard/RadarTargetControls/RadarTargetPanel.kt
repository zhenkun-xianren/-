package com.sr71.radar

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ToggleButton

/** Two independent controls for the four radar channels. No hardware calls. */
internal class RadarTargetPanel(
    context: Context, private val changed: (TargetSelection) -> Unit
) : LinearLayout(context) {
    companion object {
        const val HEIGHT = 98
        fun videoSize() = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
    }

    private val summary = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f)
        setTextColor(Color.parseColor("#B8CBDD"))
        gravity = Gravity.CENTER_VERTICAL or Gravity.END
        isSingleLine = true
    }
    private val people = option("检测人", true)
    private val items = option("检测物", false)
    val selection: TargetSelection get() = TargetSelection(people.isChecked, items.isChecked)

    init {
        orientation = VERTICAL
        setPadding(0, 8, 0, 0)
        val heading = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = "雷达报警与制动"
                setTextColor(HudStyle.TXT)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f)
                typeface = Typeface.DEFAULT_BOLD
            })
            addView(summary, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
        addView(heading, LayoutParams(LayoutParams.MATCH_PARENT, 24))
        addView(LinearLayout(context).apply {
            addView(people, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
            addView(items, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { leftMargin = 10 })
        }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = 8 })
        updateSummary()
    }

    private fun updateSummary() {
        val current = selection
        summary.text = current.description + "  ·  摄像头独立"
        summary.setTextColor(if (current.people && current.objects) Color.parseColor("#B8CBDD") else HudStyle.AMBER)
    }

    private fun option(title: String, person: Boolean): ToggleButton = ToggleButton(context).apply {
        isSaveEnabled = false
        isAllCaps = false
        buttonDrawable = null
        stateListAnimator = null
        gravity = Gravity.CENTER
        isSingleLine = true
        typeface = Typeface.DEFAULT_BOLD
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f)
        setPadding(13, 0, 13, 0)
        textOn = "$title  开"
        textOff = "$title  关"
        isChecked = true
        fun render(on: Boolean) {
            val color = if (on) HudStyle.ACCENT else Color.parseColor("#A2B3C6")
            contentDescription = "$title，雷达报警与制动，" + if (on) "开" else "关"
            setTextColor(color)
            background = GradientDrawable().apply {
                setColor(if (on) Color.parseColor("#07333D") else Color.parseColor("#101C29"))
                setStroke(if (on) 2 else 1, if (on) color else Color.parseColor("#3A5065"))
                cornerRadius = 12f
            }
            setCompoundDrawablesWithIntrinsicBounds(
                Symbol(person, color), null, SwitchMark(on, color), null
            )
        }
        render(true)
        setOnCheckedChangeListener { _, on ->
            render(on)
            updateSummary()
            changed(selection)
        }
    }

    private abstract class Mark(private val width: Int, color: Int) : Drawable() {
        protected val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            strokeWidth = 2.1f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        override fun getIntrinsicWidth() = width
        override fun getIntrinsicHeight() = 26
        override fun setAlpha(value: Int) { ink.alpha = value }
        override fun setColorFilter(value: ColorFilter?) { ink.colorFilter = value }
        @Deprecated("Deprecated in Android")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
    private class Symbol(private val person: Boolean, color: Int) : Mark(24, color) {
        override fun draw(canvas: Canvas) {
            ink.style = Paint.Style.STROKE
            if (person) {
                canvas.drawCircle(12f, 7.5f, 4.4f, ink)
                canvas.drawArc(3f, 14f, 21f, 30f, 180f, 180f, false, ink)
            } else {
                val outline = android.graphics.Path().apply {
                    moveTo(2f, 8f); lineTo(12f, 3f); lineTo(22f, 8f)
                    lineTo(22f, 19f); lineTo(12f, 24f); lineTo(2f, 19f); close()
                    moveTo(2f, 8f); lineTo(12f, 13f); lineTo(22f, 8f)
                    moveTo(12f, 13f); lineTo(12f, 24f)
                }
                canvas.drawPath(outline, ink)
            }
        }
    }
    private class SwitchMark(private val on: Boolean, color: Int) : Mark(36, color) {
        override fun draw(canvas: Canvas) {
            ink.alpha = if (on) 255 else 95
            canvas.drawRoundRect(0f, 3f, 36f, 23f, 10f, 10f, ink)
            val old = ink.color
            ink.color = if (on) Color.parseColor("#05313B") else Color.parseColor("#DCE6EF")
            canvas.drawCircle(if (on) 26f else 10f, 13f, 7f, ink)
            ink.color = old
        }
    }
}
