package com.sr71.observer

import com.sr71.radar.Sr71Analysis as A
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.hypot

/**
 * JVM replay only. A reflector compatible with the motion of the vehicle may
 * also be a stationary person. A rejection is a hypothesis, not a class label.
 */
internal class RoadStudy(private val residualOnly:Boolean) {
    internal enum class Decision { KEEP, CONFLICT, SHORT, COMMON, WEAK, PENDING }
    private data class Dot(val at:Long,val x:Double,val y:Double,val d:Double,
                           val v:Double,val dynamic:Boolean)
    private class Trail {
        val points=ArrayDeque<Dot>()
        var clearSince:Long?=null
        var conflictSince:Long?=null
        var confirmedAt:Long?=null
        fun reject(reason:Decision):Decision {
            clearSince=null
            return reason
        }
    }
    private class View {
        var at:Long?=null
        var seq=0
        var tracks=emptyMap<Int,Trail>()
        val votes=ArrayDeque<Pair<Long,Double>>()

        fun otherSpeed(now:Long):Double? {
            while(votes.isNotEmpty() && now-votes.first.first>900L) votes.removeFirst()
            if(at?.let { now-it in 0L..160L }!=true || votes.size<4 ||
                now-votes.last.first>360L || votes.last.first-votes.first.first<120L) return null
            val values=votes.map { it.second }.sorted()
            val mid=medianSorted(values)
            if(values.count { abs(it-mid)<=0.30 }*3<values.size*2) return null
            return mid
        }
    }
    private val views=Array(5){ View() }
    fun reset(sid:Int) { views[sid]=View() }

    private fun decide(tr:Trail, h:Hit, axis:Double, others:List<Double>, driving:Boolean):Decision {
        val q=tr.points
        val t=h.target
        val p=q.last
        val dt=(p.at-q.first.at)*0.001
        val delta=p.d-q.first.d
        val predicted=q.sumOf { it.v }/q.size*dt
        val opposed=dt>=0.32 && q.size>=5 && abs(predicted)>=0.10 &&
            delta*predicted<0.0 && abs(delta)>=0.12 && abs(delta-predicted)>0.18+dt*0.12
        if(!driving || !opposed) tr.conflictSince=null
        else if(tr.conflictSince==null) tr.conflictSince=p.at
        if(!driving || h.trial(TRACK_CONTINUOUS)!=A.LABEL_PERSON || t.range<0.4 ||
            abs(t.vrelLat)>=0.25 || abs(t.vrelLong)>=1.0) return tr.reject(Decision.KEEP)

        // Protect fast transverse tracks, including position-only crossings.
        val recent=q.first { p.at-it.at<=560L }
        val span=(p.at-recent.at)*0.001
        val dx=p.x-recent.x
        val dy=p.y-recent.y
        val transverse=abs(dx*p.y-dy*p.x)/p.d
        if(span>=0.24 && transverse>=0.60*span &&
            (h.positionMotion || abs(t.speed)<0.30) &&
            abs(p.d-recent.d-t.speed*span)<=0.19 &&
            q.all { a ->
                val u=(a.at-recent.at)*0.001/span
                u<0 || hypot(a.x-recent.x-u*dx,a.y-recent.y-u*dy)<=0.16
            }) return tr.reject(Decision.KEEP)

        if(!residualOnly) {
            // Missing evidence and common motion do not invalidate a hit in this comparison.
            return if(tr.conflictSince?.let { p.at-it>=120L }==true) Decision.CONFLICT else Decision.KEEP
        }
        if(dt<0.32 || q.size<5) return tr.reject(Decision.SHORT)
        if(abs(delta-predicted)>0.15+0.12*dt || delta*p.v<0.0)
            return tr.reject(Decision.CONFLICT)
        // Only signed estimates from other views can explain this observation.
        if(abs(axis)>=0.30 && others.isNotEmpty() &&
            others.maxOrNull()!!-others.minOrNull()!!<=0.50 &&
            abs(p.v+others.average()*axis)<=0.26) return tr.reject(Decision.COMMON)
        if(!p.dynamic && q.count { it.dynamic }<4 && abs(delta)<0.15)
            return tr.reject(Decision.WEAK)
        if(tr.clearSince==null) tr.clearSince=p.at
        return if(p.at-tr.clearSince!!>=160L) Decision.KEEP else Decision.PENDING
    }

    fun process(sid:Int,s:Sample,driving:Boolean):Sample {
        val now=s.time
        val old=views[sid]
        if(old.at?.let { now-it !in 1L..200L || ((s.seq-old.seq) and 65535)!=1 }==true) reset(sid)
        val v=views[sid]
        v.at=now
        v.seq=s.seq
        val others=(1..4).filter { it!=sid }.mapNotNull { views[it].otherSpeed(now) }
        val next=mutableMapOf<Int,Trail>()
        val estimates=mutableListOf<Double>()
        val hits=s.hits.map { h ->
            val t=h.target
            if(t.range<0.4 || t.distLong<0.25 || abs(t.distLat)>t.distLong*1.74+0.05) return@map h
            val axis=Vec(t.distLong,t.distLat).body(sid).f/t.range
            val point=Dot(now,t.distLat,t.distLong,t.range,t.speed,t.dynProp!=0)
            if(abs(axis)>=0.30 && abs(point.v)>=0.125 && abs(t.vrelLat)<=0.25) {
                val speed=-point.v/axis
                if(abs(speed) in 0.18..2.30) estimates.add(speed)
            }
            val tr=v.tracks[h.id]?.takeIf {
                val prev=it.points.last
                hypot(point.x-prev.x,point.y-prev.y)<=0.55
            } ?: Trail()
            next[h.id]=tr
            val q=tr.points
            q.addLast(point)
            while(now-q.first.at>900L) q.removeFirst()
            val reason=decide(tr,h,axis,others,driving)
            if(reason==Decision.KEEP) {
                if(h.trial(TRACK_CONTINUOUS)==A.LABEL_PERSON) tr.confirmedAt=now
                return@map h
            }
            // Keep an established hypothesis for one evidence window on the
            // SAME continuous track. Protected samples cannot extend the window.
            if(residualOnly && tr.confirmedAt?.let { now-it in 0L..900L }==true) return@map h
            if(java.lang.Boolean.getBoolean("study.trace")) {
                println("decision,$now,$sid,${s.seq},${h.id},$reason")
            }
            h.copy(stopped=null,returned=false,positionMotion=false,displayOverride=A.LABEL_STATIC)
        }
        v.tracks=next
        while(v.votes.isNotEmpty() && now-v.votes.first.first>900L) v.votes.removeFirst()
        if(estimates.isNotEmpty()) {
            estimates.sort()
            // Never let the faster of two reflections win by sorting order.
            if(estimates.first()*estimates.last()>0 && estimates.last()-estimates.first()<=0.55)
                v.votes.addLast(now to medianSorted(estimates))
        }
        return s.copy(hits=hits)
    }
    companion object {
        private fun medianSorted(v:List<Double>)=(v[(v.size-1)/2]+v[v.size/2])*0.5
    }
}
