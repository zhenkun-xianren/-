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

/** Radar detection filters. Both categories start enabled each time. */
internal class StopPreviewPanel(
    context: Context,
    private val simulation: Boolean = false,
    private val onPreviewChanged: (DetectionPreview) -> Unit,
) : LinearLayout(context) {
    companion object {
        // Same pixel units as the board's existing video column.
        const val HEIGHT = 98
        fun videoLayout() = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
    }

    private val person = option("检测人")
    private val stationary = option("检测静止物品")
    private val scope = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 14f)
        typeface = Typeface.DEFAULT_BOLD
    }
    private var enabledOutputs = emptyMap<Int, String>()

    // The cyan display selector does not affect which channels can participate.
    fun showOutputs(enabled: Map<Int, String>) {
        if (enabledOutputs == enabled && scope.text.isNotEmpty()) return
        enabledOutputs = enabled
        val directions = enabled.values.joinToString("  ") { it.removeSuffix("雷达") }
        scope.text = if (enabled.isEmpty()) "雷达全关" else "已开雷达  $directions"
        scope.setTextColor(if (enabled.isEmpty()) HudStyle.TXT_DIM else HudStyle.NEON)
        publishPreview()
    }

    val selection: DetectionPreview
        get() = DetectionPreview(enabledOutputs.keys, person.isChecked, stationary.isChecked)

    var onSelectionChanged: (() -> Unit)? = null

    private fun publishPreview() {
        onPreviewChanged(selection)
        onSelectionChanged?.invoke()
    }

    init {
        orientation = VERTICAL
        setPadding(0, 8, 0, 0)
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = "雷达两级提醒"
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(HudStyle.TXT)
            })
            addView(scope, LayoutParams(0, MATCH_PARENT, 1f))
            addView(TextView(context).apply {
                text = if (simulation) "模拟 · 无硬件输出" else "一级 5 m  ·  二级 3 m"
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f)
                setTextColor(HudStyle.AMBER)
            })
        }
        addView(header, LayoutParams(MATCH_PARENT, 24))
        val buttons = LinearLayout(context).apply {
            addView(person, LayoutParams(0, MATCH_PARENT, 1f))
            addView(stationary, LayoutParams(0, MATCH_PARENT, 1f).apply { leftMargin = 10 })
        }
        addView(buttons, LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = 6 })
    }

    private fun option(label: String) = ToggleButton(context).apply {
        // No persistent ID or saved state. A new board screen always starts with both on.
        isSaveEnabled = false
        isChecked = true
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
        text = textOn
        fun render(on: Boolean) {
            val state = if (on) "开" else "关"
            contentDescription = "$label，雷达检测，$state"
            setTextColor(if (on) HudStyle.ACCENT else HudStyle.TXT)
            background = GradientDrawable().apply {
                setColor(if (on) Color.parseColor("#063640") else Color.parseColor("#101E2B"))
                setStroke(if (on) 2 else 1, if (on) HudStyle.ACCENT else HudStyle.GRID_MAJOR)
                cornerRadius = 12f
            }
        }
        setOnCheckedChangeListener { _, on ->
            render(on)
            publishPreview()
        }
        render(true)
    }
}
