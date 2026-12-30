package com.sr71.radar.service

import com.sr71.radar.config.AppConfig
import com.sr71.radar.MainActivity

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import java.io.File

/**
 * 看门狗服务（独立进程 :wd，P0）：
 * - 监控主进程 com.sr71.radar 是否存活 + UI 心跳文件是否新鲜；
 * - 主进程被 native 崩溃杀死 / 卡死 → 自动把 MainActivity 拉回前台；
 * - START_STICKY：被系统杀掉后由系统尽量重启。
 *
 * 心跳机制：主进程 MainActivity.tick() 每秒写 files/heartbeat.txt（mtime）。
 * 文件比 Binder/静态变量可靠——跨进程可读，native 崩溃后 mtime 自然停止更新。
 */
class WatchdogService : Service() {

    companion object {
        private const val TAG = "SR71WD"
        private const val CHECK_MS = 5000L          // 巡检周期
        private const val STALE_MS = 30_000L        // 心跳超过 30s 视为卡死
        private const val RELAUNCH_GAP_MS = 20_000L // 两次拉起最小间隔（防抖动）
        private const val CHANNEL_ID = "sr71_watchdog"
        const val HEARTBEAT_FILE = "heartbeat.txt"
        private const val MANUAL_EXIT_FILE = "manual_exit.flag"

        private fun manualExitFile(ctx: Context) = File(ctx.filesDir, MANUAL_EXIT_FILE)

        /** 密码验证通过后调用；独立进程据此区分“授权退出”和“异常死亡”。 */
        @JvmStatic
        fun authorizeManualExit(ctx: Context) {
            try {
                manualExitFile(ctx).writeText("${System.currentTimeMillis()}\n")
            } catch (e: Exception) {
                android.util.Log.e(TAG, "authorizeManualExit: ${e.message}")
            }
        }

        /** 仅开机广播或用户主动进入主界面时清除，崩溃自愈路径不得调用。 */
        @JvmStatic
        fun clearManualExit(ctx: Context) {
            try {
                manualExitFile(ctx).delete()
            } catch (_: Exception) { }
        }

        @JvmStatic
        fun isManualExit(ctx: Context): Boolean = manualExitFile(ctx).exists()

        /** 幂等启动（Application.onCreate / BootReceiver 都会调） */
        @JvmStatic
        fun ensureRunning(ctx: Context) {
            if (!AppConfig.configured || isManualExit(ctx)) return
            try {
                val i = Intent(ctx, WatchdogService::class.java)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i)
                else ctx.startService(i)
            } catch (e: Exception) {
                android.util.Log.w(TAG, "ensureRunning: ${e.message}")
            }
        }

        /** 主进程写入心跳（MainActivity.tick 每秒调用） */
        @JvmStatic
        fun beat(ctx: Context) {
            try {
                File(ctx.filesDir, HEARTBEAT_FILE).writeText(
                    "${System.currentTimeMillis()}\n")
            } catch (_: Exception) { }
        }
    }

    private var lastRelaunch = 0L
    @Volatile private var running = false
    private var thread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, buildNotification())
        if (isManualExit(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!running) {
            running = true
            thread = Thread {
                android.os.Process.setThreadPriority(
                    android.os.Process.THREAD_PRIORITY_BACKGROUND)
                while (running) {
                    try {
                        checkOnce()
                    } catch (e: Exception) {
                        android.util.Log.w(TAG, "check: ${e.message}")
                    }
                    SystemClock.sleep(CHECK_MS)
                }
            }.also { it.isDaemon = true; it.start() }
        }
        return START_STICKY
    }

    private fun checkOnce() {
        // 授权退出后主进程本来就会消失，绝不能按异常死亡重新拉起。
        if (isManualExit(this)) return
        val now = System.currentTimeMillis()
        val mainAlive = isMainProcessAlive()
        val hbFile = File(filesDir, HEARTBEAT_FILE)
        val hbFresh = hbFile.exists() && now - hbFile.lastModified() < STALE_MS
        if (mainAlive && hbFresh) return
        if (now - lastRelaunch < RELAUNCH_GAP_MS) return
        val reason = when {
            !mainAlive -> "主进程不存在（已崩溃/被强杀）"
            else -> "心跳超时 ${(now - hbFile.lastModified()) / 1000}s（UI 卡死）"
        }
        lastRelaunch = now
        android.util.Log.w(TAG, "触发自愈拉起：$reason")
        try {
            val i = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                          Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            startActivity(i)
        } catch (e: Exception) {
            android.util.Log.e(TAG, "relaunch: ${e.message}")
        }
    }

    /** 查同包名进程列表里是否还有主进程（:wd 是自己，排除） */
    private fun isMainProcessAlive(): Boolean {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        for (p in am.runningAppProcesses ?: return false) {
            if (p.processName == packageName) return true
        }
        return false
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(
                CHANNEL_ID, "运行守护", NotificationManager.IMPORTANCE_MIN))
        }
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        val b = if (Build.VERSION.SDK_INT >= 26)
            Notification.Builder(this, CHANNEL_ID)
        else Notification.Builder(this)
        return b.setContentTitle("SR71 运行守护中")
            .setContentText("应用异常退出时将自动恢复")
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }
}
