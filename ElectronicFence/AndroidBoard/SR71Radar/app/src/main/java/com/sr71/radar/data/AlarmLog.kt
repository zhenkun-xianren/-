package com.sr71.radar.data

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 报警记录：按天一个 CSV，等级变化沿触发（开始/升级/降级/解除）。
 */
class AlarmLog(dir: File) {
    private val dir = dir.apply { mkdirs() }
    private val tf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    private val ff = SimpleDateFormat("yyyyMMdd", Locale.US)

    companion object {
        fun levelName(level: Int) = when (level) {
            1 -> "一级提醒 · 仅报警"
            2 -> "二级提醒 · 报警和制动请求"
            -1 -> "未监测或数据不全"
            else -> "无"
        }

        fun eventName(old: Int, new: Int): String = when {
            new < 0 -> "监测中断"
            old < 0 -> "监测开始"
            old == 0 && new > 0 -> "报警开始"
            new == 0 -> "报警解除"
            new > old -> "报警升级"
            else -> "报警降级"
        }
    }

    @Synchronized
    fun fault(source: String, reason: String, active: Boolean) {
        val now = Date()
        val event = if (active) "故障" else "恢复"
        val file = File(dir, "faults_${ff.format(now)}.csv")
        if (!file.exists()) file.writeText("时间,事件,设备,原因\n", Charsets.UTF_8)
        file.appendText("${tf.format(now)},$event,$source,$reason\n", Charsets.UTF_8)
    }

    @Synchronized
    fun onLevelChange(old: Int, new: Int, detail: String) {
        if (old == new) return
        try {
            val f = File(dir, "alarms_${ff.format(Date())}.csv")
            if (!f.exists()) f.writeText("时间,事件,等级,详情\n", Charsets.UTF_8)
            val d = detail.replace("\"", "'").replace("\n", " ")
            f.appendText("${tf.format(Date())},${eventName(old, new)}," +
                         "${levelName(new)},\"$d\"\n", Charsets.UTF_8)
        } catch (_: Exception) {}
    }
}
