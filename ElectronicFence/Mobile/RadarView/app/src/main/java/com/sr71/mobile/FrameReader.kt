package com.sr71.mobile

import com.sr71.radar.Sr71Analysis
import com.sr71.radar.Sr71Protocol
import java.io.*
import com.sr71.diagnostics.SourceWire
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class FrameReader {
    data class Point(val sensor: Int, val id: Int, val x: Double, val y: Double, val speed: Double, val kind: Int,
                     val held: Boolean = false, val positionMotion: Boolean = false,
                     val returned: Boolean = false)
    data class Frame(val demo: Boolean, val online: List<Int>, val points: List<Point>, val boardHold: Int? = null,
                     val sources: SourceWire.State? = null)
    private var wire: SourceWire? = null
    private var lastMode = -1
    private val trackers = Array(8) { Sr71Analysis.TargetTracker() }
    private val seen = LongArray(8)
    private val seq = IntArray(8) { -1 }
    private val last = Array(8) { emptyList<Point>() }

    fun login(input: DataInputStream, output: OutputStream, code: String): Boolean {
        wire=null
        val nonce = ByteArray(16)
        input.readFully(nonce)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(code.toByteArray(), "HmacSHA256"))
        output.write(mac.doFinal(nonce))
        output.flush()
        if (input.readUnsignedByte() != 0x71) return false
        wire=SourceWire(code,nonce)
        return true
    }

    // Sent once after a successful direct login. Legacy servers keep streaming mode 0/1.
    fun requestLabels(output: OutputStream) {
        // The first byte stays compatible with 1.5.6. New boards also understand 0x77.
        output.write(byteArrayOf(0x76,0x77))
        output.flush()
    }

    fun read(input: DataInputStream, now: Long): Frame {
        var mode = input.readUnsignedByte()
        val sources = if(mode==SourceWire.PREFIX) {
            val extension=requireNotNull(wire).read(input)
            mode=input.readUnsignedByte()
            require(mode==2)
            extension
        } else null
        require(mode in 0..2)
        val hold = if (mode == 2) input.readUnsignedByte().also { require(it in listOf(0,1,2,3,5,255)) } else null
        // A relay can change source while the TCP session remains open.
        // Measurement counters overlap, so no cached detections may cross modes.
        if (mode != lastMode) {
            for (s in seq.indices) {
                if (seq[s] != -1) trackers[s] = Sr71Analysis.TargetTracker()
                seq[s] = -1
                last[s] = emptyList()
                seen[s] = 0L
            }
            lastMode = mode
        }
        val online = mutableListOf<Int>()
        val points = mutableListOf<Point>()
        for (s in 0..7) {
            val flag = input.readUnsignedByte()
            require(flag == 0 || flag == 1)
            if (flag == 0) {
                if (seq[s] != -1) trackers[s] = Sr71Analysis.TargetTracker()
                seq[s] = -1
                last[s] = emptyList()
                continue
            }
            val cycle = input.readUnsignedShort()
            val count = input.readUnsignedByte()
            if (hold != null) {
                // The board already has history before login. Never reclassify a labelled frame here.
                last[s] = List(count) {
                    val bytes = ByteArray(8)
                    input.readFully(bytes)
                    val t = Sr71Protocol.parseObjGeneral(bytes)
                    val tag = input.readUnsignedByte()
                    require(tag in 0..5 && (tag < 3 || hold > 0) && (tag != 5 || hold == 255))
                    Point(s,t.objId,t.distLat,t.distLong,kotlin.math.hypot(t.vrelLong,t.vrelLat),
                        if (tag >= 3) 1 else tag, tag == 3, tag == 4, tag == 5)
                }
                if (cycle != seq[s]) seen[s] = now
                seq[s] = cycle
            } else {
                val targets = List(count) {
                    val bytes = ByteArray(8)
                    input.readFully(bytes)
                    Sr71Protocol.parseObjGeneral(bytes)
                }
                if (cycle != seq[s]) {
                    if (now - seen[s] > 1200 || targets.isEmpty()) trackers[s] = Sr71Analysis.TargetTracker()
                    val labels = trackers[s].update(targets, now)
                    last[s] = targets.map { t ->
                        val (tag, speed) = labels.getValue(t.objId)
                        val kind = when(tag) {
                            Sr71Analysis.LABEL_PERSON -> 1
                            Sr71Analysis.LABEL_CAR -> 2
                            else -> 0
                        }
                        Point(s,t.objId,t.distLat,t.distLong,speed,kind)
                    }
                    seq[s] = cycle
                    seen[s] = now
                }
            }
            if (now - seen[s] < 1200) {
                online += s
                points += last[s]
            }
        }
        return Frame(mode == 1, online, points, hold, sources)
    }
}
