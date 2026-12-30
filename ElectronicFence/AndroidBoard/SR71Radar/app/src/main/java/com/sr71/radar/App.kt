package com.sr71.radar

import com.sr71.radar.config.AppConfig
import com.sr71.radar.service.WatchdogService

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 崩溃自愈（P0）：
 * 1. Java 层未捕获异常 → 落盘崩溃信息 → 1 秒后自动重启 MainActivity → 结束进程。
 * 2. 启动独立进程看门狗 WatchdogService：即使本进程被 native 崩溃（SIGBUS 类）整体杀死，
 *    看门狗进程不受影响，检测到心跳丢失后自动把应用拉回前台。
 *
 */
class App : Application() {

    companion object {
        private val crashTimeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

        /** 崩溃日志（与录像/报警同级目录，U 盘导出时可一并带走） */
        fun crashDir(ctx: Context): File = File(ctx.filesDir, "crashes").apply { mkdirs() }
    }

    override fun onCreate() {
        super.onCreate()
        AppConfig.load(this)
        if (!AppConfig.configured) return
        installCrashGuard()
        // :wd 也会执行 Application 初始化，只有主进程从这里请求启动守护服务。
        if (isCurrentProcessMain()) {
            WatchdogService.ensureRunning(this)
        }
    }

    private fun isCurrentProcessMain(): Boolean {
        val currentName = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                Application.getProcessName()
            } else {
                val pid = Process.myPid()
                val manager = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                manager?.runningAppProcesses?.firstOrNull { it.pid == pid }?.processName
            }
        } catch (_: RuntimeException) {
            null
        }
        if (currentName.isNullOrBlank()) {
            Log.w("SR71WD", "无法识别当前进程 (pid=${Process.myPid()})，跳过 App 的看门狗启动请求")
            return false
        }
        return currentName == applicationInfo.processName
    }

    private fun installCrashGuard() {
        val default = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, err ->
            try {
                val dir = crashDir(this)
                val f = File(dir, "crash_java_${System.currentTimeMillis()}.txt")
                f.writeText(
                    "time: ${crashTimeFmt.format(Date())}\n" +
                    "thread: ${thread.name} (tid=${thread.id})\n" +
                    "exception: ${err.javaClass.name}: ${err.message}\n\n" +
                    err.stackTraceToString()
                )
            } catch (_: Throwable) { }
            try {
                // 1 秒后由 AlarmManager 重新拉起 MainActivity（比直接 startActivity 可靠，
                // 进程即将死亡，直接起 Activity 可能被系统打断）
                val pi = PendingIntent.getActivity(
                    this, 0,
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or
                        PendingIntent.FLAG_IMMUTABLE)
                val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                                             System.currentTimeMillis() + 1000, pi)
            } catch (_: Throwable) { }
            // 交给系统默认 handler（写 tombstone / 弹崩溃框）后结束进程
            default?.uncaughtException(thread, err)
                ?: Runtime.getRuntime().exit(1)
        }
    }
}
