package com.sr71.radar.data

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.OutputStream
import java.net.Socket
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 极简 RTSP(TCP 交错) 录像器：海康 H.264/H.265 子码流 → MP4。
 * 不解码，RTP 解包后直接 MediaMuxer 复用；2 分钟分段，IDR 帧处切段；
 * 断线 5s 重连；自动覆盖：磁盘剩余空间低于 MIN_FREE_BYTES（4G）时
 * 先进先出删除最旧文件，直到余量恢复。
 */
class RtpRecorder(
    private val tag: String,
    private val url: String,
    private val outDir: File,
    private val onLog: (String) -> Unit = {},
) {
    companion object {
        /** 自动覆盖阈值：磁盘剩余低于 4G 时删除最旧录像段 */
        private const val MIN_FREE_BYTES = 4L * 1024 * 1024 * 1024

        /** 字节序列查找（brute-force，文件几 MB 足够快） */
        private fun findBytes(data: ByteArray, pat: ByteArray): Int {
            outer@ for (i in 0..data.size - pat.size) {
                for (j in pat.indices) if (data[i + j] != pat[j]) continue@outer
                return i
            }
            return -1
        }

        /**
         * 启动时修复上次异常退出（断电/强杀）留下的无 moov 坏段：
         * 遍历 mdat 里的 length-prefixed NALU，从首个 IDR 对齐，
         * 用流内 VPS/SPS/PPS 作 csd 重新封装为同名 MP4。修不了的删除。
         */
        fun repairOrphans(dir: File, onLog: (String) -> Unit) {
            val files = dir.listFiles { f -> f.extension == "mp4" && f.length() > 8192 }
                ?: return
            for (f in files) {
                try {
                    // moov 正常在文件尾部：先只读尾 64KB 判断，避免全文读好文件
                    val hasMoov = java.io.RandomAccessFile(f, "r").use { raf ->
                        val tailLen = minOf(65536L, f.length()).toInt()
                        val buf = ByteArray(tailLen)
                        raf.seek(f.length() - tailLen)
                        raf.readFully(buf)
                        findBytes(buf, "moov".toByteArray(Charsets.US_ASCII)) >= 0
                    }
                    if (hasMoov) continue
                    val data = f.readBytes()
                    // faststart 文件 moov 在头部，全文再确认一次再动手
                    if (findBytes(data, "moov".toByteArray(Charsets.US_ASCII)) >= 0) continue
                    val mi = findBytes(data, "mdat".toByteArray(Charsets.US_ASCII))
                    if (mi < 0) { f.delete(); onLog("· 删除无法修复的坏段 ${f.name}"); continue }
                    // 收集全部 NALU（容错：长度非法就前进 1 字节重新对齐）
                    val nals = ArrayList<ByteArray>()
                    var off = mi + 4
                    while (off + 4 <= data.size) {
                        val n = ((data[off].toInt() and 0xFF) shl 24) or
                                ((data[off + 1].toInt() and 0xFF) shl 16) or
                                ((data[off + 2].toInt() and 0xFF) shl 8) or
                                (data[off + 3].toInt() and 0xFF)
                        if (n <= 0 || n > 2_000_000 || off + 4 + n > data.size) { off += 1; continue }
                        nals.add(data.copyOfRange(off + 4, off + 4 + n))
                        off += 4 + n
                    }
                    if (nals.isEmpty()) { f.delete(); onLog("· 删除空坏段 ${f.name}"); continue }
                    // 编码判定：存在 H265 VPS(t=32) 即 H265，否则按 H264
                    val hevc = nals.any { ((it[0].toInt() shr 1) and 0x3F) == 32 }
                    fun ntype(b: ByteArray) =
                        if (hevc) (b[0].toInt() shr 1) and 0x3F else b[0].toInt() and 0x1F
                    fun findNal(vararg types: Int) = nals.firstOrNull { ntype(it) in types }
                    val out = File(dir, f.nameWithoutExtension + "_fix.mp4")
                    var written = 0
                    var ok = false
                    try {
                        val mx = MediaMuxer(out.absolutePath, 0)
                        val fmt = MediaFormat.createVideoFormat(
                            if (hevc) "video/hevc" else "video/avc", 640, 360)
                        if (hevc) {
                            val bos = ByteArrayOutputStream()
                            for (b in listOfNotNull(findNal(32), findNal(33), findNal(34))) {
                                bos.write(byteArrayOf(0, 0, 0, 1)); bos.write(b)
                            }
                            fmt.setByteBuffer("csd-0", java.nio.ByteBuffer.wrap(bos.toByteArray()))
                        } else {
                            val sps = findNal(7); val pps = findNal(8)
                            if (sps == null || pps == null) throw java.io.IOException("no sps/pps")
                            fmt.setByteBuffer("csd-0", java.nio.ByteBuffer.wrap(sps))
                            fmt.setByteBuffer("csd-1", java.nio.ByteBuffer.wrap(pps))
                        }
                        val ti = mx.addTrack(fmt)
                        mx.start()
                        var pts = 0L
                        var aligned = false
                        for (b in nals) {
                            val t = ntype(b)
                            val isPset = if (hevc) t in 32..34 else t == 7 || t == 8
                            val idr = if (hevc) t == 19 || t == 20 else t == 5
                            if (isPset) continue          // 参数集已在 csd
                            if (!aligned && !idr) continue // 从首个 IDR 对齐
                            aligned = true
                            val buf = java.nio.ByteBuffer.allocate(b.size + 4)
                            buf.put(byteArrayOf(0, 0, 0, 1)); buf.put(b); buf.flip()
                            val bi = MediaCodec.BufferInfo()
                            bi.offset = 0; bi.size = b.size + 4
                            bi.presentationTimeUs = pts
                            bi.flags = if (idr) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                            mx.writeSampleData(ti, buf, bi)
                            pts += 40_000; written++
                        }
                        if (written > 0) { mx.stop(); ok = true }
                        mx.release()
                    } catch (_: Exception) { }
                    if (ok) {
                        f.delete()
                        out.renameTo(File(dir, f.name))
                        onLog("√ 自动修复上次未保存的录像段 ${f.name}（$written 帧）")
                    } else {
                        out.delete()
                        onLog("× 坏段 ${f.name} 无法修复")
                    }
                } catch (e: Exception) {
                    onLog("× 修复 ${f.name} 异常：${e.message}")
                }
            }
        }
    }


    @Volatile private var running = false
    private var thread: Thread? = null
    @Volatile var recording = false
        private set
    @Volatile private var sock: Socket? = null   // stop() 时关闭，让阻塞读立即退出

    fun start() {
        if (thread?.isAlive == true) return
        running = true
        thread = Thread { loop() }.also { it.isDaemon = true; it.start() }
    }

    fun stop() {
        running = false
        // 阻塞在 inp.read() 上的线程不响应 interrupt，必须关 socket 才能退出
        try { sock?.close() } catch (_: Exception) {}
        thread?.join(1000)
        thread = null
    }

    private fun loop() {
        while (running) {
            try {
                session()
            } catch (e: Exception) {
                if (running) onLog("· [$tag] 录像断开(${e.message ?: "io"})，5s 后重连")
            }
            recording = false
            if (running) try { Thread.sleep(5000) } catch (_: Exception) {}
        }
    }

    // ---------------- RTSP 会话 ----------------

    private var user = ""; private var pass = ""
    private var host = ""; private var port = 554
    private var realm = ""; private var nonce = ""
    private var cseq = 1

    private fun md5(s: String): String {
        val d = MessageDigest.getInstance("MD5").digest(s.toByteArray())
        return d.joinToString("") { "%02x".format(it) }
    }

    private fun authHeader(method: String, uri: String): String {
        val ha1 = md5("$user:$realm:$pass")
        val ha2 = md5("$method:$uri")
        val resp = md5("$ha1:$nonce:$ha2")
        return "Digest username=\"$user\", realm=\"$realm\", nonce=\"$nonce\", " +
               "uri=\"$uri\", response=\"$resp\""
    }

    private data class RtspResp(val code: Int, val headers: Map<String, String>, val body: String)

    private fun readResp(inp: DataInputStream): RtspResp {
        val sb = StringBuilder()
        var line = readLineAscii(inp)
        while (line != null && !line.startsWith("RTSP/")) line = readLineAscii(inp)
        val status = line ?: throw java.io.IOException("no resp")
        val code = status.split(" ").getOrNull(1)?.toIntOrNull() ?: 0
        val hd = mutableMapOf<String, String>()
        while (true) {
            val l = readLineAscii(inp) ?: break
            if (l.isEmpty()) break
            val i = l.indexOf(':')
            if (i > 0) hd[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim()
        }
        val cl = hd["content-length"]?.toIntOrNull() ?: 0
        val buf = ByteArray(cl)
        inp.readFully(buf)
        sb.append(String(buf))
        return RtspResp(code, hd, sb.toString())
    }

    private fun readLineAscii(inp: DataInputStream): String? {
        val b = ByteArrayOutputStream()
        while (true) {
            val c = inp.read()
            if (c < 0) return if (b.size() == 0) null else b.toString()
            if (c == '\n'.code) break
            if (c != '\r'.code) b.write(c)
        }
        return b.toString()
    }

    private fun sendReq(out: OutputStream, method: String, uri: String,
                        extra: String = "", withAuth: Boolean): String {
        val sb = StringBuilder()
        sb.append("$method $uri RTSP/1.0\r\nCSeq: ${cseq++}\r\n")
        if (withAuth && nonce.isNotEmpty())
            sb.append("Authorization: ${authHeader(method, uri)}\r\n")
        if (extra.isNotEmpty()) sb.append(extra)
        sb.append("\r\n")
        out.write(sb.toString().toByteArray())
        out.flush()
        return sb.toString()
    }

    private fun session() {
        // 解析 RTSP 地址和可选认证字段
        val m = Regex("rtsp://(?:([^:]+):([^@]+)@)?([^:/]+)(?::(\\d+))?(/.+)")
            .find(url) ?: throw IllegalArgumentException("bad url")
        user = m.groupValues[1]; pass = m.groupValues[2]
        host = m.groupValues[3]; port = m.groupValues[4].ifEmpty { "554" }.toInt()
        val baseUri = "rtsp://$host:$port${m.groupValues[5]}"

        val sock = Socket(host, port)
        this.sock = sock
        sock.tcpNoDelay = true
        sock.soTimeout = 0
        val inp = DataInputStream(sock.getInputStream())
        val out = sock.getOutputStream()

        // DESCRIBE（先无认证，401 后带 Digest 重试）
        sendReq(out, "DESCRIBE", baseUri, "Accept: application/sdp\r\n", false)
        var resp = readResp(inp)
        if (resp.code == 401) {
            val wa = resp.headers["www-authenticate"] ?: ""
            realm = Regex("realm=\"([^\"]*)\"").find(wa)?.groupValues?.get(1) ?: ""
            nonce = Regex("nonce=\"([^\"]*)\"").find(wa)?.groupValues?.get(1) ?: ""
            sendReq(out, "DESCRIBE", baseUri, "Accept: application/sdp\r\n", true)
            resp = readResp(inp)
        }
        if (resp.code != 200) throw java.io.IOException("DESCRIBE ${resp.code}")
        val sdp = resp.body

        // SDP：找 video track 的 control / 编码 / 参数集
        var trackUrl = ""
        var codec = "H264"
        var spropVps = ""; var spropSps = ""; var spropPps = ""; var sprop264 = ""
        var inVideo = false
        for (ln in sdp.split("\r\n", "\n")) {
            val l = ln.trim()
            if (l.startsWith("m=")) inVideo = l.startsWith("m=video")
            if (!inVideo) continue
            when {
                l.startsWith("a=control:") -> trackUrl = l.substringAfter("a=control:")
                l.contains("rtpmap") && l.contains("H265") -> codec = "H265"
                l.contains("rtpmap") && l.contains("H264") -> codec = "H264"
                l.startsWith("a=fmtp:") -> {
                    Regex("sprop-vps=([^;\\s]+)").find(l)?.let { spropVps = it.groupValues[1] }
                    Regex("sprop-sps=([^;\\s]+)").find(l)?.let { spropSps = it.groupValues[1] }
                    Regex("sprop-pps=([^;\\s]+)").find(l)?.let { spropPps = it.groupValues[1] }
                    Regex("sprop-parameter-sets=([^;\\s]+)").find(l)?.let { sprop264 = it.groupValues[1] }
                }
            }
        }
        if (trackUrl.isEmpty()) throw java.io.IOException("no video track")
        if (trackUrl.startsWith("trackID")) trackUrl = "$baseUri/$trackUrl"

        // SETUP + PLAY
        sendReq(out, "SETUP", trackUrl,
            "Transport: RTP/AVP/TCP;unicast;interleaved=0-1\r\n", true)
        resp = readResp(inp)
        if (resp.code != 200) throw java.io.IOException("SETUP ${resp.code}")
        val sess = (resp.headers["session"] ?: "").substringBefore(";")
        sendReq(out, "PLAY", baseUri, "Session: $sess\r\nRange: npt=0.000-\r\n", true)
        resp = readResp(inp)
        if (resp.code != 200) throw java.io.IOException("PLAY ${resp.code}")

        onLog("√ [$tag] 录像开始（$codec）")
        try {
            recordLoop(inp, codec, spropVps, spropSps, spropPps, sprop264)
        } finally {
            // 无论正常结束还是 stop() 打断，都要收尾写出 moov，否则 MP4 不可播
            closeSegment()
        }
        try { sock.close() } catch (_: Exception) {}
        this.sock = null
    }

    // ---------------- RTP 解包 + MP4 复用 ----------------

    private class Mux(val file: File, val muxer: MediaMuxer, var trackIdx: Int = -1,
                      var started: Boolean = false, var frames: Int = 0,
                      var segBaseTs: Int = 0, var openTs: Long = 0)

    private var mux: Mux? = null
    private var csdReady = false
    private var mime = "video/avc"
    private var vpsB: ByteArray? = null
    private var spsB: ByteArray? = null
    private var ppsB: ByteArray? = null
    private val fuBuf = ByteArrayOutputStream()
    private val df = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

    private fun openSegment(): Boolean {
        return try {
            outDir.mkdirs()
            val f = File(outDir, "${tag}_${df.format(Date())}.mp4")
            val mx = MediaMuxer(f.absolutePath, 0)   // 0 = MUXER_OUTPUT_MPEG4
            val fmt = MediaFormat.createVideoFormat(mime, 640, 360)
            if (mime == "video/hevc") {
                // HEVC：csd-0 = Annex-B 拼接的 VPS+SPS+PPS
                val bos = ByteArrayOutputStream()
                for (b in listOfNotNull(vpsB, spsB, ppsB)) {
                    bos.write(byteArrayOf(0, 0, 0, 1)); bos.write(b)
                }
                fmt.setByteBuffer("csd-0", java.nio.ByteBuffer.wrap(bos.toByteArray()))
            } else {
                spsB?.let { fmt.setByteBuffer("csd-0", java.nio.ByteBuffer.wrap(it)) }
                ppsB?.let { fmt.setByteBuffer("csd-1", java.nio.ByteBuffer.wrap(it)) }
            }
            val m = Mux(f, mx)
            m.trackIdx = mx.addTrack(fmt)
            mx.start()
            m.started = true
            m.openTs = System.currentTimeMillis()
            mux = m
            true
        } catch (e: Exception) {
            onLog("× [$tag] 建录像文件失败：${e.message}")
            false
        }
    }

    private fun closeSegment() {
        val m = mux ?: return
        mux = null
        try { if (m.started && m.frames > 0) m.muxer.stop() } catch (_: Exception) {}
        try { m.muxer.release() } catch (_: Exception) {}
        if (m.frames == 0) m.file.delete()
        trimDir()
    }

    private fun trimDir() {
        val files = outDir.listFiles { f -> f.extension == "mp4" }
            ?.sortedBy { it.lastModified() } ?: return
        var free = outDir.usableSpace
        for (f in files) {
            if (free >= MIN_FREE_BYTES) break
            // 正在写入的段不删（10s 内有修改视为活动段）
            if (System.currentTimeMillis() - f.lastModified() < 10000) continue
            val len = f.length()
            if (f.delete()) {
                free += len
                onLog("· [$tag] 存储低于 4G，删除最旧段 ${f.name}")
            }
        }
    }

    private fun isIdrH264(t: Int) = t == 5
    private fun isIdrH265(t: Int) = t == 19 || t == 20

    private fun writeNal(nal: ByteArray, off: Int, len: Int, rtpTs: Int) {
        if (len <= 0) return
        val hevc = mime == "video/hevc"
        val nalType = if (hevc) (nal[off].toInt() shr 1) and 0x3F else nal[off].toInt() and 0x1F
        // 顺带从码流里更新参数集（SDP 没有时靠这个）
        if (hevc) when (nalType) {
            32 -> vpsB = nal.copyOfRange(off, off + len)
            33 -> spsB = nal.copyOfRange(off, off + len)
            34 -> ppsB = nal.copyOfRange(off, off + len)
        } else when (nalType) {
            7 -> spsB = nal.copyOfRange(off, off + len)
            8 -> ppsB = nal.copyOfRange(off, off + len)
        }
        val idr = if (hevc) isIdrH265(nalType) else isIdrH264(nalType)
        if (!csdReady) {
            csdReady = if (hevc) vpsB != null && spsB != null && ppsB != null
                       else spsB != null && ppsB != null
        }
        if (!csdReady) return
        var m = mux
        if (m == null && idr) {
            if (!openSegment()) return
            m = mux
            m!!.segBaseTs = rtpTs
        }
        if (m == null) return
        // 分段：2 分钟且在 IDR 边界（短分段降低断电/强杀时未收尾段的损失）
        if (idr && System.currentTimeMillis() - m.openTs > 2 * 60_000) {
            closeSegment()
            if (!openSegment()) return
            m = mux!!
            m.segBaseTs = rtpTs
        }
        // Int 减法会溢出：90kHz 时间戳 2^31/90000≈6.6h 后差值翻负，pts 错乱。
        // 先转 Long 再减，支持无限时长录像。
        val ptsUs = (rtpTs.toLong() - m.segBaseTs.toLong()) * 1_000_000L / 90_000L
        val buf = java.nio.ByteBuffer.allocate(len + 4)
        buf.put(byteArrayOf(0, 0, 0, 1))
        buf.put(nal, off, len)
        buf.flip()
        val info = MediaCodec.BufferInfo()
        info.offset = 0
        info.size = len + 4
        info.presentationTimeUs = ptsUs
        info.flags = if (idr) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
        try {
            m.muxer.writeSampleData(m.trackIdx, buf, info)
            m.frames++
            recording = true
        } catch (_: Exception) {}
    }

    private fun depayload264(p: ByteArray, off: Int, len: Int, ts: Int) {
        val t = p[off].toInt() and 0x1F
        when (t) {
            24 -> { // STAP-A
                var i = off + 1
                val end = off + len
                while (i + 2 < end) {
                    val nl = ((p[i].toInt() and 0xFF) shl 8) or (p[i + 1].toInt() and 0xFF)
                    i += 2
                    if (i + nl > end) break
                    writeNal(p, i, nl, ts)
                    i += nl
                }
            }
            28 -> { // FU-A
                val fu = p[off + 1].toInt()
                val start = fu and 0x80 != 0
                val end = fu and 0x40 != 0
                val fuType = fu and 0x1F
                if (start) {
                    fuBuf.reset()
                    fuBuf.write((p[off].toInt() and 0xE0) or fuType)
                }
                fuBuf.write(p, off + 2, len - 2)
                if (end) {
                    val b = fuBuf.toByteArray()
                    writeNal(b, 0, b.size, ts)
                    fuBuf.reset()
                }
            }
            else -> writeNal(p, off, len, ts)
        }
    }

    private fun depayload265(p: ByteArray, off: Int, len: Int, ts: Int) {
        val t = (p[off].toInt() shr 1) and 0x3F
        when (t) {
            48 -> { // AP
                var i = off + 2
                val end = off + len
                while (i + 2 < end) {
                    val nl = ((p[i].toInt() and 0xFF) shl 8) or (p[i + 1].toInt() and 0xFF)
                    i += 2
                    if (i + nl > end) break
                    writeNal(p, i, nl, ts)
                    i += nl
                }
            }
            49 -> { // FU
                val fu = p[off + 2].toInt()
                val start = fu and 0x80 != 0
                val end = fu and 0x40 != 0
                val fuType = fu and 0x3F
                if (start) {
                    fuBuf.reset()
                    fuBuf.write((p[off].toInt() and 0x81) or (fuType shl 1))
                    fuBuf.write(p[off + 1].toInt())
                }
                fuBuf.write(p, off + 3, len - 3)
                if (end) {
                    val b = fuBuf.toByteArray()
                    writeNal(b, 0, b.size, ts)
                    fuBuf.reset()
                }
            }
            else -> writeNal(p, off, len, ts)
        }
    }

    private fun recordLoop(inp: DataInputStream, codec: String,
                           spropVps: String, spropSps: String, spropPps: String,
                           sprop264: String) {
        mime = if (codec == "H265") "video/hevc" else "video/avc"
        // SDP 参数集（base64）
        try {
            if (mime == "video/hevc") {
                if (spropVps.isNotEmpty()) vpsB = android.util.Base64.decode(spropVps, 0)
                if (spropSps.isNotEmpty()) spsB = android.util.Base64.decode(spropSps, 0)
                if (spropPps.isNotEmpty()) ppsB = android.util.Base64.decode(spropPps, 0)
            } else if (sprop264.isNotEmpty()) {
                val parts = sprop264.split(",")
                if (parts.size >= 2) {
                    spsB = android.util.Base64.decode(parts[0], 0)
                    ppsB = android.util.Base64.decode(parts[1], 0)
                }
            }
        } catch (_: Exception) {}
        csdReady = false
        fuBuf.reset()
        closeSegment()

        while (running) {
            val b0 = inp.readUnsignedByte()
            if (b0 != 0x24) continue          // RTSP 通知等，跳过
            val ch = inp.readUnsignedByte()
            val plen = (inp.readUnsignedByte() shl 8) or inp.readUnsignedByte()
            if (plen <= 0 || plen > 65535) continue
            val pkt = ByteArray(plen)
            inp.readFully(pkt)
            if (ch != 0) continue             // 只要视频通道（interleaved=0）
            // RTP 头
            if (plen < 12) continue
            val cc = pkt[0].toInt() and 0x0F
            val hasExt = pkt[0].toInt() and 0x10 != 0
            val hasPad = pkt[0].toInt() and 0x20 != 0
            var hlen = 12 + cc * 4
            if (hasExt) {
                if (hlen + 4 > plen) continue
                val elen = ((pkt[hlen + 2].toInt() and 0xFF) shl 8) or
                           (pkt[hlen + 3].toInt() and 0xFF)
                hlen += 4 + elen * 4
            }
            if (hlen >= plen) continue
            val ts = ((pkt[4].toInt() and 0xFF) shl 24) or
                     ((pkt[5].toInt() and 0xFF) shl 16) or
                     ((pkt[6].toInt() and 0xFF) shl 8) or
                     (pkt[7].toInt() and 0xFF)
            var plen2 = plen - hlen
            if (hasPad) {
                val pad = pkt[plen - 1].toInt() and 0xFF
                plen2 -= pad
                if (plen2 <= 0) continue
            }
            if (mime == "video/hevc") depayload265(pkt, hlen, plen2, ts)
            else depayload264(pkt, hlen, plen2, ts)
        }
        closeSegment()
    }
}
