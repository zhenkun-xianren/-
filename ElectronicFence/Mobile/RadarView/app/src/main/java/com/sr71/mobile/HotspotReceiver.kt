package com.sr71.mobile

import java.io.*
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.*

/** The PC opens TCP to its gateway. This end is the TLS client and pins the PC certificate. */
object HotspotReceiver {
    const val PORT = 38773
    data class Pairing(val identity: String, val token: ByteArray)
    class WrongPC : IOException()
    class NeedPair(val identity: String, val rejected: Boolean = false) : IOException()
    class ResetRequired : IOException()
    private fun fingerprint(cert: X509Certificate) =
        MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02X".format(it) }

    fun receive(
        raw: Socket, saved: Pairing?, candidate: String, code: String,
        save: (Pairing) -> Unit, stream: (DataInputStream) -> Unit
    ) {
        // A new self-signed peer may only offer the pairing screen. The user must
        // match its displayed ID and supply the code before any frames are read.
        val trust = object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                throw CertificateException("Client credentials not accepted")
            }
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                val cert = chain.singleOrNull() ?: throw CertificateException("Expected one desktop identity")
                cert.checkValidity()
                cert.verify(cert.publicKey)
                if (saved != null && fingerprint(cert) != saved.identity) throw CertificateException("Different computer")
            }
        }
        val ssl = SSLContext.getInstance("TLS")
        ssl.init(null, arrayOf(trust), null)
        val tls = ssl.socketFactory.createSocket(raw, raw.inetAddress.hostAddress, raw.port, true) as SSLSocket
        tls.use {
            it.soTimeout = 5500
            it.useClientMode = true
            it.enabledProtocols = arrayOf("TLSv1.2")
            try {
                it.startHandshake()
            } catch (e: SSLHandshakeException) {
                if (saved != null && generateSequence<Throwable>(e) { cause -> cause.cause }.any { c -> c is CertificateException })
                    throw WrongPC()
                throw e
            }
            val id = fingerprint(it.session.peerCertificates[0] as X509Certificate)
            if (saved != null && id != saved.identity) throw WrongPC()
            val input = DataInputStream(BufferedInputStream(it.inputStream))
            val output = it.outputStream
            val magic = ByteArray(5)
            input.readFully(magic)
            if (!magic.contentEquals(byteArrayOf(83,82,55,49,1))) throw IOException("Unsupported protocol")
            when (input.readUnsignedByte()) {
                0 -> {
                    if (id != candidate || !code.matches(Regex("[0-9]{8}"))) throw NeedPair(id)
                    output.write(0)
                    output.flush()
                    if (!FrameReader().login(input,output,code)) throw NeedPair(id,true)
                    val token = ByteArray(32).also { bytes -> SecureRandom().nextBytes(bytes) }
                    // Store before acknowledging, so a lost final acknowledgement is recoverable.
                    save(Pairing(id,token))
                    output.write(token)
                }
                1 -> {
                    if (saved == null || saved.token.size != 32) throw ResetRequired()
                    output.write(1)
                    output.write(saved.token)
                }
                else -> throw IOException("Unknown pairing state")
            }
            output.flush()
            if (input.read() != 0x71) throw ResetRequired()
            it.soTimeout = 2000
            stream(input)
        }
    }
}
