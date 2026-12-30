package com.sr71.radar.protocol

/** S7-200 PPI 单主站写位报文。M 区地址按位偏移，M0.3 的地址就是 3。 */
object PpiProtocol {

    /** 提醒不写 PLC；普通报警=M0.0/M0.1；制动=M0.0～M0.3。 */
    fun maskForAlarm(level: Int): Int = when {
        level >= 3 -> 0x0F
        level >= 2 -> 0x03
        else -> 0x00
    }

    /** 生成 38 字节“写 M 区单个位”SD2 帧，FCS 为 DA～DU 的字节和。 */
    fun buildWriteBitFrame(station: Int, master: Int, bit: Int, value: Boolean): ByteArray {
        require(station in 0..126) { "PLC 站号范围 0～126" }
        require(master in 0..126) { "主站地址范围 0～126" }
        require(bit in 0..7) { "本功能只写 MB0 的位 0～7" }
        val f = byteArrayOf(
            0x68, 0x20, 0x20, 0x68,
            station.toByte(), master.toByte(), 0x7C,
            0x32, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x0E, 0x00, 0x05, 0x05, 0x01, 0x12, 0x0A, 0x10,
            0x01, 0x00, 0x01, 0x00, 0x00, 0x83.toByte(),
            0x00, 0x00, bit.toByte(),
            0x00, 0x03, 0x00, 0x01, if (value) 0x01 else 0x00,
            0x00, 0x16,
        )
        f[f.size - 2] = checksum(f)
        return f
    }

    fun checksum(frame: ByteArray): Byte {
        var sum = 0
        for (i in 4 until frame.size - 2) sum = (sum + (frame[i].toInt() and 0xFF)) and 0xFF
        return sum.toByte()
    }

    /** 校验 PLC 最终响应，写成功响应的数据项目返回值应为 FF。 */
    fun isWriteSuccess(response: ByteArray): Boolean {
        if (response.size < 24 || response[0] != 0x68.toByte() || response[3] != 0x68.toByte()) return false
        val le = response[1].toInt() and 0xFF
        if ((response[2].toInt() and 0xFF) != le || response.size != le + 6) return false
        if (response.last() != 0x16.toByte() || checksum(response) != response[response.size - 2]) return false
        return (response[8].toInt() and 0xFF) == 0x03 &&
                (response[21].toInt() and 0xFF) == 0xFF
    }
}
