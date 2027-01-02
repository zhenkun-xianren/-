package com.sr71.radar

/**
 * One instance per camera. The UI captures a texture and controls the switches.
 * Inference runs off the UI thread. Only the monotonic capture time can renew a warning.
 */
internal class CameraPersonWarning {
    class Capture(val at: Long)
    private var enabled = false
    private var lastTexture: Long? = null
    private var pending: Capture? = null
    private var lastHit: Long? = null
    private var count = 0

    @Synchronized fun switches(people: Boolean, ai: Boolean) {
        val active = people && ai
        if (enabled != active) clear()
        enabled = active
    }

    @Synchronized fun clear() {
        pending = null
        lastHit = null
        count = 0
        // Preserve lastTexture so toggling a switch cannot re-arm a frozen frame.
    }

    @Synchronized fun capture(now: Long, texture: Long?, playing: Boolean): Capture? {
        if (!playing || texture == null || texture == lastTexture) return null
        lastTexture = texture
        if (!enabled) return null
        return Capture(now).also { pending = it }
    }

    @Synchronized fun detected(frame: Capture?, detections: List<AiDet>) {
        if (frame == null || frame !== pending) return
        pending = null
        val people = detections.count { it.cat == 0 }
        if (people > 0) {
            count = people
            lastHit = frame.at
        }
    }

    @Synchronized fun activeCount(now: Long): Int {
        val then = lastHit ?: return 0
        return if (enabled && now - then in 0L until PersonWarningWindow.HOLD_MS) count else 0
    }

    companion object {
        fun objectCount(region: Boolean, detections: List<AiDet>): Int =
            if (region) detections.count { it.cat != 0 && it.intruder } else 0

        fun level(people: Int, objects: Int) = when {
            people > 0 -> DistanceLimits.WARNING
            objects > 0 -> 1
            else -> 0
        }

        fun flash(radar: Int, front: Boolean, rear: Boolean) =
            if (front || rear) maxOf(radar, DistanceLimits.WARNING) else radar
    }
}
