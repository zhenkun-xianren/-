package com.sr71.radar

import kotlin.math.*

/** SR71 的手机端只读取目标帧。 */
object Sr71Protocol {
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
