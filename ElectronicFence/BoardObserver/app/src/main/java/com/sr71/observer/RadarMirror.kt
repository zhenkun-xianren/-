package com.sr71.observer

import java.io.*
import java.net.*
import java.security.MessageDigest
import java.security.SecureRandom

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

internal class RadarMirror(val host: InetAddress, private val latest: () -> ByteArray) : Closeable {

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
                            listener.accept().use peerSession@ { socket ->
                                peer = socket
                                if (!active || !(socket.inetAddress.isSiteLocalAddress || (host.isLoopbackAddress && socket.inetAddress.isLoopbackAddress))) return@peerSession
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
                                    output.write(latest())
                                    output.flush()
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
