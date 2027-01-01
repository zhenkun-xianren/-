package com.sr71.observer

import com.sr71.radar.Sr71Analysis as A
import com.sr71.radar.Sr71Protocol as P
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.hypot

// A separate option, never a duration in seconds.
internal const val TRACK_CONTINUOUS = 255

/** Per-radar tracks. A missing point never produces a label on its own. */
internal class StopHistory {
    private var tracks = emptyMap<Int, Track>()
    private val lost = mutableListOf<Position>()
    private val radius = 0.50

    private class Position(val t: Long, val x: Double, val y: Double)
    private class Track {
        private val samples = ArrayDeque<Position>()
        private var personRun = 0
        private var confirmed: Long? = null
        private var byPosition = false
        private var last: Position? = null
        var returned = false
            private set

        fun lastPerson(): Position? = if (confirmed != null) last else null
        fun reconnect(now: Long) {
            confirmed = now
            returned = true
            byPosition = false
        }

        fun follows(p: P.RadarTarget, now: Long): Boolean {
            val old = last ?: return false
            val shift = hypot(p.distLat-old.x,p.distLong-old.y)
            return now-old.t in 0..350L && shift <= A.TRAIL_JUMP_GATE
        }

        fun observe(p: P.RadarTarget, label: String, now: Long): Long? {
            val previous = last
            val pos = Position(now,p.distLat,p.distLong)
            last = pos
            if (label == A.LABEL_CAR) {
                confirmed = null
                returned = false
                byPosition = false
                personRun = 0
                samples.clear()
                return null
            }
            // The original displacement check can be positive for many frames after one jump.
            // Require direct velocity / dynamic evidence for this route to continuous retention.
            if (label != A.LABEL_PERSON || (p.dynProp == 0 &&
                    hypot(p.vrelLong,p.vrelLat) < A.SPEED_STATIC)) personRun = 0
            else if (previous?.t != now) personRun = (personRun + 1).coerceAtMost(3)

            // A standstill keeps its history but never supplies new movement evidence.
            while (samples.isNotEmpty() && now - samples.first.t > 1400L) samples.removeFirst()
            val step = previous == null || hypot(pos.x-previous.x, pos.y-previous.y) >= 0.08
            if (samples.isEmpty() || step) {
                if (samples.peekLast()?.t == now) samples.removeLast()
                samples.addLast(pos)
                while (samples.size > 40) samples.removeFirst()
            }
            val moving = step && samples.size >= 4 && walkingSegment(pos)
            if (personRun >= 3 || moving) {
                confirmed = now
                byPosition = moving
                returned = false
            }
            return if (label == A.LABEL_STATIC) confirmed?.let { now-it } else null
        }

        fun moving(age: Long?) = byPosition && age != null && age < 220

        // Inspect each recent leg independently so turning around cannot cancel a prior leg.
        // Three distinct advances along a stable axis reject a single jump or one-bin jitter.
        private fun walkingSegment(end: Position): Boolean {
            var prev = end
            var advances = 0
            var distance = 0.0
            var dx = 0.0
            var dy = 0.0
            val it = samples.descendingIterator()
            it.next()
            while (it.hasNext()) {
                val start = it.next()
                val sx = prev.x-start.x
                val sy = prev.y-start.y
                val dt = prev.t-start.t
                val jump = hypot(sx,sy)
                if (dt <= 0 || jump > 0.16 + dt * 0.002) break
                if (advances > 0 && sx*dx + sy*dy < -0.001) break
                dx += sx
                dy += sy
                distance += jump
                advances++
                prev = start
                val elapsed = end.t - start.t
                if (advances < 3 || elapsed < 250) continue
                val span = hypot(dx,dy)
                if (span < 0.299 || span < distance * 0.82) continue
                // Repeated diagonal flicker in one coordinate is not walking.
                if (maxOf(abs(dx),abs(dy)) < 0.249) continue
                // Pure angular wander at nearly constant depth needs stronger corroboration.
                if (abs(dy) < 0.199 && (abs(dx) < 0.699 || advances < 4)) continue
                val speed = span * 1000.0 / elapsed
                if (speed >= 0.21 && speed < A.SPEED_PERSON_MAX - 0.0001) return true
            }
            return false
        }
    }

    fun classify(h: ByteArray, parts: Map<Int,ByteArray>, points: List<P.RadarTarget>,
                 labels: Map<Int,Pair<String,Double>>, now: Long): Sample {
        // Retain only a position hypothesis. There is never a synthetic target in an empty scan.
        val next = mutableMapOf<Int,Track>()
        val current = points.associateBy { it.objId }
        lost.removeAll { now-it.t !in 1L..8000L }
        for ((id,track) in tracks) {
            val p = current[id]
            if (p != null && track.follows(p,now)) {
                next[id] = track
            } else {
                track.lastPerson()?.takeIf { now-it.t in 1L..8000L }?.let { lost.add(it) }
            }
        }
        // Discard ambiguous matches in either direction. Do not promote an existing neighbour.
        val options = mutableMapOf<Int,Int>()
        val consumed = mutableSetOf<Position>()
        for (anchor in lost) {
            val candidates = points.filter { hypot(it.distLat-anchor.x,it.distLong-anchor.y) <= radius+1e-8 }
            if (candidates.isEmpty()) continue
            consumed.add(anchor)
            for (p in candidates) {
                val id = p.objId
                val count = if (candidates.size == 1) 1 else 2
                options[id] = (options[id] ?: 0) + count
            }
        }
        lost.removeAll(consumed)
        while (lost.size > 64) lost.removeAt(0)
        val hits = points.map { p ->
            val id = p.objId
            val (label,speed) = labels.getValue(id)
            val track = next[id] ?: Track().also {
                if (options[id] == 1 && label != A.LABEL_CAR) it.reconnect(now)
            }
            next[id] = track
            val age = track.observe(p,label,now)
            Hit(p,parts.getValue(id),label,speed,age,track.moving(age),track.returned)
        }
        tracks = next
        return Sample(P.parseObjStatus(h).measCount,now,h,hits)
    }
}
