package com.sr71.radar

import com.sr71.observer.Sample
import com.sr71.observer.Shot
import com.sr71.observer.StopHistory
import java.io.DataOutputStream

/** A one-way projection of complete, already accepted measurements. No control or CAN handles. */
internal class BoardObservation {
    @Volatile var hold = 2
        set(value) {
            require(value in listOf(0,1,2,3,5))
            field = value
        }

    private class Published(val source: DistanceCycles.Sample, val sample: Sample)
    private class Lane {
        @Volatile var latest: Published? = null
        @Volatile var previous: Published? = null
        private var stops = StopHistory()
        private var header: ByteArray? = null
        private val raw = linkedMapOf<Int,ByteArray>()

        @Synchronized fun reset() {
            latest = null
            previous = null
            stops = StopHistory()
            header = null
            raw.clear()
        }

        @Synchronized fun accept(type: String, data: ByteArray, source: DistanceCycles.Sample?) {
            when (type) {
                "OBJ_STATUS" -> {
                    header = data.copyOf()
                    raw.clear()
                }
                "OBJ_GENERAL" -> if (header != null) raw[data[0].toInt() and 255] = data.copyOf()
                else -> return
            }
            val h = header ?: return
            if (source == null || source === latest?.source) return
            val f = source.frame
            if (raw.size != (h[0].toInt() and 255) || raw.size != f.targets.size ||
                f.targets.any { it.objId !in raw || it.objId !in f.labels }) return
            val result = stops.classify(h, raw, f.targets, f.labels, source.time)
            previous = latest
            latest = Published(source, result)
            header = null
            raw.clear()
        }
    }

    private val lanes = Array(5) { Lane() }
    fun reset(sid: Int) = lanes[sid].reset()
    fun accept(sid: Int, type: String, data: ByteArray, source: DistanceCycles.Sample?) {
        if (sid in 1..4 && data.size == 8) lanes[sid].accept(type, data, source)
    }

    // Match by immutable frame identity, never by target ID alone. The UI may be one cycle behind.
    fun labels(sid: Int, frame: RadarFrame): Map<Int,Pair<String,Double>> {
        val seconds = hold
        if (seconds == 0 || frame.targets.isEmpty()) return frame.labels
        val lane = lanes[sid]
        val data = lane.latest?.takeIf { it.source.frame === frame }
            ?: lane.previous?.takeIf { it.source.frame === frame } ?: return frame.labels
        if (data.sample.hits.none { it.trial(seconds) != it.base }) return frame.labels
        return data.sample.hits.associate { it.id to (it.trial(seconds) to it.speed) }
    }

    fun snapshot(now: Long): Shot {
        val current = linkedMapOf<Int,Sample>()
        for (sid in 1..4) {
            val sample = lanes[sid].latest?.sample ?: continue
            if (now - sample.time in 0L until 1200L) current[sid] = sample
        }
        return Shot(now, AppConfig.canIface, current)
    }

    // Only authenticated phones requesting labels receive mode 2. No review/demo source here.
    fun write(out: DataOutputStream, now: Long) {
        val shot = snapshot(now)
        val seconds = hold
        out.writeByte(2)
        out.writeByte(seconds)
        for (sid in 0..7) {
            val sample = shot.samples[sid]
            if (sample == null) { out.writeByte(0); continue }
            out.writeByte(1)
            out.writeShort(sample.seq)
            out.writeByte(sample.hits.size)
            for (p in sample.hits) {
                out.write(p.raw)
                val label = p.trial(seconds)
                out.writeByte(when {
                    label != p.base -> 3
                    label == Sr71Analysis.LABEL_PERSON -> 1
                    label == Sr71Analysis.LABEL_CAR -> 2
                    else -> 0
                })
            }
        }
        out.flush()
    }
}
