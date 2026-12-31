package com.sr71.radar

import android.app.Activity
import android.app.Dialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

internal object ExitControls {
    private fun plate(fill: String, edge: String, radius: Float) = GradientDrawable().apply {
        setColor(Color.parseColor(fill))
        setStroke(1, Color.parseColor(edge))
        cornerRadius = radius
    }

    fun addTo(row: LinearLayout, click: () -> Unit) {
        val exit = Button(row.context).apply {
            text = "退出"
            contentDescription = "退出雷达系统"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, 0)
            minWidth = 0
            minHeight = 0
            setTextColor(Color.parseColor("#FFB9A7"))
            background = plate("#321D21", "#BC6459", 16f)
            setOnClickListener { click() }
        }
        row.addView(exit, LinearLayout.LayoutParams(84, 46).apply { leftMargin = 10 })
    }

    fun ask(activity: Activity, configured: String, verified: () -> Boolean): Dialog {
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 24, 28, 24)
            background = plate("#0B1927", "#345066", 18f)
        }
        fun label(value: String, size: Float, color: String) = TextView(activity).apply {
            text = value
            textSize = size
            setTextColor(Color.parseColor(color))
            layout.addView(this)
        }
        label("退出雷达系统", 21f, "#F1F7FF").typeface = Typeface.DEFAULT_BOLD
        label("请先停稳车辆。退出后将停止雷达监测和本机报警。", 15f, "#FFBEA7")
            .setPadding(0, 12, 0, 18)
        val field = EditText(activity).apply {
            hint = "请输入退出密码"
            tag = "exit-password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setSingleLine()
            isSaveEnabled = false
            if (android.os.Build.VERSION.SDK_INT >= 26) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            textSize = 17f
            setPadding(16, 0, 16, 0)
            background = plate("#06111B", "#3D697E", 10f)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#90A8BB"))
        }
        layout.addView(field, LinearLayout.LayoutParams(-1, 54))
        val error = label("", 14f, "#FFA08D")
        error.setPadding(0, 6, 0, 10)
        error.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        val actions = LinearLayout(activity)
        layout.addView(actions, LinearLayout.LayoutParams(-1, 50))
        fun button(value: String, danger: Boolean) = Button(activity).apply {
            text = value
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = if (danger) plate("#AD3A2B", "#DE6953", 11f) else plate("#1A3043", "#3E596D", 11f)
            actions.addView(this, LinearLayout.LayoutParams(0, -1, 1f).apply { if (danger) leftMargin=14 })
        }
        button("取消", false).setOnClickListener { dialog.cancel() }
        val confirm = button("确认退出", true)
        confirm.setOnClickListener {
            if (!dialog.isShowing || !confirm.isEnabled) return@setOnClickListener
            val accepted = ExitPolicy.accepts(field.text, configured)
            field.text.clear()
            if (!accepted) {
                error.text = "密码错误，请重新输入。"
                field.requestFocus()
                return@setOnClickListener
            }
            confirm.isEnabled = false
            if (verified()) dialog.dismiss() else {
                error.text = "无法安全返回系统桌面，已取消退出。"
                confirm.isEnabled = true
            }
        }
        dialog.setContentView(layout)
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnDismissListener { field.text.clear() }
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setGravity(Gravity.CENTER)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.show()
        dialog.window?.setLayout(minOf(activity.resources.displayMetrics.widthPixels-48, 490), -2)
        return dialog
    }

    // The radar itself may be the configured HOME. Start a distinct system launcher explicitly.
    @Suppress("DEPRECATION")
    fun desktop(activity: Activity): Intent? {
        val pm = activity.packageManager
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val available = pm.queryIntentActivities(home, PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo }
            .filter { it.enabled && it.exported && it.packageName != activity.packageName &&
                it.packageName != "com.android.settings" && it.packageName != "android" &&
                (it.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 }
        val preferred = pm.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
        val target = available.firstOrNull { it.packageName == preferred?.packageName && it.name == preferred.name }
            ?: available.firstOrNull { it.packageName == "com.android.launcher3" }
            ?: available.singleOrNull() ?: return null
        return Intent(Intent.ACTION_MAIN)
            .setComponent(ComponentName(target.packageName, target.name))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
