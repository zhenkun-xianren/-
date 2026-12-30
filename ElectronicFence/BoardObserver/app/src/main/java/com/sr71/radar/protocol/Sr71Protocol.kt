package com.sr71.radar.protocol
import kotlin.math.*

// 仅保留目标列表和目标帧解析，插入信号用于离线模拟。
object Sr71Protocol {
    const val MSG_OBJ_STATUS = 0x60A
    const val MSG_OBJ_GENERAL = 0x60B
    fun msgId(base: Int, sensorId: Int): Int = base + sensorId * 0x10

    // ---------------- Motorola 位提取/写入 ----------------

    /** 从 8 字节报文中按 Motorola 格式提取无符号值 */
    @JvmStatic
    fun extractSignal(data: ByteArray, start: Int, length: Int): Long {
        var value = 0L
        var byte = start / 8
        var bit = start % 8
        for (i in 0 until length) {
            // 注：跨字节 byte-- 可能到 -1，与 Python 版负索引回绕行为保持一致
            val b = Math.floorMod(byte, data.size)
            if (data[b].toInt() and (1 shl bit) != 0) {
                value = value or (1L shl i)
            }
            bit++
            if (bit == 8) {
                bit = 0
                byte--
            }
        }
        return value
    }

    /** 把无符号值按 Motorola 格式写入 8 字节缓冲区 */
    @JvmStatic
    fun insertSignal(buf: ByteArray, start: Int, length: Int, value: Long) {
        var byte = start / 8
        var bit = start % 8
        for (i in 0 until length) {
            val b = Math.floorMod(byte, buf.size)   // 与 extractSignal 同样的回绕
            if (value and (1L shl i) != 0L) {
                buf[b] = (buf[b].toInt() or (1 shl bit)).toByte()
            } else {
                buf[b] = (buf[b].toInt() and (1 shl bit).inv()).toByte()
            }
            bit++
            if (bit == 8) {
                bit = 0
                byte--
            }
        }
    }

    // ---------------- 数据结构 ----------------
    data class RadarTarget(
        val objId: Int,        // 目标 ID
        val distLong: Double,  // 纵向距离 m
        val distLat: Double,   // 横向距离 m
        val vrelLong: Double,  // 纵向速度 m/s（靠近为负）
        val vrelLat: Double,   // 横向速度 m/s
        val dynProp: Int,      // 0静止 1靠近 2远离 3横穿
        val rcs: Double,       // dB㎡
        val range: Double,     // 径向距离 m
        val angle: Double,     // 角度°
        val speed: Double,     // 径向速度 m/s
    )

    data class ObjStatus(
        val numObjects: Int,
        val measCount: Int,
        val ifVersion: Int,
    )
    fun parseObjStatus(data: ByteArray): ObjStatus = ObjStatus(
        numObjects = extractSignal(data, 0, 8).toInt(),
        measCount = extractSignal(data, 16, 16).toInt(),
        ifVersion = extractSignal(data, 28, 4).toInt(),
    )

    /**
     * 0x60B 目标数据帧。
     * 已用协议文档 8.4 节示例验证：
     * 02 9D 34 1D 47 A0 00 80 → DistLong=3.0m, DistLat=2.9m,
     * VrelLong=-56.5m/s, VrelLat=0.0m/s, DynProp=0
     */
    fun parseObjGeneral(data: ByteArray): RadarTarget {
        val distLong = extractSignal(data, 19, 13) * 0.1 - 500
        val distLat = extractSignal(data, 24, 11) * 0.1 - 102.4
        val vrelLong = extractSignal(data, 46, 10) * 0.25 - 128
        val vrelLat = extractSignal(data, 53, 9) * 0.25 - 64
        val dynProp = extractSignal(data, 48, 3).toInt()
        val rcs = extractSignal(data, 56, 8) * 0.5 - 64

        val range = sqrt(distLong * distLong + distLat * distLat)
        val angle = if (distLong != 0.0)
            Math.toDegrees(atan2(distLat, distLong)) else 0.0
        val rad = Math.toRadians(angle)
        val speed = vrelLong * cos(rad) + vrelLat * sin(rad)

        return RadarTarget(
            objId = data[0].toInt() and 0xFF,
            distLong = distLong, distLat = distLat,
            vrelLong = vrelLong, vrelLat = vrelLat,
            dynProp = dynProp, rcs = rcs,
            range = range, angle = angle, speed = speed,
        )
    }
}
