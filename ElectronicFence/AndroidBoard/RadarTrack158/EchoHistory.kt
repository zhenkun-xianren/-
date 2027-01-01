package com.sr71.observer

import com.sr71.radar.Sr71Analysis as A
import com.sr71.radar.Sr71Protocol.RadarTarget
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.hypot

/** Per-track observation only. No learned site geometry, IDs or absolute RCS cutoffs. */
internal class EchoHistory {
    private class Echo(val t:Long, val p:RadarTarget, val duplicate:Boolean)
    private val recent = ArrayDeque<Echo>()
    private var lastVehicle:Long? = null
    private var lastDrift:Long? = null

    fun append(p: RadarTarget, now:Long, neighbours:List<RadarTarget>) {
        while (recent.isNotEmpty() && now-recent.first.t > 1400L) recent.removeFirst()
        if (recent.peekLast()?.t == now) recent.removeLast()
        val overlap = p.atRest() && neighbours.any { q ->
            q.objId != p.objId && q.atRest() && p.rcs > -64 && q.rcs > -64 &&
            abs(q.rcs-p.rcs) <= 1.5 && p.distance(q) <= 0.65
        }
        recent.addLast(Echo(now,p,overlap))
        while (recent.size>64) recent.removeFirst()
    }

    // A fast angular shift can appear to be walking even with no measured movement.
    // A sustained walk or measured velocity can still establish a track.
    fun drift(now:Long):Boolean {
        val p = recent.last.p
        if (!p.atRest()) { lastDrift=null; return false }
        var low = p.rcs
        var high = p.rcs
        var overlap = false
        var shift = 0.0
        var lateral = false
        var duration = 0L
        val iterator=recent.descendingIterator()
        while (iterator.hasNext()) {
            val e=iterator.next()
            if (!e.p.atRest()) {
                // The radar may quantise the last steps of a real walk to zero speed.
                if (now-e.t <= 500 && (e.p.dynProp!=0 || hypot(e.p.vrelLat,e.p.vrelLong)>=A.SPEED_STATIC)) {
                    lastDrift=null
                    return false
                }
                break
            }
            low=minOf(low,e.p.rcs)
            high=maxOf(high,e.p.rcs)
            overlap=overlap || e.duplicate
            val d=p.distance(e.p)
            if (d>shift) {
                shift=d
                lateral=abs(p.distLat-e.p.distLat) > abs(p.distLong-e.p.distLong)
            }
            duration=now-e.t
        }
        val flat = low > -64 && high-low <= 1.0
        val sustained = duration >= 700 && shift >= 1.0
        if (sustained) { lastDrift=null;return false }
        // Match the walking segment's 0.3 m minimum. One or two 0.1 m bins of jitter
        // cannot start a walk, and must not erase the evidence for an existing stop.
        if (shift >= 0.299 && ((overlap && high-low <= 2.0) || (flat && lateral))) lastDrift=now
        return lastDrift?.let { now-it in 0..350L } == true
    }

    fun hasOverlap() = recent.last.duplicate

    fun vehicle(now:Long) { lastVehicle=now }
    fun stoppedVehicle(now:Long):Boolean = recent.last.p.atRest() &&
        lastVehicle?.let { now-it in 0..1000L } == true

    // Check displacement, velocity and echo stability over the SAME time interval.
    fun consistentStart(now:Long):RadarTarget? {
        val end=recent.last.p
        val speed=hypot(end.vrelLat,end.vrelLong)
        if (speed < A.SPEED_STATIC || speed >= A.SPEED_PERSON_MAX || end.rcs <= -64) return null
        var count=0
        var low=end.rcs
        var high=end.rcs
        val iterator=recent.descendingIterator()
        while(iterator.hasNext()) {
            val e=iterator.next()
            val q=e.p
            low=minOf(low,q.rcs)
            high=maxOf(high,q.rcs)
            if (q.rcs <= -64 || high-low>2.0 || q.speedDifference(end)>0.26) return null
            val dt=(now-e.t)*0.001
            val err=hypot(end.distLat-q.distLat-end.vrelLat*dt,end.distLong-q.distLong-end.vrelLong*dt)
            if (err>0.18) return null
            if (++count >= 4 && dt>=0.24 && end.distance(q)>=0.19) return q
        }
        return null
    }
}

private fun RadarTarget.distance(q:RadarTarget)=hypot(distLat-q.distLat,distLong-q.distLong)
private fun RadarTarget.speedDifference(q:RadarTarget)=hypot(vrelLat-q.vrelLat,vrelLong-q.vrelLong)
private fun RadarTarget.atRest()=dynProp==0 && hypot(vrelLat,vrelLong)<0.01

/** Conservative positive evidence for a wide, rigid, low-speed object on one radar. */
internal fun vehicleIds(points:List<RadarTarget>, starts:Map<Int,RadarTarget>):Set<Int> {
    if (starts.size<3) return emptySet()
    val cars=mutableSetOf<Int>()
    for (c in points) {
        val old=starts[c.objId] ?: continue
        val v=hypot(c.vrelLat,c.vrelLong)
        val ux=c.vrelLat/v
        val uy=c.vrelLong/v
        var lo=0.0
        var hi=0.0
        val members=mutableListOf(c.objId)
        for (p in points) {
            if (p.objId==c.objId || p.speedDifference(c)>0.26) continue
            val a=starts[p.objId] ?: continue
            val x=p.distLat-c.distLat
            val y=p.distLong-c.distLong
            if (hypot(x,y)>A.CLUSTER_GAP || abs(x*ux+y*uy)>0.45) continue
            if (hypot(x-(a.distLat-old.distLat),y-(a.distLong-old.distLong))>0.16) continue
            val offset=x*uy-y*ux
            if (abs(offset)<0.30) continue
            lo=minOf(lo,offset)
            hi=maxOf(hi,offset)
            members.add(p.objId)
        }
        if (lo<0 && hi>0 && hi-lo >= 1.35) cars.addAll(members)
    }
    return cars
}

// Only an already matched return can earn another short matching window.
// This summary is never used to classify a new target, revive motion or emit missing points.
internal class ReturnEvidence(private val first:RadarTarget, private val start:Long) {
    private var samples=0
    private var shifted=0
    private var changed=0
    private var recovered=false
    private var last=Long.MIN_VALUE
    fun observe(p:RadarTarget, now:Long):Boolean {
        if (now<=last || now-start !in 0..1400L || first.rcs<=-64 || p.rcs<=-64) return false
        last=now
        samples++
        if (first.distance(p)>=0.099) shifted++
        if (abs(first.rcs-p.rcs)>=1.0) changed++
        else if (changed>=2) recovered=true
        return samples>=6 && now-start>=400 && shifted>=2 && recovered
    }
    fun expired(now:Long) = now-start !in 0..1400L
}
