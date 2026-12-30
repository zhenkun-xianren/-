package com.sr71.radar.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** The dialog is attached to the board window. A tap outside never acknowledges a brake. */
internal class BrakeConfirmation(context: Context, confirm: (Int) -> Unit) : FrameLayout(context) {
    private var currentId: Int? = null
    private val heading = TextView(context).apply {
        setTextColor(HudStyle.AMBER)
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 23f)
        typeface = Typeface.DEFAULT_BOLD
    }
    private val message = TextView(context).apply {
        setTextColor(HudStyle.TXT)
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 18f)
        setLineSpacing(4f, 1.1f)
        setPadding(0, 14, 0, 22)
    }

    init {
        tag = "confirm-layer"
        visibility = View.GONE
        isClickable = true
        setBackgroundColor(Color.argb(155, 2, 9, 16))
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 24, 28, 24)
            background = GradientDrawable().apply {
                cornerRadius = 18f
                setColor(Color.parseColor("#0B1F30"))
                setStroke(2, HudStyle.AMBER)
            }
        }
        box.addView(heading)
        box.addView(message)
        box.addView(Button(context).apply {
            tag = "confirm-brake"
            text = "确认"
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(HudStyle.BG)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 20f)
            background = GradientDrawable().apply {
                cornerRadius = 12f
                setColor(HudStyle.AMBER)
            }
            setOnClickListener { currentId?.let(confirm) }
        }, LinearLayout.LayoutParams(MATCH_PARENT, 58))
        addView(box, LayoutParams(510, WRAP_CONTENT, Gravity.CENTER))
    }

    fun showFor(id: Int?, name: String, others: String) {
        currentId = id
        if (id == null) {
            visibility = View.GONE
            return
        }
        heading.text = "$name · 等待人工确认"
        val rest = if (others.isBlank()) "其他方向仍按实时检测结果判断。"
            else "$others 仍有制动请求。"
        val text = "已手动关闭二级目标对应的检测。\n确认仅解除$name 的人工保持。$rest"
        if (message.text.toString() != text) message.text = text
        visibility = View.VISIBLE
    }
}
