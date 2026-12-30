package com.sr71.radar.data

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * U 盘检测与自动导出：轮询 /proc/mounts 发现 /mnt/media_rw/<uuid> 挂载后，
 * 用 root 把录像和报警记录拷到 U盘/机车视频导出/<时间戳>/ 下。
 * 同一挂载只导一次；U 盘上的 .sr71_last_export 记录上次导出时间，增量拷贝。
 * 状态回调都在主线程。
 */
class UsbExporter(
    private val runRoot: (String) -> Boolean,
    private val sources: List<Pair<File, String>>,   // (目录, 导出名前缀)
    private val onLog: (String) -> Unit,
    private val onState: (State, progress: Int, total: Int, msg: String) -> Unit,
) {
    enum class State { INSERTED, COPYING, DONE, FAIL, REMOVED }

    @Volatile private var running = false
    private var thread: Thread? = null
    private var exportingFor: String? = null      // 已导出过的挂载点

    fun start() {
        if (thread?.isAlive == true) return
        running = true
        thread = Thread { loop() }.also { it.isDaemon = true; it.start() }
    }

    fun stop() { running = false }

    private fun findUsbMount(): String? {
        return try {
            File("/proc/mounts").readLines().firstNotNullOfOrNull { line ->
                val p = line.split(" ")
                if (p.size >= 3 && p[1].startsWith("/mnt/media_rw/") &&
                    p[2] in listOf("vfat", "exfat", "ntfs", "sdfat", "fuseblk")) p[1]
                else null
            }
        } catch (_: Exception) { null }
    }

    private fun loop() {
        while (running) {
            try {
                val mount = findUsbMount()
                if (mount == null) {
                    if (exportingFor != null) {
                        exportingFor = null
                        onState(State.REMOVED, 0, 0, "")
                    }
                } else if (exportingFor != mount) {
                    exportingFor = mount
                    export(mount)
                }
                Thread.sleep(2000)
            } catch (_: Exception) { }
        }
    }

    private fun export(mount: String) {
        onLog("· 检测到 U 盘（$mount），准备导出")
        onState(State.INSERTED, 0, 0, "检测到 U 盘，准备导出录像与报警记录…")
        Thread.sleep(3000)

        // 收集待拷文件（跳过 3 秒内还在写的活动录像段；标记文件走 root 读写）
        val now = System.currentTimeMillis()
        val markerPath = "$mount/.sr71_last_export"
        val lastExport = try {
            val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "cat '$markerPath'"))
            p.inputStream.bufferedReader().readText().trim().toLong()
        } catch (_: Exception) { 0L }
        val files = mutableListOf<Pair<File, String>>()
        for ((dir, prefix) in sources) {
            dir.listFiles()?.filter {
                it.isFile && (it.extension == "mp4" || it.extension == "csv") &&
                it.lastModified() > lastExport && now - it.lastModified() > 3000
            }?.forEach { files.add(it to prefix) }
        }

        if (files.isEmpty()) {
            onLog("· U 盘已插入，无新文件需要导出")
            onState(State.DONE, 0, 0, "U 盘已插入，没有新的录像/报警记录")
            runRoot("echo $now > '$markerPath'")
            return
        }

        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val target = "$mount/机车视频导出/$ts"
        if (!runRoot("mkdir -p '$target'")) {
            onLog("× U 盘目录创建失败：$target")
            onState(State.FAIL, 0, 0, "U 盘目录创建失败，请检查 U 盘后重试")
            return
        }

        var ok = true
        files.forEachIndexed { i, (f, prefix) ->
            onState(State.COPYING, i + 1, files.size,
                "正在导出 ${i + 1}/${files.size}：${f.name}")
            if (!runRoot("cp '${f.absolutePath}' '$target/${prefix}_${f.name}'")) {
                ok = false
                onLog("× 拷贝失败：${f.name}")
            }
        }
        runRoot("sync")

        if (ok) {
            runRoot("echo $now > '$markerPath'")
            onLog("√ U 盘导出完成：${files.size} 个文件 → 机车视频导出/$ts")
            onState(State.DONE, files.size, files.size,
                "导出完成：${files.size} 个文件已存入 U盘/机车视频导出/$ts，可以拔出 U 盘")
        } else {
            onLog("× U 盘导出部分失败")
            onState(State.FAIL, 0, files.size, "导出失败，请检查 U 盘后重试")
        }
    }
}
