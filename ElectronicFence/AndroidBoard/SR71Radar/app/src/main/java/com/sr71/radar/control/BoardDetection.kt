package com.sr71.radar.control

import com.sr71.radar.protocol.Sr71Protocol.RadarTarget
import com.sr71.radar.ui.DetectionPreview

/** One matching source is a direction and a category, not the displayed page. */
internal data class BrakeSource(val sensor: Int, val person: Boolean) {
    fun selected(s: DetectionPreview) = sensor in s.enabledRadarIds &&
        if (person) s.detectPerson else s.detectStationary
}

internal data class BoardReading(
    val global: RadarDecision,
    val nearest: Map<Int, RadarTarget>,
    val levels: Map<Int, Int>,
    val waiting: Set<Int>,
    val level: Int,
    val writeBrakeBit: Boolean,
)

/** Changes to a switch, and only those changes, can request manual confirmation.
 * A new Activity starts without saved decisions or a persisted latch. */
internal class BoardDetection {
    private var last = emptySet<BrakeSource>()
    private val confirmations = linkedSetOf<Int>()
    val next: Int? get() = confirmations.firstOrNull()

    fun select(state: DetectionPreview) {
        for (source in last) if (!source.selected(state)) confirmations += source.sensor
        last = last.filterTo(mutableSetOf()) { it.selected(state) }
    }

    fun acknowledge(id: Int) {
        confirmations.remove(id)
    }

    fun read(samples: Map<Int, RadarSample>, state: DetectionPreview, now: Long): BoardReading {
        val chosen = state.enabledRadarIds
        val g = RadarDistancePolicy.evaluate(samples, chosen, state.detectPerson, state.detectStationary, now)
        val nearest = mutableMapOf<Int, RadarTarget>()
        val levels = mutableMapOf<Int, Int>()
        val braking = mutableSetOf<BrakeSource>()
        for (id in chosen) {
            val sample = samples[id] ?: continue
            if (id in g.missing) continue
            for (p in sample.points) {
                val label = sample.labels[p.objId]?.first
                val hit = RadarDistancePolicy.match(p, label, state.detectPerson, state.detectStationary) ?: continue
                if (p.range < (nearest[id]?.range ?: Double.MAX_VALUE)) nearest[id] = p
                if (hit == RadarAlert.SECOND) braking += BrakeSource(id, label == Sr71Analysis.LABEL_PERSON)
                val value = when (hit) {
                    RadarAlert.SECOND -> 2
                    RadarAlert.FIRST -> 1
                    RadarAlert.CLEAR -> 0
                }
                levels[id] = maxOf(levels[id] ?: 0, value)
            }
        }
        last = braking
        val level = if (confirmations.isNotEmpty()) 2 else levels.values.maxOrNull() ?: 0
        // Fault indications never generate a braking command. Expiry is not a
        // positive clearance of a last observed danger. Leave the control bit
        // unspecified if the sole evidence for a release would be signal loss.
        val lostDanger = g.missing.any { id ->
            val stale = samples[id] ?: return@any false
            stale.points.any { target ->
                RadarDistancePolicy.match(target, stale.labels[target.objId]?.first,
                    state.detectPerson, state.detectStationary) == RadarAlert.SECOND
            }
        }
        val canWrite = level == 2 || (!lostDanger && (chosen.isEmpty() || chosen.any { it !in g.missing }))
        return BoardReading(g, nearest, levels, confirmations.toSet(), level, canWrite)
    }
}

/** Link traffic and complete target lists have separate timeouts. */
internal class FaultHistory {
    companion object { const val LINK_MS = 2500L }
    private val faults = mutableMapOf<Int, String>()
    private val enabledAt = mutableMapOf<Int, Long>()

    fun update(
        now: Long, enabled: Set<Int>, missing: Set<Int>, lastFrame: Map<Int, Long>,
        plcFailed: Boolean, report: (Int, String, Boolean) -> Unit
    ): Map<Int, String> {
        enabledAt.keys.retainAll(enabled)
        val active = mutableMapOf<Int, String>()
        for (id in enabled.sorted()) {
            val started = enabledAt.getOrPut(id) { now }
            val frame = maxOf(lastFrame[id] ?: started, started)
            if (now - frame > LINK_MS) active[id] = "通信离线"
            else if (id in missing && now - started >= RadarDistancePolicy.MAX_AGE_MS)
                active[id] = "目标数据中断"
        }
        if (plcFailed) active[0] = "通信故障"
        for ((id, reason) in faults) {
            if (id !in active && (id == 0 || id in enabled)) report(id, reason, false)
        }
        for ((id, reason) in active) {
            if (faults[id] != reason) report(id, reason, true)
        }
        faults.clear()
        faults.putAll(active)
        return active
    }
}
