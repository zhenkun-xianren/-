package com.sr71.radar.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import com.sr71.radar.control.RadarCycles
import com.sr71.radar.control.RadarFixture
import java.util.Locale

/** Rebuilds complete, isolated SR71 cycles on each input change. No sockets. */
internal class DistanceInputs(
    context: Context,
    private val cycles: RadarCycles,
    private val display: () -> Unit
) : LinearLayout(context) {
    private data class Input(var dm: Int = 0, var person: Boolean = true)
    private val inputs = mutableMapOf<Int, Input>()
    private var sequence = 0
    private var channel = 1
    private var name = "前"
    private var selection = DetectionPreview(emptySet(), false, false)
    private val options = mutableMapOf<Int, Button>()
    private val kind: Button

    init {
        gravity = Gravity.CENTER_VERTICAL
        kind = control("kind", 134) {
            val item = inputs.getValue(channel)
            item.person = !item.person
        }
        for (value in listOf(0, 51, 50, 31, 30, 20, -1)) {
            options[value] = control(value.toString(), 78) { inputs.getValue(channel).dm = value }.apply {
                text = when (value) {
                    0 -> "无目标"
                    -1 -> "断流"
                    else -> "%.1f m".format(Locale.US, value / 10.0)
                }
            }
        }
    }

    private fun control(key: String, width: Int, click: () -> Unit): Button {
        val button = Button(context).apply {
            tag = "distance-$key"
            isSingleLine = true
            isAllCaps = false
            stateListAnimator = null
            setPadding(0, 0, 0, 0)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f)
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { click(); refresh() }
        }
        addView(button, LayoutParams(width, 44).apply { leftMargin = 6 })
        return button
    }

    fun sync(id: Int, direction: String, state: DetectionPreview) {
        selection = state
        channel = id
        name = direction.take(1)
        inputs.keys.retainAll(state.enabledRadarIds)
        state.enabledRadarIds.forEach { inputs.getOrPut(it) { Input() } }
        refresh()
    }

    private fun refresh() {
        val current = inputs[channel]
        kind.text = when {
            current == null -> "$name · 已关闭"
            current.person -> "$name · 疑似人 ⇄"
            else -> "$name · 静止物 ⇄"
        }
        fun style(button: Button, selected: Boolean) {
            button.isEnabled = current != null
            val ink = when {
                current == null -> HudStyle.TXT_DIM
                selected -> HudStyle.ACCENT
                else -> HudStyle.TXT
            }
            button.setTextColor(ink)
            button.background = GradientDrawable().apply {
                cornerRadius = 12f
                setColor(Color.parseColor(if (selected) "#063640" else "#101E2B"))
                setStroke(if (selected) 2 else 1, if (selected) ink else HudStyle.GRID_MAJOR)
            }
        }
        style(kind, current != null)
        options.forEach { (dm, button) -> style(button, current?.dm == dm) }
        // Independent scenarios cannot create a false speed from previous slider positions.
        cycles.reset()
        cycles.select(selection.enabledRadarIds)
        val now = SystemClock.elapsedRealtime()
        sequence = (sequence + 1) and 0xffff
        for ((id, shot) in inputs) {
            if (shot.dm < 0) continue
            if (shot.dm == 0) RadarFixture.feed(cycles, id, now, sequence)
            else RadarFixture.feed(cycles, id, now, sequence, RadarFixture.point(shot.dm, shot.person))
        }
        display()
    }
}
