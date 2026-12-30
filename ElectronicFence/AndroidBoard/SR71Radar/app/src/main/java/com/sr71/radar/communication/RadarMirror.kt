package com.sr71.radar.communication

import java.io.*
import java.net.*
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

// Collect only complete object cycles. This state is separate from the alarm pipeline.
internal class MirrorFrames {
    private class Channel {
        var started = 0L
        var expected = -1
        var pending = -1
        val parts = LinkedHashMap<Int, ByteArray>()
        @Volatile var sample: Sample? = null
    }
    private class Sample(val ms: Long, val seq: Int, val points: List<ByteArray>)
    private val channels = Array(8) { Channel() }

    // Called on the CAN receive thread. Never wait for a network operation here.
    fun receive(sid: Int, header: Boolean, data: ByteArray, ms: Long) {
        if (sid !in channels.indices || data.size != 8) return
        val c = channels[sid]
        if (header) {
            c.parts.clear()
            c.started = ms
            c.expected = data[0].toInt() and 255
            c.pending = ((data[1].toInt() and 255) shl 8) or (data[2].toInt() and 255)
        } else {
            if (c.expected < 1 || ms - c.started > 500) return
            c.parts[data[0].toInt() and 255] = data.copyOf()
        }
        if (c.expected == c.parts.size) {
            val old = c.sample
            if (old == null || old.seq != c.pending) {
                c.sample = Sample(ms, c.pending, c.parts.values.toList())
            }
            c.expected = -1
        }
    }

    fun write(out: DataOutputStream, ms: Long) {
        out.writeByte(0) // live, not simulation
        for (ch in channels) {
            val s = ch.sample
            if (s == null || ms - s.ms >= 1200) {
                out.writeByte(0)
            } else {
                out.writeByte(1)
                out.writeShort(s.seq)
                out.writeByte(s.points.size)
                s.points.forEach { out.write(it) }
            }
        }
        out.flush()
    }
}

internal class RadarMirror(val host: InetAddress) : Closeable {
    val frames = MirrorFrames()
    private val random = SecureRandom()
    val code = (10000000 + random.nextInt(90000000)).toString()
    @Volatile private var active = true
    @Volatile private var server: ServerSocket? = null
    @Volatile private var peer: Socket? = null
    @Volatile var state = "启动中"
        private set

    fun start() {
        thread(isDaemon = true, name = "RadarMirror") {
            try {
                ServerSocket().use { listener ->
                    server = listener
                    listener.reuseAddress = true
                    listener.bind(InetSocketAddress(host, 38771), 2)
                    while (active) {
                        state = "等待连接"
                        try {
                            listener.accept().use { socket ->
                                peer = socket
                                if (!active || !socket.inetAddress.isSiteLocalAddress) return@use
                                socket.tcpNoDelay = true
                                socket.soTimeout = 2500
                                val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                                val nonce = ByteArray(16).also(random::nextBytes)
                                output.write(nonce)
                                output.flush()
                                val answer = ByteArray(32)
                                DataInputStream(socket.getInputStream()).readFully(answer)
                                val mac = Mac.getInstance("HmacSHA256")
                                mac.init(SecretKeySpec(code.toByteArray(), "HmacSHA256"))
                                if (!MessageDigest.isEqual(answer, mac.doFinal(nonce))) {
                                    output.writeByte(0); output.flush()
                                    Thread.sleep(1000)
                                    return@use
                                }
                                output.writeByte(0x71)
                                state = "已连接"
                                while (active) {
                                    frames.write(output, TimeUnit.NANOSECONDS.toMillis(System.nanoTime()))
                                    Thread.sleep(100)
                                }
                            }
                        } catch (_: IOException) {
                            if (listener.isClosed) break
                        } finally { peer = null }
                    }
                }
            } catch (_: IOException) { state = "启动失败，请检查本机地址和端口" }
        }
    }
    override fun close() {
        active = false
        runCatching { peer?.close() }
        runCatching { server?.close() }
    }
}
