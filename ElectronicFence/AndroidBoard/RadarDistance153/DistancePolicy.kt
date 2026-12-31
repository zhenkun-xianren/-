package com.sr71.radar

import kotlin.math.hypot

// A single immutable pair, in tenths of a metre. Thresholds never use rounded display values.
internal data class DistanceLimits(val brake: Int = 30, val warning: Int = 50) {
    init { require(valid(brake, warning)) }
    val packed get() = (brake shl 8) or warning
    val minView get() = when { warning <= 80 -> 8.0; warning <= 120 -> 12.0; else -> 20.0 }

    fun level(range: Double): Int = when {
        !range.isFinite() || range < 0.0 -> 0
        range <= brake / 10.0 + 1e-8 -> BRAKE
        range <= warning / 10.0 + 1e-8 -> WARNING
        else -> 0
    }

    fun evaluate(frame: RadarFrame, selection: TargetSelection, active: Boolean): DistanceHit {
        if (!active) return DistanceHit.NONE
        var nearest = Double.MAX_VALUE
        val ids = linkedMapOf<Int, Int>()
        for (t in selection.candidates(frame, true)) {
            val metres = hypot(t.distLong, t.distLat)
            val severity = level(metres)
            if (severity == 0) continue
            ids[t.objId] = severity
            nearest = minOf(nearest, metres)
        }
        return if (ids.isEmpty()) DistanceHit.NONE else DistanceHit(level(nearest), nearest, ids)
    }

    companion object {
        // Keep 1.5.2's external alarm/relay levels. Camera level 2 remains an alarm only.
        const val WARNING = 2
        const val BRAKE = 3
        fun valid(b: Int, w: Int) = b in 1..199 && w in 2..200 && b < w
        fun unpack(value: Int): DistanceLimits {
            val b = value ushr 8
            val w = value and 255
            return if (valid(b,w)) DistanceLimits(b,w) else DistanceLimits()
        }
        fun metres(n: Int) = (n/10).toString() + "." + n%10
    }
}

internal data class DistanceHit(val level: Int, val nearest: Double, val levels: Map<Int,Int>) {
    companion object { val NONE = DistanceHit(0,Double.MAX_VALUE,emptyMap()) }
}

// One assembler per radar. A status frame starts a cycle. Heartbeats alone never renew it.
internal class DistanceCycles {
    class Sample(val frame: RadarFrame, val time: Long,
                 val clusters: List<Sr71Analysis.Cluster>,
                 val trails: Map<Int,List<List<Pair<Double,Double>>>>) {
        fun fresh(now: Long) = now-time in 0L..MAX_AGE
    }
    companion object { const val MAX_AGE = 2500L }
    @Volatile var sample: Sample? = null
        private set
    private var tracker = Sr71Analysis.TargetTracker()
    private var lastAnalysis = -1L
    private var sequence = -1
    private var started = -1L
    private var expected = 0
    private val pending = linkedMapOf<Int,Sr71Protocol.RadarTarget>()

    @Synchronized fun reset() {
        sample = null
        lastAnalysis = -1
        sequence = -1
        expected = 0
        tracker = Sr71Analysis.TargetTracker()
        pending.clear()
    }

    @Synchronized fun start(header: Sr71Protocol.ObjStatus, now: Long) {
        if (sequence != -1 && now-started in 0L..MAX_AGE) {
            val delta = (header.measCount-sequence) and 65535
            if (delta == 0 || delta >= 32768) {
                // Target packets have no sequence field. Never mix two incomplete cycles.
                expected = 0
                pending.clear()
                return
            }
        } else if (sequence != -1) reset()
        pending.clear()
        started = now
        sequence = header.measCount
        expected = header.numObjects
        if (expected == 0) {
            sample = Sample(RadarFrame.EMPTY,now,emptyList(),emptyMap())
            lastAnalysis = -1
        }
    }

    @Synchronized fun add(t: Sr71Protocol.RadarTarget, now: Long) {
        if (expected <= 0 || now-started !in 0L..500L) return
        pending[t.objId] = t
        if (pending.size != expected) return
        expected = 0
        val points = pending.values.toList()
        pending.clear()
        val previous = sample
        if (previous == null || !previous.fresh(now)) {
            tracker = Sr71Analysis.TargetTracker()
            lastAnalysis = -1
        }
        if (previous == null || lastAnalysis < 0 || now-lastAnalysis >= 100) {
            val labels = tracker.update(points, now)
            sample = Sample(RadarFrame(points,labels),now,Sr71Analysis.clusterTargets(points),tracker.getTrails())
            lastAnalysis = now
        } else {
            sample = Sample(RadarFrame(points,tracker.classifyCurrent(points)),now,previous.clusters,previous.trails)
        }
    }
}
