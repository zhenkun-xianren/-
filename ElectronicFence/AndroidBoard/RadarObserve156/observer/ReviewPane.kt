package com.sr71.observer

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.SystemClock
import android.widget.FrameLayout
import android.widget.Toast
import com.sr71.radar.BoardObservation
import kotlin.concurrent.thread

/** Comparison and annotations are local. The phone and the main display always use live samples. */
internal class ReviewPane(private val owner: Activity, private val source: BoardObservation,
                          private val onHoldChanged: () -> Unit,
                          val alert: () -> Pair<CharSequence,Int>): FrameLayout(owner) {
    private val monitor = Monitor(this)
    private var scenario: Engine? = null
    private var step = 0
    private var saving: Clip? = null
    private val sample = object : Runnable {
        override fun run() {
            if (visibility != VISIBLE) return
            val now = SystemClock.elapsedRealtime()
            val demo = scenario
            val shot = if (demo == null) source.snapshot(now) else {
                demo.demo(step++, now)
                demo.shot(now)
            }
            monitor.update(shot)
            postDelayed(this, 100)
        }
    }
    init {
        visibility = GONE
        tag = "debug-review"
        isClickable = true
        addView(monitor, LayoutParams(-1,-1))
    }
    fun open(direction: Int) {
        visibility = VISIBLE
        switch(false, direction)
    }
    private fun switch(demo: Boolean, direction: Int) {
        removeCallbacks(sample)
        scenario = if (demo) Engine("demo") else null
        step = 0
        monitor.resumeLive()
        monitor.clearLive(direction)
        monitor.hold = source.hold
        sample.run()
    }
    fun changeHold(seconds: Int) {
        if (scenario == null && !monitor.inReview && source.hold != seconds) {
            source.hold = seconds
            onHoldChanged()
        }
    }
    private fun afterConfirm(action: () -> Unit) {
        if (!monitor.unsaved) { action(); return }
        AlertDialog.Builder(owner).setTitle("有未导出的标注").setMessage("继续会丢弃未导出的标注。")
            .setNegativeButton("取消", null).setPositiveButton("丢弃并继续") { _,_ -> action() }.show()
    }
    fun sourceMenu() {
        AlertDialog.Builder(owner).setTitle("仅切换对比页，主屏和手机保持实测")
            .setItems(arrayOf("实测 · 共用当前四路雷达", "模拟演示 · 不参与联动")) { _, i ->
                afterConfirm { switch(i == 1, 1) }
            }.show()
    }
    fun leaveClip() = afterConfirm {
        monitor.resumeLive()
        monitor.hold = source.hold
    }
    fun close() = afterConfirm {
        stop()
        scenario = null
        monitor.resumeLive()
        monitor.clearLive(1)
        visibility = GONE
    }
    fun back() { if (monitor.inReview) leaveClip() else close() }
    fun stop() { removeCallbacks(sample) }
    private fun notice(message: String) = Toast.makeText(owner, message, Toast.LENGTH_SHORT).show()

    fun export(clip: Clip) {
        if (clip.frames.isEmpty() || saving != null) return
        val doc = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/csv"
            putExtra(Intent.EXTRA_TITLE, "SR71-"+clip.frames.first().source+"-"+System.currentTimeMillis()+".csv")
        }
        saving = clip
        try { owner.startActivityForResult(doc, 7141) }
        catch (_: android.content.ActivityNotFoundException) {
            saving = null
            notice("系统没有可用的文件保存器")
        }
    }
    fun result(code: Int, data: Intent?) {
        val clip = saving ?: return
        saving = null
        val uri = data?.data ?: return
        if (code != Activity.RESULT_OK) return
        thread(isDaemon=true, name="ExportClip") {
            val ok = runCatching {
                requireNotNull(owner.contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use { clip.write(it) }
            }.isSuccess
            owner.runOnUiThread {
                if (owner.isDestroyed) return@runOnUiThread
                if (ok) monitor.saved(clip)
                notice(if (ok) "已导出 "+clip.frames.size+" 帧，"+clip.marks.size+" 条标注" else "导出失败，请检查保存位置")
            }
        }
    }
}
