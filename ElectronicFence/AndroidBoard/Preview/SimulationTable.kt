package com.sr71.radar.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/** Standalone UI demo only. Both kinds of target are present on every simulated input. */
internal class SimulationTable(context: Context, private val names: Map<Int,String>) : LinearLayout(context) {
    private val headers = mutableMapOf<Int,TextView>()
    private val persons = mutableMapOf<Int,TextView>()
    private val items = mutableMapOf<Int,TextView>()
    private val muted = Color.parseColor("#91A9BF")
    private val alert = Color.parseColor("#FFBE5F")
    private val line = Color.parseColor("#243B50")

    private fun row(h: Int) = LinearLayout(context).also {
        it.gravity = Gravity.CENTER_VERTICAL
        addView(it, LayoutParams(LayoutParams.MATCH_PARENT,h))
    }
    private fun LinearLayout.cell(value: String, size: Int, tint: Int, width: Int = 0, left: Boolean = false) =
        TextView(context).also {
            it.text = value
            it.gravity = if (left) Gravity.CENTER_VERTICAL or Gravity.START else Gravity.CENTER
            it.setTextColor(tint)
            it.setTextSize(TypedValue.COMPLEX_UNIT_PX,size.toFloat())
            it.typeface = Typeface.DEFAULT_BOLD
            addView(it, LayoutParams(width,LayoutParams.MATCH_PARENT,if(width==0) 1f else 0f))
        }
    init {
        orientation = VERTICAL
        setPadding(22,11,22,11)
        background = GradientDrawable().apply {
            cornerRadius = 16f
            setColor(Color.parseColor("#FA081522"))
            setStroke(1,Color.parseColor("#45637D"))
        }
        val title = row(36)
        title.cell("模拟报警",19,HudStyle.ACCENT,125,true)
        title.cell("四路均模拟有人和静止物品",14,muted).gravity = Gravity.END or Gravity.CENTER_VERTICAL
        val header = row(37)
        header.cell("目标",14,muted,110,true)
        names.forEach { (id,name) -> headers[id] = header.cell(name,15,HudStyle.TXT) }
        for ((label,cells) in listOf("人" to persons, "静止物品" to items)) {
            row(1).setBackgroundColor(line)
            val r = row(40)
            r.cell(label,16,HudStyle.TXT,110,true)
            names.forEach { (id,name) -> cells[id] = r.cell("",15,muted).apply { tag = "$name-$label" } }
        }
    }
    fun render(preview: DetectionPreview) {
        names.forEach { (id,name) ->
            val enabled = id in preview.enabledRadarIds
            headers.getValue(id).apply {
                text = if (enabled) name else "$name 关"
                setTextColor(if (enabled) HudStyle.NEON else muted)
            }
            fun update(cell: TextView, alarm: Boolean) {
                cell.text = if (alarm) "报警" else "不报警"
                cell.setTextColor(if (alarm) alert else muted)
                cell.contentDescription = cell.tag.toString() + " 模拟" + cell.text
            }
            update(persons.getValue(id), preview.personAlarm(id, present = true))
            update(items.getValue(id), preview.stationaryAlarm(id, present = true))
        }
    }
}
