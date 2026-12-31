package com.sr71.radar

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast

/** Open Settings only. The OS owns wireless debugging, authorization, and the pairing dialog. */
internal object DownloadSettings {
    enum class Page { WIRELESS, DEVELOPER, SETTINGS, UNAVAILABLE }

    fun open(context:Context) {
        val page=launch(Build.VERSION.SDK_INT) { context.startActivity(it) }
        val guidance=when (page) {
            Page.WIRELESS -> "点「使用配对码配对设备」，把 6 位配对码输入电脑下载助手"
            Page.DEVELOPER -> "点「无线调试」文字，再点「使用配对码配对设备」"
            Page.SETTINGS -> "请进入「开发者选项」中的「无线调试」，使用配对码配对设备"
            Page.UNAVAILABLE -> "无法打开无线调试设置，请检查系统支持或使用 USB 数据线"
        }
        Toast.makeText(context,guidance,Toast.LENGTH_LONG).show()
    }

    internal fun launch(api:Int, start:(Intent)->Unit):Page {
        fun tryOpen(intent:Intent):Boolean = try {
            start(intent)
            true
        } catch (_:ActivityNotFoundException) {
            false
        } catch (_:SecurityException) {
            false
        } catch (_:IllegalArgumentException) {
            false
        }
        if (api<Build.VERSION_CODES.R) return Page.UNAVAILABLE
        // Optional vendor shortcuts are confined to the Settings package. No private fragment launch.
        val pkg="com.android.settings"
        val direct=Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS").setPackage(pkg)
        if(tryOpen(direct)) return Page.WIRELESS
        val wireless=Intent().setClassName(pkg,pkg+".Settings\$WirelessDebuggingActivity")
        if(tryOpen(wireless)) return Page.WIRELESS
        // Standard Android developer options. ROMs that understand this key can scroll to the row.
        val key=":settings:fragment_args_key"
        val item="toggle_adb_wireless"
        val developer=Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .putExtra(key,item)
            .putExtra(":settings:show_fragment_args",Bundle().apply {putString(key,item)})
        if(tryOpen(developer)) return Page.DEVELOPER
        if(tryOpen(Intent(Settings.ACTION_SETTINGS))) return Page.SETTINGS
        return Page.UNAVAILABLE
    }
}
