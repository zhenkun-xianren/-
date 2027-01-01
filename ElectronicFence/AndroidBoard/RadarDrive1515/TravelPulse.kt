package com.sr71.observer

import java.util.ArrayDeque
import kotlin.math.abs

/** Longitudinal component of vehicle motion from independent Doppler measurements.
 * The position fit may reverse during a turn if a reflection jumps on a wall.
 * Track one signed vote per direction per completed scan, not one per target.
 * Null means no usable estimate, never zero speed. */
internal class TravelPulse {
    private class History {
        private val votes=ArrayDeque<Pair<Long,Double>>()
        var at:Long?=null
        var seq=-1
        fun push(t:Long,n:Int,values:List<Double>) {
            val previous=at
            if(previous!=null && (t-previous !in 1L..200L || ((n-seq) and 65535)!=1)) votes.clear()
            at=t; seq=n
            while(votes.isNotEmpty() && t-votes.first.first>720L) votes.removeFirst()
            if(values.isEmpty()) return
            val sorted=values.sorted()
            // Do not let two simultaneous opposite directions manufacture a vote.
            if(sorted.first()*sorted.last()<=0.0 || sorted.last()-sorted.first()>0.55) return
            votes.addLast(t to sorted[sorted.size/2])
        }
        fun estimate(now:Long):Double? {
            if(at?.let { now-it in 0L..160L }!=true || votes.size<5 ||
                now-votes.last.first>180L || votes.last.first-votes.first.first<240L) return null
            val med=votes.map { it.second }.sorted()[votes.size/2]
            if(votes.count { abs(it.second-med)<=0.26 }*4<votes.size*3 ||
                abs(votes.last.second-med)>0.26) return null
            return med
        }
    }
    private val lanes=Array(5){ History() }
    fun reset(sid:Int) { lanes[sid]=History() }
    fun update(sid:Int,s:Sample) {
        val values=s.hits.mapNotNull { h ->
            val p=h.target
            val f=Vec(p.distLong,p.distLat).body(sid).f
            if(p.distLong<=0.25 || p.range<0.4 || abs(f)<0.38*p.range ||
                abs(p.vrelLat)>0.26 || abs(p.speed)<0.14) return@mapNotNull null
            (-p.speed*p.range/f).takeIf { abs(it) in 0.2..2.5 }
        }
        lanes[sid].push(s.time,s.seq,values)
    }
    data class Cue(val forward:Double,val views:Int)
    fun independent(sid:Int,t:Long):Cue? {
        val others=(1..4).filter { it!=sid }.mapNotNull { k ->
            lanes[k].estimate(t)?.let { k to it }
        }
        if(others.isEmpty())return null
        val speeds=others.map { it.second }
        if(speeds.maxOrNull()!!-speeds.minOrNull()!!>0.42) return null
        if(others.size<2 && (sid>2 || others.single().first>2)) return null
        return Cue(speeds.average(),others.size)
    }
}
