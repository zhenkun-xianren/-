package com.sr71.radar

import kotlin.math.hypot

/** One per live radar. Times are elapsedRealtime milliseconds, never wall time or UI ticks.
 * Access is guarded by the channel's DistanceCycles lock. No target or brake state is retained. */
internal class PersonWarningWindow {
    private var lastPersonAt: Long? = null

    fun clear() { lastPersonAt = null }

    // Called on completion of a real cycle, including cycles shorter than one screen refresh.
    fun observe(sample: DistanceCycles.Sample, shown: Map<Int,Pair<String,Double>>,
                limits: DistanceLimits, selection: TargetSelection) {
        if (!selection.people) { clear(); return }
        if (sample.frame.targets.any {
            shown[it.objId]?.first == Sr71Analysis.LABEL_PERSON &&
                limits.level(hypot(it.distLong,it.distLat)) != 0
        }) {
            val previous = lastPersonAt
            if (previous == null || sample.time > previous) lastPersonAt = sample.time
        }
    }

    fun apply(now: Long, enabled: Boolean, selection: TargetSelection, live: DistanceHit): DistanceHit {
        if (!enabled || !selection.people) {
            clear()
            return if (enabled) live else DistanceHit.NONE
        }
        val last = lastPersonAt ?: return live
        if (now - last !in 0L until HOLD_MS) {
            clear()
            return live
        }
        // Keep any live object request exactly as computed. In a gap retain only the warning.
        return if (live.level > 0) live else DELAYED
    }

    companion object {
        const val HOLD_MS = 5000L
        val DELAYED = DistanceHit(DistanceLimits.WARNING, Double.MAX_VALUE, emptyMap())
    }
}
