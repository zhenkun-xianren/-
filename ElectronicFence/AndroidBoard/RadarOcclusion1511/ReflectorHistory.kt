package com.sr71.observer

import com.sr71.radar.Sr71Analysis as A
import com.sr71.radar.Sr71Protocol.RadarTarget
import kotlin.math.abs
import kotlin.math.hypot

/**
 * One per stationary-radar observer, never persisted. Remember only previously
 * unclaimed stationary returns. A remembered point cannot generate a target.
 */
internal class ReflectorHistory {
    private class Return(val x:Double, val y:Double, val rcs:Double, var seen:Long) {
        fun near(p:RadarTarget) = hypot(x-p.distLat,y-p.distLong) <= 0.16
        fun matches(p:RadarTarget) = near(p) && abs(p.rcs-rcs) <= 1.5
    }

    private class Candidate(p:RadarTarget, val start:Long) {
        private val origin = Return(p.distLat,p.distLong,p.rcs,start)
        var last=start
        var count=1
        var x=p.distLat
        var y=p.distLong
        var rcs=p.rcs
        fun add(p:RadarTarget, now:Long):Boolean {
            if (now-last !in 1L..200L || !origin.matches(p)) return false
            last=now
            count++
            x+=(p.distLat-x)/count
            y+=(p.distLong-y)/count
            rcs+=(p.rcs-rcs)/count
            return true
        }
    }

    private val known=mutableListOf<Return>()
    private val learning=mutableMapOf<Int,Candidate>()
    private var previousTime:Long?=null

    fun begin(now:Long) {
        val last=previousTime
        if (last!=null && now-last !in 0L..2500L) {
            known.clear()
            learning.clear()
        }
        previousTime=now
        known.removeAll { now-it.seen !in 0L..10000L }
    }

    private fun stationary(p:RadarTarget) = p.dynProp==0 && p.rcs > -64 &&
        hypot(p.vrelLat,p.vrelLong) < 0.01

    fun learn(hits:List<Hit>, now:Long) {
        val present=mutableSetOf<Int>()
        for (hit in hits) {
            val p=hit.target
            if (!stationary(p) || hit.base!=A.LABEL_STATIC || hit.stopped!=null ||
                hit.returned || hit.displayOverride!=null) continue
            // A confirmed stop is never learned as background, even when the UI hold is disabled.
            if (hits.any { it.id!=hit.id &&
                    hypot(it.target.distLat-p.distLat,it.target.distLong-p.distLong) <= 0.20 }) continue
            val existing=known.singleOrNull { it.matches(p) }
            if (existing!=null) {
                existing.seen=now
                continue
            }
            present.add(hit.id)
            val run=learning[hit.id]
            if (run==null || !run.add(p,now)) {
                learning[hit.id]=Candidate(p,now)
            } else if (run.count>=12 && now-run.start>=1500L) {
                if (known.size>=128) known.removeAt(known.indices.minByOrNull { known[it].seen }!!)
                known.add(Return(run.x,run.y,run.rcs,now))
                learning.remove(hit.id)
            }
        }
        learning.keys.retainAll(present)
    }

    /**
     * Veto a hand-off only at the instant an old stationary echo returns behind
     * a nearer person. Use depth and transverse offset in the reflector's own ray.
     * Do not apply a blanket timeout, suppress a moving return or block a whole area.
     */
    fun restored(p:RadarTarget, priorX:Double, priorY:Double, priorTime:Long,
                 points:List<RadarTarget>):Boolean {
        if (!stationary(p)) return false
        val fixed=known.singleOrNull { it.matches(p) } ?: return false
        if (fixed.seen>=priorTime) return false
        if (points.any { it.objId!=p.objId && fixed.near(it) }) return false
        val range=hypot(fixed.x,fixed.y)
        if (range<=0.0) return false
        val dx=fixed.x-priorX
        val dy=fixed.y-priorY
        val depth=(dx*fixed.x+dy*fixed.y)/range
        val cross=abs(dx*fixed.y-dy*fixed.x)/range
        return depth>=0.20 && cross<=0.45 &&
            hypot(p.distLat-priorX,p.distLong-priorY)>=0.20
    }
}
