package com.sr71.radar.communication

import com.sr71.radar.driver.SerialPort
import com.sr71.radar.protocol.PpiProtocol

/**
 * 西门子 S7-200 PPI 主站：平板通过 485 主动写 PLC 的 M0.0～M0.3。
 * 串口固定 9600、8E1；站号由本机配置指定。
 *
 * 报警映射：提醒=0000；普通报警=0011；制动=1111；解除=0000。
 * 每个位单独写入，不覆盖 MB0 的 M0.4～M0.7。
 * 状态改变立即写入；每 5 秒重同步一次，通讯异常后自动重连。
 */
class PpiMaster(
    private val dev: String,
    private val station: Int,
    private val master: Int,
    private val onLog: (String) -> Unit = {},
) {
    @Volatile private var running = false
    private var thread: Thread? = null
    @Volatile private var wantMask = 0
    @Volatile private var dirty = true

    @Volatile var online = false; private set
    @Volatile var confirmedMask = -1; private set
    @Volatile var writeOkCount = 0L; private set
    @Volatile var writeErrCount = 0L; private set
    @Volatile var lastError = ""; private set

    fun setAlarmLevel(level: Int) {
        val mask = PpiProtocol.maskForAlarm(level)
        if (mask != wantMask) {
            wantMask = mask
            dirty = true
        }
    }

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "PpiMaster").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        thread?.join(2200)
        thread = null
        setOnline(false)
    }

    private fun loop() {
        while (running) {
            try {
                serve()
            } catch (t: Throwable) {
                lastError = t.message ?: t.javaClass.simpleName
                setOnline(false)
                onLog("× PPI 通讯异常：$lastError，2 s 后重连")
                try { Thread.sleep(2000) } catch (_: InterruptedException) {}
            }
        }
    }

    private fun serve() {
        val fd = SerialPort.nativeOpen(dev, 9600)
        if (fd < 0) throw RuntimeException("无法打开 $dev（错误 ${-fd}）")
        try {
            onLog("√ PPI 主站已启动：$dev 9600 8E1，PLC 地址 $station，主机地址 $master")
            var lastSync = 0L
            while (running) {
                val now = System.currentTimeMillis()
                val periodic = now - lastSync >= 5000
                if (!dirty && !periodic) {
                    Thread.sleep(20)
                    continue
                }
                val target = wantMask
                val onlyChanged = !periodic && confirmedMask >= 0
                for (bit in 0 until 4) {
                    val targetOn = ((target ushr bit) and 1) != 0
                    val confirmedOn = ((confirmedMask ushr bit) and 1) != 0
                    if (onlyChanged && targetOn == confirmedOn) continue
                    writeBit(fd, bit, targetOn)
                    writeOkCount++
                    Thread.sleep(8)
                }
                val previous = confirmedMask
                confirmedMask = target
                dirty = target != wantMask
                lastSync = System.currentTimeMillis()
                setOnline(true)
                if (previous != target) {
                    onLog("√ PLC 已确认 M0.0～M0.3 = ${maskText(target)}")
                }
            }
        } finally {
            SerialPort.nativeClose(fd)
        }
    }

    private fun writeBit(fd: Int, bit: Int, value: Boolean) {
        try {
            SerialPort.nativeFlushInput(fd)
            val request = PpiProtocol.buildWriteBitFrame(station, master, bit, value)
            writeAll(fd, request)
            if (!waitAck(fd, 450)) throw RuntimeException("写 M0.$bit 未收到 E5/F9 应答")

            val confirm = byteArrayOf(0x10, station.toByte(), master.toByte(), 0x5C, 0x00, 0x16)
            confirm[4] = ((station + master + 0x5C) and 0xFF).toByte()
            writeAll(fd, confirm)
            val response = readFrame(fd, 550)
            if (!PpiProtocol.isWriteSuccess(response)) {
                throw RuntimeException("PLC 拒绝写入 M0.$bit")
            }
            lastError = ""
        } catch (t: Throwable) {
            writeErrCount++
            confirmedMask = -1
            dirty = true
            throw t
        }
    }

    private fun writeAll(fd: Int, data: ByteArray) {
        val n = SerialPort.nativeWrite(fd, data)
        if (n != data.size) throw RuntimeException("串口写入失败（$n／${data.size}）")
    }

    private fun waitAck(fd: Int, timeoutMs: Int): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        val one = ByteArray(1)
        while (System.currentTimeMillis() < deadline && running) {
            val left = (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(1)
            val n = SerialPort.nativeRead(fd, one, left)
            if (n < 0) throw RuntimeException("串口读取错误 ${-n}")
            if (n == 1) {
                val b = one[0].toInt() and 0xFF
                if (b == 0xE5 || b == 0xF9) return true
            }
        }
        return false
    }

    private fun readFrame(fd: Int, timeoutMs: Int): ByteArray {
        val deadline = System.currentTimeMillis() + timeoutMs
        val buf = ByteArray(260)
        var n = 0
        var expected = -1
        while (System.currentTimeMillis() < deadline && running) {
            val one = ByteArray(1)
            val left = (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(1)
            val got = SerialPort.nativeRead(fd, one, left)
            if (got < 0) throw RuntimeException("串口读取错误 ${-got}")
            if (got == 0) continue
            val b = one[0]
            if (n == 0 && b != 0x68.toByte()) continue
            buf[n++] = b
            if (n == 4) {
                val le = buf[1].toInt() and 0xFF
                expected = if ((buf[2].toInt() and 0xFF) == le && buf[3] == 0x68.toByte()) le + 6 else -1
                if (expected < 0 || expected > buf.size) throw RuntimeException("PPI 响应长度错误")
            }
            if (expected > 0 && n == expected) return buf.copyOf(n)
            if (n == buf.size) throw RuntimeException("PPI 响应超长")
        }
        throw RuntimeException("等待 PPI 写结果超时")
    }

    private fun setOnline(value: Boolean) {
        if (online != value) {
            online = value
            onLog(if (value) "√ 西门子 PLC 在线" else "× 西门子 PLC 离线")
        }
    }

    private fun maskText(mask: Int): String =
        (0 until 4).joinToString("、") { i -> "M0.$i=${(mask ushr i) and 1}" }
}
