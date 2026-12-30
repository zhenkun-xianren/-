package com.sr71.radar.communication

import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * Modbus RTU 从站（485 接口，RK3568 串口，9600 8N1）。
 *
 * 系统作为从站发布状态，车辆 PLC / 调度系统作为主站轮询读取：
 * 仅支持功能码 0x03（读保持寄存器），其余功能码回异常 0x01。
 *
 * 保持寄存器表（0 基地址，对应 40001 起）：
 *   0  前雷达最近距离，单位 0.01 m（0xFFFF = 无目标）
 *   1  后雷达最近距离，单位 0.01 m（0xFFFF = 无目标）
 *   2  前向报警级别：0 无 / 1 提醒 / 2 报警 / 3 制动
 *   3  后向报警级别：同上
 *   4  当前目标数（前 + 后 + 左 + 右合计）
 *   5  系统心跳：秒计数（0..65535 循环），主站据此判断本机离线
 *   6  AI 状态位：bit0 前视频人员闯入，bit1 后视频人员闯入，
 *                bit2 前视频异物闯入，bit3 后视频异物闯入
 *   7  在线位：bit0 前雷达在线，bit1 后雷达在线，bit2 CAN 总线连接，
 *             bit3 前视频在线，bit4 后视频在线
 *   8  左雷达最近距离，单位 0.01 m（0xFFFF = 无目标）
 *   9  右雷达最近距离，单位 0.01 m（0xFFFF = 无目标）
 *   10 左向报警级别：0 无 / 1 提醒 / 2 报警 / 3 制动
 *   11 右向报警级别：同上
 *   12 四雷达在线位：bit0 前 / bit1 后 / bit2 左 / bit3 右
 *
 * 兼容性：0～7 号寄存器保持旧版含义与顺序，新增内容仅从 8 号开始。
 *
 * 寄存器由主线程 tick 每 50ms 刷新（regs 数组），从站线程只做收发。
 */
class ModbusSlave(
    private val dev: String,
    private val addr: Int,
    val regs: IntArray = IntArray(16),
    private val onLog: (String) -> Unit = {},
) {
    @Volatile private var running = false
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "ModbusSlave").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        thread?.join(800)
        thread = null
    }

    private fun loop() {
        while (running) {
            try {
                serve()
            } catch (t: Throwable) {
                onLog("Modbus 从站异常：${t.message}，3 s 后重试")
                try { Thread.sleep(3000) } catch (_: InterruptedException) {}
            }
        }
    }

    private fun serve() {
        val raf = RandomAccessFile(dev, "rw")
        raf.use {
            val ins = FileInputStream(raf.fd)
            val out = FileOutputStream(raf.fd)
            onLog("√ Modbus RTU 从站已启动：$dev 9600 8N1 地址 $addr")
            val frame = ByteArray(256)
            while (running) {
                // 帧首字节（阻塞读）；tty 默认 VMIN=1，有数据即返回
                val b = ins.read()
                if (b < 0) { Thread.sleep(50); continue }
                var n = 0
                frame[n++] = b.toByte()
                // 帧尾：9600 下 3.5 字符 ≈ 4ms，取 12ms 空闲判帧结束
                var idle = 0
                while (n < frame.size) {
                    val av = ins.available()
                    if (av > 0) {
                        val r = ins.read(frame, n, minOf(av, frame.size - n))
                        if (r > 0) { n += r; idle = 0 }
                    } else {
                        Thread.sleep(3)
                        idle += 3
                        if (idle >= 12) break
                    }
                }
                if (n >= 4) handle(frame, n, out)
            }
        }
    }

    private fun handle(f: ByteArray, n: Int, out: FileOutputStream) {
        val a = f[0].toInt() and 0xFF
        if (a != addr) return                       // 非本机地址（含广播 0，从站不应答广播）
        val crc = crc16(f, n - 2)
        val got = (f[n - 1].toInt() and 0xFF shl 8) or (f[n - 2].toInt() and 0xFF)
        if (crc != got) return                      // CRC 错误静默丢弃
        when (f[1].toInt() and 0xFF) {
            0x03 -> {
                val start = (f[2].toInt() and 0xFF shl 8) or (f[3].toInt() and 0xFF)
                val count = (f[4].toInt() and 0xFF shl 8) or (f[5].toInt() and 0xFF)
                if (count < 1 || count > 16 || start + count > regs.size) {
                    reply(out, byteArrayOf(f[0], 0x83.toByte(), 0x02))   // 非法数据地址
                    return
                }
                val resp = ByteArray(3 + count * 2)
                resp[0] = f[0]; resp[1] = 0x03; resp[2] = (count * 2).toByte()
                for (i in 0 until count) {
                    val v = regs[start + i] and 0xFFFF
                    resp[3 + i * 2] = (v ushr 8).toByte()
                    resp[4 + i * 2] = (v and 0xFF).toByte()
                }
                reply(out, resp)
            }
            else -> reply(out, byteArrayOf(f[0], ((f[1].toInt() or 0x80).toByte()), 0x01)) // 非法功能码
        }
    }

    private fun reply(out: FileOutputStream, body: ByteArray) {
        val crc = crc16(body, body.size)
        out.write(body)
        out.write(byteArrayOf((crc and 0xFF).toByte(), (crc ushr 8).toByte()))
        out.flush()
    }

    private fun crc16(data: ByteArray, len: Int): Int {
        var crc = 0xFFFF
        for (i in 0 until len) {
            crc = crc xor (data[i].toInt() and 0xFF)
            repeat(8) {
                crc = if (crc and 1 != 0) (crc ushr 1) xor 0xA001 else crc ushr 1
            }
        }
        return crc
    }
}
