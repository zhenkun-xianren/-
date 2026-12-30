package com.sr71.radar.control

import com.sr71.radar.protocol.Sr71Protocol

/** Logical requests only. No voltage, relay or run authorization is inferred here. */
internal enum class RadarAlert(val title: String, val alarmRequested: Boolean, val brakeRequested: Boolean) {
    CLEAR("无报警", false, false),
    FIRST("一级提醒", true, false),
    SECOND("二级提醒", true, true);

    companion object {
        // SR71 coordinates are integer decimetres. Compare squared distances to
        // avoid promoting a target at 3.001 m just because the HUD displays 3.0.
        fun forPoint(longitudinal: Double, lateral: Double): RadarAlert {
            require(longitudinal.isFinite() && lateral.isFinite())
            val squared = longitudinal * longitudinal + lateral * lateral
            return when {
                squared <= 9.0 + 1e-9 -> SECOND
                squared <= 25.0 + 1e-9 -> FIRST
                else -> CLEAR
            }
        }
    }
}

/** One complete SR71 cycle. Classification is an estimate, not camera identification. */
internal data class RadarSample(
    val id: Int, val updated: Long, val sequence: Int,
    val points: List<Sr71Protocol.RadarTarget>,
    val labels: Map<Int, Pair<String, Double>>
)

internal data class RadarDecision(
    val closest: Sr71Protocol.RadarTarget?,
    val direction: Int?,
    val alert: RadarAlert?,
    val missing: Set<Int>,
    val unclassified: Int,
    val monitoring: Boolean,
) {
    // A-type vehicle-side reference for the isolated simulator only. Never a run command.
    val simulatedVolts: Int? get() = when {
        alert == RadarAlert.SECOND -> 0
        alert == null || missing.isNotEmpty() -> null
        else -> 24
    }
}

/** All four enabled inputs contribute, irrespective of the displayed channel. */
internal object RadarDistancePolicy {
    const val MAX_AGE_MS = 1200L

    fun match(point: Sr71Protocol.RadarTarget, label: String?, people: Boolean, stationary: Boolean): RadarAlert? {
        val selected = when (label) {
            Sr71Analysis.LABEL_PERSON -> people
            Sr71Analysis.LABEL_STATIC -> stationary
            else -> false
        }
        return if (selected) RadarAlert.forPoint(point.distLong, point.distLat) else null
    }

    fun evaluate(
        samples: Map<Int, RadarSample>, enabled: Set<Int>,
        people: Boolean, stationary: Boolean, now: Long
    ): RadarDecision {
        var nearest: Sr71Protocol.RadarTarget? = null
        var direction: Int? = null
        val missing = mutableSetOf<Int>()
        var other = 0
        val monitoring = enabled.isNotEmpty() && (people || stationary)
        for (id in enabled.sorted()) {
            val frame = samples[id]
            if (frame == null || frame.id != id || now - frame.updated !in 0 until MAX_AGE_MS) {
                missing.add(id)
                continue
            }
            for (point in frame.points) {
                if (point.range < 0.0 || !point.range.isFinite() || !point.distLong.isFinite() || !point.distLat.isFinite()) {
                    missing.add(id)
                    continue
                }
                val label = frame.labels[point.objId]?.first
                if (label != Sr71Analysis.LABEL_PERSON && label != Sr71Analysis.LABEL_STATIC) other++
                if (match(point, label, people, stationary) != null && (nearest == null || point.range < nearest.range)) {
                    nearest = point
                    direction = id
                }
            }
        }
        val detected = nearest?.let { RadarAlert.forPoint(it.distLong, it.distLat) }
        val alert = when {
            !monitoring -> null
            detected == RadarAlert.SECOND || detected == RadarAlert.FIRST -> detected
            missing.isNotEmpty() -> null
            else -> RadarAlert.CLEAR
        }
        return RadarDecision(nearest, direction, alert, missing, other, monitoring)
    }
}

/** Accept only distinct, complete object cycles. An empty cycle clears previous points.
 * Heartbeats, partial cycles and duplicate sequences cannot renew a stale measurement. */
internal class RadarCycles {
    private class Channel {
        var tracker = Sr71Analysis.TargetTracker()
        var latest: RadarSample? = null
        var expected = -1
        var sequence = -1
        var start = 0L
        val points = linkedMapOf<Int, Sr71Protocol.RadarTarget>()
    }
    private val channels = mutableMapOf<Int, Channel>()
    private var enabled = emptySet<Int>()

    @Synchronized fun select(ids: Set<Int>) {
        enabled = ids.filter { it in 1..4 }.toSet()
        channels.keys.retainAll(enabled)
    }

    @Synchronized fun reset() = channels.clear()

    @Synchronized fun trails(id: Int) = channels[id]?.tracker?.getTrails().orEmpty()

    @Synchronized fun snapshot(): Map<Int, RadarSample> =
        channels.mapNotNull { (id, ch) -> ch.latest?.let { id to it } }.toMap()

    @Synchronized fun receive(canId: Int, data: ByteArray, now: Long) {
        if (data.size != 8) return
        val (sid, type) = Sr71Protocol.classify2(canId) ?: return
        if (sid !in enabled || (type != "OBJ_STATUS" && type != "OBJ_GENERAL")) return
        val ch = channels.getOrPut(sid) { Channel() }
        if (type == "OBJ_STATUS") {
            ch.points.clear()
            ch.expected = -1
            val header = Sr71Protocol.parseObjStatus(data)
            val previous = ch.latest
            if (previous != null) {
                val delta = (header.measCount - previous.sequence) and 0xffff
                if (delta == 0) return
                if (now - previous.updated in 0 until RadarDistancePolicy.MAX_AGE_MS) {
                    if (delta >= 0x8000) return
                } else ch.tracker = Sr71Analysis.TargetTracker()
            }
            ch.start = now
            ch.sequence = header.measCount
            ch.expected = header.numObjects
        } else {
            if (ch.expected < 1 || now - ch.start !in 0L..500L) return
            val target = Sr71Protocol.parseObjGeneral(data)
            ch.points[target.objId] = target
        }
        if (ch.points.size == ch.expected) {
            val points = ch.points.values.toList()
            ch.latest = RadarSample(sid, now, ch.sequence, points, ch.tracker.update(points, now))
            ch.expected = -1
        }
    }
}
