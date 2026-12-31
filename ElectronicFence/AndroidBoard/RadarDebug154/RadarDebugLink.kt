package com.sr71.radar

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/** Copies of SR71 object packets for RadarView 1.2.0. Never hold a lock while writing a socket. */
internal class DebugFrames {
    private class Complete(val sequence: Int, val time: Long, val data: List<ByteArray>)
    private class Lane {
        var sequence = -1
        var started = 0L
        var expected = 0
        val pending = linkedMapOf<Int,ByteArray>()
        @Volatile var latest: Complete? = null

        @Synchronized fun reset() {
            latest = null
            sequence = -1
            expected = 0
            pending.clear()
        }

        @Synchronized fun receive(header: Boolean, data: ByteArray, now: Long) {
            if (header) {
                pending.clear()
                expected = 0
                val seq = ((data[1].toInt() and 255) shl 8) or (data[2].toInt() and 255)
                if (sequence >= 0 && now - started in 0L..2500L) {
                    val delta = (seq - sequence) and 65535
                    if (delta == 0 || delta >= 32768) return
                }
                sequence = seq
                started = now
                expected = data[0].toInt() and 255
            } else {
                if (expected == 0 || now - started !in 0L..500L) return
                pending[data[0].toInt() and 255] = data.copyOf()
            }
            if (pending.size == expected) {
                latest = Complete(sequence, now, pending.values.toList())
                expected = 0
                pending.clear()
            }
        }
    }

    private val lanes = Array(4) { Lane() }
    fun reset(id: Int) { if (id in 1..4) lanes[id-1].reset() }
    fun receive(id: Int, header: Boolean, data: ByteArray, now: Long) {
        if (id in 1..4 && data.size == 8) lanes[id-1].receive(header, data, now)
    }
    fun write(output: DataOutputStream, now: Long) {
        output.writeByte(0) // live mode
        for (sid in 0..7) {
            val sample = lanes.getOrNull(sid-1)?.latest
            if (sample == null || now - sample.time >= 1200L) {
                output.writeByte(0)
                continue
            }
            output.writeByte(1)
            output.writeShort(sample.sequence)
            output.writeByte(sample.data.size)
            sample.data.forEach { output.write(it) }
        }
        output.flush()
    }
}

internal enum class DebugPhase { STARTING, WAITING, CONNECTED, OFFLINE, BUSY, FAILED, CLOSED }

/** One opt-in LAN listener and at most one reader. Authentication matches the mobile FrameReader. */
internal class RadarDebugLink(
    private val resolve: () -> Inet4Address?,
    private val clock: () -> Long,
    private val port: Int = 38771
) : Closeable {
    val frames = DebugFrames()
    @Volatile var phase = DebugPhase.STARTING
        private set
    @Volatile var address = ""
        private set
    @Volatile var code = ""
        private set
    @Volatile var localPort = -1
        private set
    @Volatile private var stopped = false
    @Volatile private var server: ServerSocket? = null
    @Volatile private var client: Socket? = null
    private var worker: Thread? = null
    private val random by lazy { SecureRandom() }
    private var checkedAt = Long.MIN_VALUE
    private val monitor = Any()

    fun start() = synchronized(monitor) {
        if (worker == null && !stopped) {
            worker = thread(isDaemon=true, name="RadarView-LAN") { serve() }
        }
    }

    private fun state(value: DebugPhase) = synchronized(monitor) {
        if (!stopped) phase = value
    }

    private fun sameNetwork(host: Inet4Address): Boolean {
        if (stopped) return false
        val now = clock()
        if (checkedAt != Long.MIN_VALUE && now - checkedAt in 0L..999L) return true
        checkedAt = now
        if (resolve() == host) return true
        state(DebugPhase.OFFLINE)
        return false
    }

    private fun serve() {
        try {
            val host = resolve()
            // Loopback with a system-assigned port is used only in the isolated integration tests.
            if (host == null || !(host.isSiteLocalAddress || (port == 0 && host.isLoopbackAddress))) {
                state(DebugPhase.OFFLINE)
                return
            }
            ServerSocket().use { listener ->
                server = listener
                if (stopped) return
                listener.reuseAddress = true
                listener.soTimeout = 1000
                listener.bind(InetSocketAddress(host,port), 1)
                val pin = (10000000 + random.nextInt(90000000)).toString()
                synchronized(monitor) {
                    if (stopped) return
                    address = host.hostAddress.orEmpty()
                    localPort = listener.localPort
                    code = pin
                }
                while (sameNetwork(host)) {
                    state(DebugPhase.WAITING)
                    val socket = try { listener.accept() } catch (_: SocketTimeoutException) { continue }
                    try {
                        socket.use peerScope@ { peer ->
                            client = peer
                            if (stopped) return
                            val remote = peer.inetAddress
                            if (!(remote.isSiteLocalAddress || (host.isLoopbackAddress && remote.isLoopbackAddress))) return@peerScope
                            peer.tcpNoDelay = true
                            peer.soTimeout = 2500
                            val output = DataOutputStream(BufferedOutputStream(peer.getOutputStream()))
                            val nonce = ByteArray(16).also(random::nextBytes)
                            output.write(nonce)
                            output.flush()
                            val answer = ByteArray(32)
                            DataInputStream(peer.getInputStream()).readFully(answer)
                            val mac = Mac.getInstance("HmacSHA256")
                            mac.init(SecretKeySpec(pin.toByteArray(Charsets.US_ASCII),"HmacSHA256"))
                            if (!MessageDigest.isEqual(mac.doFinal(nonce), answer)) {
                                output.writeByte(0)
                                output.flush()
                                Thread.sleep(1000)
                                return@peerScope
                            }
                            if (!sameNetwork(host)) return
                            output.writeByte(0x71)
                            state(DebugPhase.CONNECTED)
                            while (sameNetwork(host)) {
                                frames.write(output,clock())
                                Thread.sleep(100)
                            }
                            return
                        }
                    } catch (_: IOException) {
                        if (stopped) return
                    } finally { client = null }
                }
            }
        } catch (_: java.net.BindException) {
            state(DebugPhase.BUSY)
        } catch (_: Exception) {
            state(DebugPhase.FAILED)
        } finally {
            server = null
            code = ""
            address = ""
        }
    }

    override fun close() {
        synchronized(monitor) {
            stopped = true
            phase = DebugPhase.CLOSED
            address = ""
            code = ""
        }
        runCatching { server?.close() }
        runCatching { client?.close() }
        worker?.interrupt()
    }
}
