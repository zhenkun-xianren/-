package com.sr71.radar.service

import com.sr71.radar.config.AppConfig

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 开机自启（P0）：BOOT_COMPLETED → 启动看门狗，看门狗检测到主进程不在
 * 会自动把 MainActivity 拉回前台。工业平板断电恢复后无需人工干预。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!AppConfig.configured || intent.action != Intent.ACTION_BOOT_COMPLETED) return
        // 上次人工退出只作用于本次运行；车辆重新上电后仍须自动进入系统。
        WatchdogService.clearManualExit(context)
        WatchdogService.ensureRunning(context)
    }
}
