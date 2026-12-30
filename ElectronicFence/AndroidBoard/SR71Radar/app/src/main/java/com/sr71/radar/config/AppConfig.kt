package com.sr71.radar.config

import android.content.Context
import java.io.File
import org.json.JSONObject

/** 公开源码不包含现场参数。配置从应用私有目录读取，不随 APK 分发。 */
object AppConfig {
    @Volatile var configured = false; private set
    var camFront = ""; private set
    var camRear = ""; private set
    var adminPw = ""; private set
    var canIface = ""; private set
    var canBitrate = 0; private set
    var ppiEnable = false; private set
    var ppiDev = ""; private set
    var ppiAddr = -1; private set
    var ppiMasterAddr = -1; private set
    var modbusEnable = false; private set
    var modbusDev = ""; private set
    var modbusBaud = 9600; private set
    var modbusAddr = -1; private set
    var boardEnable = false; private set
    var boardDev = ""; private set
    var boardAddr = -1; private set
    var boardPollMs = 100L; private set
    var relayBrake = 0; private set
    var relayAlarm = 0; private set
    var relayWarn = 0; private set

    fun load(ctx: Context) {
        configured = false
        try {
            val j = JSONObject(File(ctx.filesDir, "config.json").readText())
            fun port(key: String) = j.getString(key).also {
                require(it.matches(Regex("/dev/[a-zA-Z0-9_.-]+")))
            }
            fun addr(key: String, range: IntRange) = j.getInt(key).also { require(it in range) }
            adminPw = (j.get("admin_pw") as String).also { require(it.isNotBlank()) }
            camFront = j.optString("cam_front")
            camRear = j.optString("cam_rear")
            canIface = j.optString("can_iface")
            if (canIface.isNotEmpty()) {
                require(canIface.matches(Regex("[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,14}")))
                canBitrate = addr("can_bitrate", 1..Int.MAX_VALUE)
            }
            ppiEnable = j.optBoolean("ppi_enable", false)
            if (ppiEnable) {
                ppiDev = port("ppi_dev")
                ppiAddr = addr("ppi_addr", 0..126)
                ppiMasterAddr = addr("ppi_master_addr", 0..126)
            }
            modbusEnable = j.optBoolean("modbus_enable", false)
            if (modbusEnable) {
                modbusDev = port("modbus_dev")
                modbusAddr = addr("modbus_addr", 1..247)
            }
            boardEnable = j.optBoolean("board_enable", false)
            if (boardEnable) {
                boardDev = port("board_dev")
                boardAddr = addr("board_addr", 1..247)
                modbusBaud = j.optInt("modbus_baud", 9600).also { require(it > 0) }
                boardPollMs = j.optLong("board_poll_ms", 100L).also { require(it in 50L..2000L) }
                relayBrake = addr("relay_brake", 0..4)
                relayAlarm = addr("relay_alarm", 0..4)
                relayWarn = addr("relay_warn", 0..4)
            }
            configured = true
        } catch (_: Exception) {
            // 不记录配置内容，也不在校验失败时启动设备。
            configured = false
        }
    }
}
