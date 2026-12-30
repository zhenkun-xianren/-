package com.sr71.radar.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ToggleButton

/** Local visual preview only. Neither toggle is bound to an alarm, PLC, relay or preference. */
internal class StopPreviewPanel(context: Context) : LinearLayout(context) {
    companion object {
        // Same pixel units as the board's existing video column.
        const val HEIGHT = 98
        fun videoLayout() = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
    }

    init {
        orientation = VERTICAL
        setPadding(0, 8, 0, 0)
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = "停车断电联动"
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(HudStyle.TXT)
            }, LayoutParams(0, MATCH_PARENT, 1f))
            addView(TextView(context).apply {
                text = "仅界面演示 · 未接入控制"
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f)
                setTextColor(HudStyle.AMBER)
            })
        }
        addView(header, LayoutParams(MATCH_PARENT, 24))
        val buttons = LinearLayout(context).apply {
            addView(option("检测到人"), LayoutParams(0, MATCH_PARENT, 1f))
            addView(option("检测到静止物"), LayoutParams(0, MATCH_PARENT, 1f).apply { leftMargin = 10 })
        }
        addView(buttons, LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = 6 })
    }

    private fun option(label: String) = ToggleButton(context).apply {
        // No persistent ID or saved state. A new board screen always starts with both off.
        isSaveEnabled = false
        isChecked = false
        isAllCaps = false
        buttonDrawable = null
        stateListAnimator = null
        gravity = Gravity.CENTER
        typeface = Typeface.DEFAULT_BOLD
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f)
        setPadding(4, 0, 4, 0)
        isSingleLine = true
        fun styledLabel(on: Boolean): CharSequence {
            val state = if (on) "开" else "关"
            val accent = if (on) HudStyle.ACCENT else Color.parseColor("#97ABBE")
            val textLabel = "$label　│　$state"
            return SpannableString(textLabel).apply {
                setSpan(ForegroundColorSpan(if (on) Color.parseColor("#218693") else HudStyle.GRID_MAJOR),
                    label.length, length - 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(accent), length - 1, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(AbsoluteSizeSpan(16), length - 1, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        textOn = styledLabel(true)
        textOff = styledLabel(false)
        text = textOff
        fun render(on: Boolean) {
            val state = if (on) "开" else "关"
            contentDescription = "$label，停车断电演示，$state"
            setTextColor(if (on) HudStyle.ACCENT else HudStyle.TXT)
            background = GradientDrawable().apply {
                setColor(if (on) Color.parseColor("#063640") else Color.parseColor("#101E2B"))
                setStroke(if (on) 2 else 1, if (on) HudStyle.ACCENT else HudStyle.GRID_MAJOR)
                cornerRadius = 12f
            }
        }
        setOnCheckedChangeListener { _, on -> render(on) }
        render(false)
    }
}
