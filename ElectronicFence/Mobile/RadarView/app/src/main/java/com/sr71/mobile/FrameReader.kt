package com.sr71.mobile

import com.sr71.radar.Sr71Analysis
import com.sr71.radar.Sr71Protocol
import java.io.*
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class FrameReader {
    data class Point(val sensor: Int, val id: Int, val x: Double, val y: Double, val speed: Double, val kind: Int)
    data class Frame(val demo: Boolean, val online: List<Int>, val points: List<Point>)
    private var lastMode = -1
    private val trackers = Array(8) { Sr71Analysis.TargetTracker() }
    private val seen = LongArray(8)
    private val seq = IntArray(8) { -1 }
    private val last = Array(8) { emptyList<Point>() }

    fun login(input: DataInputStream, output: OutputStream, code: String): Boolean {
        val nonce = ByteArray(16)
        input.readFully(nonce)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(code.toByteArray(), "HmacSHA256"))
        output.write(mac.doFinal(nonce))
        output.flush()
        return input.readUnsignedByte() == 0x71
    }

    fun read(input: DataInputStream, now: Long): Frame {
        val mode = input.readUnsignedByte()
        require(mode in 0..1)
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
            val targets = List(input.readUnsignedByte()) {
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
            if (now - seen[s] < 1200) {
                online += s
                points += last[s]
            }
        }
        return Frame(mode == 1, online, points)
    }
}
