package com.sr71.radar.protocol

import kotlin.math.*

/**
 * SR71 毫米波雷达 CAN 协议层（协议文档 V1.4）
 * ==========================================
 * 由 Win 调试版 sr71.py 1:1 移植，纯逻辑、零 Android 依赖。
 * Win 端已用真实雷达（ID=1，500K，40ms 周期）验证通过。
 *
 * 约定：
 * - 消息 ID：MsgID = MsgID_0 + SensorID * 0x10
 * - 信号位编号 Motorola（大端）：start bit 为信号 LSB，
 *   bit_n → byte[n/8] 的 bit(n%8)（LSB 计数），更高有效位沿字节内
 *   bit 递增，跨字节跳到前一个字节的 bit0。
 * - 物理值 = 原始值 * res + offset
 */
object Sr71Protocol {

    // 基础消息 ID（SensorID=0）
    const val MSG_RADAR_CFG = 0x200
    const val MSG_RADAR_STATE = 0x201
    const val MSG_REGION_CFG = 0x403
    const val MSG_REGION_STATE = 0x404
    const val MSG_CMD = 0x500
    const val MSG_CMD_READ_ACK = 0x501
    const val MSG_CMD_WRITE_ACK = 0x502
    const val MSG_OBJ_STATUS = 0x60A
    const val MSG_OBJ_GENERAL = 0x60B
    const val MSG_HEARTBEAT = 0x700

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

    data class RadarState(
        val nvmReadOk: Boolean,
        val nvmWriteOk: Boolean,
        val maxDistance: Double,
        val sensorId: Int,
        val outputType: Int,     // 1:Objects 2:Clusters
        val baud: String,
    )

    data class RegionState(
        val maxOutput: Int,
        val regionId: Int,
        val p1Long: Double, val p1Lat: Double,
        val p2Long: Double, val p2Lat: Double,
    )

    /** 0x404 区域状态（布局与 0x403 配置帧不同，已用真实雷达数据验证） */
    fun parseRegionState(data: ByteArray): RegionState = RegionState(
        maxOutput = extractSignal(data, 0, 6).toInt(),
        regionId = extractSignal(data, 6, 3).toInt(),
        p1Long = extractSignal(data, 19, 13) * 0.2 - 500,
        p1Lat = extractSignal(data, 24, 11) * 0.2 - 204.6,
        p2Long = extractSignal(data, 43, 13) * 0.2 - 500,
        p2Lat = extractSignal(data, 48, 11) * 0.2 - 204.6,
    )

    // ---------------- 接收解析 ----------------

    /** 0x700 心跳 → (major, minor, patch) */
    fun parseHeartbeat(data: ByteArray): Triple<Int, Int, Int> =
        Triple(data[0].toInt() and 0xFF, data[1].toInt() and 0xFF, data[2].toInt() and 0xFF)

    /** 0x201 雷达状态 */
    fun parseRadarState(data: ByteArray): RadarState {
        val baudVal = extractSignal(data, 53, 3).toInt()
        return RadarState(
            nvmReadOk = extractSignal(data, 6, 1) == 1L,
            nvmWriteOk = extractSignal(data, 7, 1) == 1L,
            maxDistance = extractSignal(data, 22, 10) * 2.0,
            sensorId = extractSignal(data, 32, 3).toInt(),
            outputType = extractSignal(data, 42, 2).toInt(),
            baud = when (baudVal) { 0 -> "500K"; 1 -> "250K"; 2 -> "1M"; else -> "?" },
        )
    }

    /** 0x60A 目标列表头 */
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

    val DYNPROP_TEXT = mapOf(0 to "静止", 1 to "靠近", 2 to "远离", 3 to "横穿")

    // ---------------- 发送组包 ----------------

    /**
     * 0x200 配置帧。只组传入的参数（Valid 位自动置 1）。
     * 例：改 ID 为 1 并保存 → buildRadarCfg(sensorId=1, storeNvm=true)
     *     = 82 00 00 00 01 80 00 00（与协议文档 8.3 节一致）
     * 注意：storeNvm 写非易失存储，频繁调用会缩短存储器寿命。
     */
    fun buildRadarCfg(
        sensorId: Int? = null,
        outputType: Int? = null,      // 1:Objects 2:Clusters
        storeNvm: Boolean = false,
        baud: Int? = null,            // 500000/250000/1000000
        sortIndex: Int? = null,       // 1:按距离 2:按RCS
        rcsThreshold: Int? = null,    // 0:Standard 1:High Sensitivity（实测生效，提升弱反射人体检出）
    ): ByteArray {
        val buf = ByteArray(8)
        if (rcsThreshold != null) {
            insertSignal(buf, 48, 1, 1)
            insertSignal(buf, 49, 3, rcsThreshold.toLong())
        }
        if (sensorId != null) {
            insertSignal(buf, 1, 1, 1)
            insertSignal(buf, 32, 3, sensorId.toLong())
        }
        if (outputType != null) {
            insertSignal(buf, 3, 1, 1)
            insertSignal(buf, 35, 2, outputType.toLong())
        }
        if (sortIndex != null) {
            insertSignal(buf, 6, 1, 1)
            insertSignal(buf, 44, 3, sortIndex.toLong())
        }
        if (baud != null) {
            insertSignal(buf, 60, 1, 1)
            insertSignal(buf, 61, 3, when (baud) {
                500000 -> 0L; 250000 -> 1L; 1000000 -> 2L
                else -> throw IllegalArgumentException("不支持的波特率: $baud")
            })
        }
        if (storeNvm) {
            insertSignal(buf, 7, 1, 1)
            insertSignal(buf, 47, 1, 1)
        }
        return buf
    }

    /** 0x403 碰撞检测区域配置。p1=矩形右下角，p2=矩形左上角（需 p1Long < p2Long），单位 m */
    fun buildRegionCfg(
        regionId: Int,
        p1Long: Double, p1Lat: Double,
        p2Long: Double, p2Lat: Double,
        maxOutput: Int = 10,
        active: Boolean = true,
        coordsValid: Boolean = true,
    ): ByteArray {
        val buf = ByteArray(8)
        insertSignal(buf, 0, 6, maxOutput.toLong())
        insertSignal(buf, 6, 1, if (active) 1 else 0)
        insertSignal(buf, 7, 1, if (coordsValid) 1 else 0)
        insertSignal(buf, 8, 3, regionId.toLong())
        insertSignal(buf, 27, 13, ((p1Long + 500) / 0.2).roundToInt().toLong())
        insertSignal(buf, 32, 11, ((p1Lat + 204.6) / 0.2).roundToInt().toLong())
        insertSignal(buf, 51, 13, ((p2Long + 500) / 0.2).roundToInt().toLong())
        insertSignal(buf, 56, 11, ((p2Lat + 204.6) / 0.2).roundToInt().toLong())
        return buf
    }

    /** 0x500/0x93 区域外目标是否显示（配合 0x403） */
    fun buildCmdRegionFilter(showOutside: Boolean): ByteArray =
        byteArrayOf(0x93.toByte(), (if (showOutside) 0x00 else 0x01).toByte(),
                    0, 0, 0, 0, 0, 0)

    /** 0x500/0xA1 距离过滤，单位 m */
    fun buildCmdDistanceFilter(startM: Double, endM: Double): ByteArray {
        val s = (startM * 100).toInt(); val e = (endM * 100).toInt()
        return byteArrayOf(0xA1.toByte(), 0x01,
            ((s shr 8) and 0xFF).toByte(), (s and 0xFF).toByte(),
            ((e shr 8) and 0xFF).toByte(), (e and 0xFF).toByte(), 0, 0)
    }

    /** 0x500/0xA1 速度过滤，signed km/h */
    fun buildCmdSpeedFilter(startKmh: Int, endKmh: Int): ByteArray =
        byteArrayOf(0xA1.toByte(), 0x02, (startKmh and 0xFF).toByte(),
                    (endKmh and 0xFF).toByte(), 0, 0, 0, 0)

    /** 0x500/0xA1 角度过滤，signed 度 */
    fun buildCmdAngleFilter(a1s: Int, a1e: Int, a2s: Int = 0, a2e: Int = 0): ByteArray =
        byteArrayOf(0xA1.toByte(), 0x03, (a1s and 0xFF).toByte(), (a1e and 0xFF).toByte(),
                    (a2s and 0xFF).toByte(), (a2e and 0xFF).toByte(), 0, 0)

    /** 0x500/0xA9 高度限制，单位 m */
    fun buildCmdHeightFilter(startM: Double, endM: Double): ByteArray {
        val s = (startM * 100).toInt(); val e = (endM * 100).toInt()
        return byteArrayOf(0xA9.toByte(),
            ((s shr 8) and 0xFF).toByte(), (s and 0xFF).toByte(),
            ((e shr 8) and 0xFF).toByte(), (e and 0xFF).toByte(), 0, 0, 0)
    }

    /** 帧分发：判断一帧属于哪类消息（单雷达兼容版） */
    fun classify(canId: Int, sensorId: Int): String? = when (canId) {
        msgId(MSG_RADAR_STATE, sensorId) -> "RADAR_STATE"
        msgId(MSG_REGION_STATE, sensorId) -> "REGION_STATE"
        msgId(MSG_OBJ_STATUS, sensorId) -> "OBJ_STATUS"
        msgId(MSG_OBJ_GENERAL, sensorId) -> "OBJ_GENERAL"
        msgId(MSG_HEARTBEAT, sensorId) -> "HEARTBEAT"
        msgId(MSG_CMD_READ_ACK, sensorId) -> "CMD_READ_ACK"
        msgId(MSG_CMD_WRITE_ACK, sensorId) -> "CMD_WRITE_ACK"
        else -> null
    }

    // ---------------- 多雷达支持（本项目：前/后/左/右 ID 1～4） ----------------

    /** 从接收帧 ID 提取雷达 SensorID：MsgID = 基础ID + SensorID*0x10 */
    fun sensorOf(canId: Int): Int = (canId shr 4) and 0x7

    /** 去掉 SensorID 偏移的基础消息 ID */
    fun baseOf(canId: Int): Int = canId and 0x70.inv()

    /** 多雷达帧分发：返回 (SensorID, 消息类型)，不认识返回 null */
    fun classify2(canId: Int): Pair<Int, String>? {
        val sid = sensorOf(canId)
        val type = when (baseOf(canId)) {
            MSG_RADAR_STATE -> "RADAR_STATE"
            MSG_REGION_STATE -> "REGION_STATE"
            MSG_OBJ_STATUS -> "OBJ_STATUS"
            MSG_OBJ_GENERAL -> "OBJ_GENERAL"
            MSG_HEARTBEAT -> "HEARTBEAT"
            MSG_CMD_READ_ACK -> "CMD_READ_ACK"
            MSG_CMD_WRITE_ACK -> "CMD_WRITE_ACK"
            else -> return null
        }
        return sid to type
    }

    /** 雷达输出开关（0x200 OutputType：1=Objects 开，0=none 关）。不写 NVM，断电自动恢复 */
    fun buildOutputSwitch(on: Boolean): ByteArray =
        buildRadarCfg(outputType = if (on) 1 else 0, storeNvm = false)
}
