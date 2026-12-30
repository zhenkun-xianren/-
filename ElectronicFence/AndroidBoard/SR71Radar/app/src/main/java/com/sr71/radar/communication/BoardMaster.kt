package com.sr71.radar.communication

import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * 采集板 Modbus RTU 主站（平板 485 串口，9600 8N1）。
 *
 * 对端是 STM32G030 采集板（从站，地址由板载拨码设定，默认 1）：
 *   - 每 pollMs 毫秒读一次输入寄存器 0..4（输入掩码/拨码/运行秒数/固件版本）
 *   - 继电器掩码变化时写保持寄存器 0（FC06），并每 2 秒强制重同步一次
 *   - 连续 3 次超时判离线，恢复后自动上线
 *
 * 继电器联动语义（MainActivity 侧注入目标掩码）：
 *   制动(级别3) → K1，报警(级别≥2) → K2，提醒(级别1) → K3，K4 备用。
 *   跟随模式：报警解除继电器即释放（非保持）。
 *
 * 与 ModbusSlave（平板对外从站）冲突时：同一串口只能二选一，本模块优先。
 */
class BoardMaster(
    private val dev: String,
    private val addr: Int,
    private val baud: Int = 9600,          // 从站固件固定 9600，此参数仅记录
    private val pollMs: Long = 100,
    private val onLog: (String) -> Unit = {},
    private val onInputEdge: (idx: Int, active: Boolean) -> Unit = { _, _ -> },
    private val onOnline: (online: Boolean) -> Unit = {},
) {
    @Volatile private var running = false
    private var thread: Thread? = null

    /* ---------- 对外可读状态（主线程 tick 刷新 UI 用） ---------- */
    @Volatile var online = false; private set
    @Volatile var inputMask = 0; private set        // bit0..5 = IN1..IN6
    @Volatile var relayMask = 0; private set        // bit0..3 = K1..K4（板端回报）
    @Volatile var dipValue = 0; private set
    @Volatile var uptimeS = 0L; private set
    @Volatile var fwVersion = 0; private set
    @Volatile var pollOkCount = 0L; private set
    @Volatile var pollErrCount = 0L; private set

    /* ---------- 继电器目标掩码（报警联动写入） ---------- */
    @Volatile private var wantMask = 0
    @Volatile private var dirty = false

    fun setRelayMask(mask: Int) {
        val m = mask and 0x0F
        if (m != wantMask || !dirty) { wantMask = m; dirty = true }
    }

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "BoardMaster").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        thread?.join(800)
        thread = null
    }

    /* ================= 主循环 ================= */

    private fun loop() {
        while (running) {
            try {
                serve()
            } catch (t: Throwable) {
                setOnline(false)
                onLog("× 采集板通讯异常：${t.message}，3 s 后重试")
                try { Thread.sleep(3000) } catch (_: InterruptedException) {}
            }
        }
    }

    private fun serve() {
        val raf = RandomAccessFile(dev, "rw")
        raf.use {
            val ins = FileInputStream(raf.fd)
            val out = FileOutputStream(raf.fd)
            onLog("√ 采集板主站已启动：$dev 9600 8N1，从站地址 $addr（波特率参数=$baud）")
            var failStreak = 0
            var lastSync = 0L
            while (running) {
                val t0 = System.currentTimeMillis()
                try {
                    /* 1) 继电器掩码有需要先写（FC06 保持寄存器0） */
                    if (dirty || t0 - lastSync >= 2000) {
                        val resp = txrx(ins, out, byteArrayOf(
                            addr.toByte(), 0x06, 0x00, 0x00,
                            (wantMask ushr 8).toByte(), wantMask.toByte()))
                        relayMask = (resp[4].toInt() and 0xFF shl 8) or (resp[5].toInt() and 0xFF)
                        dirty = false
                        lastSync = t0
                    }
                    /* 2) 轮询输入寄存器 0..4（FC04） */
                    val r = txrx(ins, out, byteArrayOf(
                        addr.toByte(), 0x04, 0x00, 0x00, 0x00, 0x05))
                    val regs = IntArray(5) { i ->
                        (r[3 + i * 2].toInt() and 0xFF shl 8) or (r[4 + i * 2].toInt() and 0xFF)
                    }
                    onRegs(regs)
                    pollOkCount++
                    failStreak = 0
                    setOnline(true)
                } catch (t: Throwable) {
                    pollErrCount++
                    failStreak++
                    if (failStreak >= 3 && online) {
                        onLog("× 采集板离线（连续 $failStreak 次无应答）")
                        setOnline(false)
                    }
                }
                val dt = System.currentTimeMillis() - t0
                val sleep = pollMs - dt
                if (sleep > 0) try { Thread.sleep(sleep) } catch (_: InterruptedException) {}
            }
        }
    }

    private fun onRegs(regs: IntArray) {
        val inMask = regs[0] and 0x3F
        if (inMask != inputMask) {
            val old = inputMask
            inputMask = inMask
            for (i in 0 until 6) {
                val now = (inMask ushr i) and 1
                if (now != (old ushr i) and 1) onInputEdge(i + 1, now == 1)
            }
        }
        dipValue = regs[1]
        uptimeS = (regs[2].toLong() and 0xFFFF) or ((regs[3].toLong() and 0xFFFF) shl 16)
        fwVersion = regs[4]
    }

    private fun setOnline(v: Boolean) {
        if (v != online) { online = v; onOnline(v) }
    }

    /* ================= 帧收发 ================= */

    /** 发请求（自动补 CRC）→ 等应答（校 CRC），返回完整应答帧 */
    private fun txrx(ins: FileInputStream, out: FileOutputStream, req: ByteArray): ByteArray {
        val crc = crc16(req, req.size)
        out.write(req)
        out.write(byteArrayOf((crc and 0xFF).toByte(), (crc ushr 8).toByte()))
        out.flush()

        val buf = ByteArray(64)
        var n = 0
        val deadline = System.currentTimeMillis() + 400
        var idle = 0
        while (System.currentTimeMillis() < deadline) {
            val av = ins.available()
            if (av > 0) {
                val r = ins.read(buf, n, minOf(av, buf.size - n))
                if (r > 0) { n += r; idle = 0 }
                if (n >= buf.size) break
            } else {
                if (n >= 5) {
                    Thread.sleep(2)
                    idle += 2
                    if (idle >= 10) break        /* 9600 下帧尾空闲判结束 */
                } else {
                    Thread.sleep(3)
                }
            }
        }
        if (n < 5) throw RuntimeException("应答超时（$n 字节）")
        val gotCrc = (buf[n - 1].toInt() and 0xFF shl 8) or (buf[n - 2].toInt() and 0xFF)
        if (crc16(buf, n - 2) != gotCrc) throw RuntimeException("应答 CRC 错误")
        if (buf[1].toInt() and 0x80 != 0) {
            throw RuntimeException("从站异常码 ${buf[2]}")
        }
        return buf.copyOf(n)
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
