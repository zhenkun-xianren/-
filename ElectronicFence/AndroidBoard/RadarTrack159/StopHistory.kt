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

    private class Position(val t: Long, val x: Double, val y: Double, val until:Long = t+8000L,
                           val remaining:Int=2, val proof:ReturnEvidence?=null, val id:Int=-1)
    private class Track {
        private val samples = ArrayDeque<Position>()
        val echoes = EchoHistory()
        var overrideLabel:String?=null
            private set
        private var matchUntil:Long?=null
        private var remaining=2
        private var proof:ReturnEvidence?=null
        private val velocity = VelocityRun()
        // Intermittent Doppler can support an actual walk but cannot latch a stop on its own.
        private val motionTimes = ArrayDeque<Long>()
        private val recentPositions = ArrayDeque<Position>()
        private var unstableUntil: Long? = null
        // Reject abrupt, accumulated changes that pass the per-frame jump check.
        // The distance allowance covers quantisation and small shifts of the reflecting point.
        private fun discontinuity(p: Position): Boolean {
            while (recentPositions.isNotEmpty() && p.t - recentPositions.first.t > 450L)
                recentPositions.removeFirst()
            val impossible = recentPositions.any {
                val dt = p.t - it.t
                dt >= 60L && hypot(p.x-it.x,p.y-it.y) > 0.34 + dt*0.0025
            }
            recentPositions.addLast(p)
            if (impossible) unstableUntil = p.t + 300L
            return unstableUntil?.let { p.t <= it } == true
        }
        private var confirmed: Long? = null
        private var byPosition = false
        private var last: Position? = null
        var returned = false
            private set

        fun lastPerson(): Position? {
            val point=last ?: return null
            if (confirmed == null) return null
            return Position(point.t,point.x,point.y,matchUntil ?: point.t+8000L,remaining,proof,point.id)
        }
        fun reconnect(now:Long, anchor:Position, p:P.RadarTarget) {
            matchUntil=anchor.until
            remaining=anchor.remaining
            // Only bridge brief holes for the same uniquely matched ID. Do not transfer
            // the original motion samples or any vehicle evidence across a gap.
            if (p.objId==anchor.id && now-anchor.t in 1..350L &&
                hypot(p.distLat-anchor.x,p.distLong-anchor.y)<=0.30) proof=anchor.proof
            confirmed = now
            returned = true
            byPosition = false
        }

        fun follows(p: P.RadarTarget, now: Long): Boolean {
            val old = last ?: return false
            val shift = hypot(p.distLat-old.x,p.distLong-old.y)
            return now-old.t in 0..350L && shift <= A.TRAIL_JUMP_GATE
        }

        fun observe(p: P.RadarTarget, label: String, now: Long, vehicle:Boolean): Long? {
            val previous = last
            val pos = Position(now,p.distLat,p.distLong,id=p.objId)
            last = pos
            overrideLabel=null
            val jump = discontinuity(pos)
            if (vehicle || label == A.LABEL_CAR || jump) {
                if (jump && label == A.LABEL_PERSON) overrideLabel=A.LABEL_STATIC
                if (vehicle) {
                    echoes.vehicle(now)
                    overrideLabel=A.LABEL_CAR
                }
                matchUntil=null
                remaining=2
                proof=null
                confirmed = null
                returned = false
                byPosition = false
                velocity.reset()
                motionTimes.clear()
                samples.clear()
                return null
            }
            val drift = echoes.drift(now)
            if (confirmed == null && label == A.LABEL_PERSON && (drift || echoes.stoppedVehicle(now))) {
                overrideLabel = A.LABEL_STATIC
            }
            // A live label is independent of permission to hold or transfer it.
            val sustained = velocity.observe(p, label, now)
            while (motionTimes.isNotEmpty() && now-motionTimes.first > 500L) motionTimes.removeFirst()
            if ((p.dynProp != 0 || hypot(p.vrelLong,p.vrelLat) >= A.SPEED_STATIC)
                    && motionTimes.peekLast() != now) motionTimes.addLast(now)

            // A standstill keeps its history but never supplies new movement evidence.
            while (samples.isNotEmpty() && now - samples.first.t > 1400L) samples.removeFirst()
            val step = previous == null || hypot(pos.x-previous.x, pos.y-previous.y) >= 0.08
            if (samples.isEmpty() || step) {
                if (samples.peekLast()?.t == now) samples.removeLast()
                samples.addLast(pos)
                while (samples.size > 40) samples.removeFirst()
            }
            val moving = !drift && !echoes.stoppedVehicle(now) && step && samples.size >= 4 && walkingSegment(pos)
            if (sustained || moving) {
                confirmed = now
                matchUntil=null
                remaining=2
                proof=null
                byPosition = moving
                returned = false
            }
            // A reappeared track can show a stop again after it resumes moving.
            // A brief pulse must NOT grant a new matching window or reset the return budget.
            if (returned && velocity.repeated) returned = false
            if (returned && matchUntil!=null && remaining>0) {
                if (echoes.hasOverlap() || drift) proof=null
                else {
                    val check=proof?.takeUnless { it.expired(now) } ?: ReturnEvidence(p,now).also {proof=it}
                    if (check.observe(p,now)) {
                        remaining--
                        matchUntil=null
                        proof=null
                    }
                }
            }
            return if (label == A.LABEL_STATIC) confirmed?.let { now-it } else null
        }

        fun moving(age: Long?) = byPosition && age != null && age < 220

        // Inspect each recent leg independently so turning around cannot cancel a prior leg.
        // Three distinct advances along a stable axis reject a single jump or one-bin jitter.
        private fun walkingSegment(end: Position): Boolean {
            val aided = motionTimes.size >= 3 && motionTimes.last - motionTimes.first >= 150L
            val positionOnly = confirmed == null && !aided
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
                // Several tiny monotone bins during a short oscillation can look like a step.
                // Preserve sustained slow/transverse walking when Doppler is quantised to zero.
                if (positionOnly && (advances < 5 || elapsed < 450L ||
                        span < 0.499 || span < distance * 0.88)) continue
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

    // At 25 Hz three reports span only 80 ms. Count distinct measurements AND
    // elapsed time. A direction flag alone cannot grant indefinite retention.
    private class VelocityRun {
        private var first: P.RadarTarget? = null
        private var start = 0L
        private var last = 0L
        private var count = 0
        val repeated get() = count >= 3
        // A background return must move out of its quantisation neighbourhood
        // before Doppler alone can turn it into a new stop / return anchor.
        private var rest: P.RadarTarget? = null
        private var restStart = 0L
        private var background = false
        private fun clearRun() { first = null; count = 0 }
        fun reset() {
            clearRun()
            rest = null
            background = false
        }

        fun observe(p: P.RadarTarget, label: String, now: Long): Boolean {
            val speed = hypot(p.vrelLat, p.vrelLong)
            val origin = rest
            if (origin != null && hypot(p.distLat-origin.distLat, p.distLong-origin.distLong) >= 0.199) {
                rest = null
                background = false
            }
            if (label != A.LABEL_PERSON || speed < A.SPEED_STATIC) {
                clearRun()
                if (speed < 0.01 && p.dynProp == 0 && label == A.LABEL_STATIC) {
                    if (rest == null) {
                        rest = p
                        restStart = now
                    } else if (now - restStart >= 600L) background = true
                } else if (!background) rest = null
                return false
            }
            if (!background) rest = null
            val a = first
            if (a == null || now - last !in 0..200L ||
                a.vrelLat*p.vrelLat + a.vrelLong*p.vrelLong <= 0.0) {
                first = p
                start = now
                last = now
                count = 1
                return false
            }
            if (now == last) return false
            last = now
            count = (count + 1).coerceAtMost(3)
            return !background && repeated && now - start >= 200L
        }
    }

    fun classify(h: ByteArray, parts: Map<Int,ByteArray>, points: List<P.RadarTarget>,
                 labels: Map<Int,Pair<String,Double>>, now: Long): Sample {
        // Retain only a position hypothesis. There is never a synthetic target in an empty scan.
        val next = mutableMapOf<Int,Track>()
        val current = points.associateBy { it.objId }
        lost.removeAll { now<=it.t || now>it.until }
        for ((id,track) in tracks) {
            val p = current[id]
            if (p != null && track.follows(p,now)) {
                next[id] = track
            } else {
                track.lastPerson()?.takeIf { now>it.t && now<=it.until }?.let { lost.add(it) }
            }
        }
        // Discard ambiguous matches in either direction. Do not promote an existing neighbour.
        val options = mutableMapOf<Int,Int>()
        val anchors=mutableMapOf<Int,Position>()
        val consumed = mutableSetOf<Position>()
        for (anchor in lost) {
            val candidates = points.filter { hypot(it.distLat-anchor.x,it.distLong-anchor.y) <= radius+1e-8 }
            if (candidates.isEmpty()) continue
            consumed.add(anchor)
            for (p in candidates) {
                val id = p.objId
                val count = if (candidates.size == 1) 1 else 2
                anchors[id]=anchor
                options[id] = (options[id] ?: 0) + count
            }
        }
        lost.removeAll(consumed)
        while (lost.size > 64) lost.removeAt(0)
        val starts=mutableMapOf<Int,P.RadarTarget>()
        for (p in points) {
            val track=next.getOrPut(p.objId) { Track() }
            track.echoes.append(p,now,points)
            if (points.size>=3) track.echoes.consistentStart(now)?.let { starts[p.objId]=it }
        }
        val vehicles=vehicleIds(points,starts)
        val hits = points.map { p ->
            val id=p.objId
            val (label,speed)=labels.getValue(id)
            val track=next.getValue(id)
            if (options[id]==1 && tracks[id] !== track && label!=A.LABEL_CAR && id !in vehicles)
                track.reconnect(now,anchors.getValue(id),p)
            val age=track.observe(p,label,now,id in vehicles)
            Hit(p,parts.getValue(id),label,speed,age,track.moving(age),track.returned,track.overrideLabel)
        }
        tracks = next
        return Sample(P.parseObjStatus(h).measCount,now,h,hits)
    }
}
