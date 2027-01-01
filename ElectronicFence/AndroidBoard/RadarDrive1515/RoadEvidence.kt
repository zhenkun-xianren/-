package com.sr71.observer

import com.sr71.radar.Sr71Analysis as A
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.hypot

// Work only on complete measurements. Never synthesize a target or modify a base label.
// Coordinates are (forward,right) in the same mounting convention as MotionEstimator.
internal class RoadEvidence {
    private data class Point(val t:Long, val p:Vec, val radial:Double)
    private data class Flow(val sid:Int,val p:Vec,val v:Vec,val radial:Double,val error:Double) {
        val moving get() = v.norm in 0.32..3.0 && error<=0.24
        fun projection(u:Vec) = (u.f*p.f+u.r*p.r)/p.norm
    }
    private class Track {
        val pts=ArrayDeque<Point>()
        var lastIndependent:Long?=null
        var evidenceStart:Long?=null
        var matchStart:Long?=null
        var alignedSince:Long?=null
        var alignedAt:Long?=null
        var distinctStart:Long?=null
        var lastDistinct:Long?=null
        var lastCarried:Long?=null
        var filtered=false

        fun push(sid:Int,h:Hit,now:Long):Flow? {
            val t=h.target
            val p=Vec(t.distLong,t.distLat).body(sid)
            pts.addLast(Point(now,p,t.speed))
            while(pts.size>24 || now-pts.first.t>640L) pts.removeFirst()
            if(pts.size<4 || now-pts.first.t<280L || p.norm<0.4) return null
            var st=0.0; var sf=0.0; var sr=0.0; var sd=0.0
            for(q in pts) {
                st+=(q.t-now)*0.001; sf+=q.p.f; sr+=q.p.r; sd+=q.radial
            }
            val n=pts.size
            val mt=st/n
            val mean=Vec(sf/n,sr/n)
            var tt=0.0; var tf=0.0; var tr=0.0
            for(q in pts) {
                val dt=(q.t-now)*0.001-mt
                tt+=dt*dt; tf+=dt*(q.p.f-mean.f); tr+=dt*(q.p.r-mean.r)
            }
            val v=Vec(tf/tt,tr/tt)
            var error=0.0
            for(q in pts) {
                val dt=(q.t-now)*0.001-mt
                error=maxOf(error,(q.p-mean-Vec(v.f*dt,v.r*dt)).norm)
            }
            return Flow(sid,mean,v,sd/n,error)
        }
    }
    private class Lane {
        var at=-1L
        var seq=-1
        var tracks=emptyMap<Int,Track>()
        var flows=emptyMap<Int,Flow>()
        var drift:Long?=null
        var lastDrive:Long?=null
        private val votes=ArrayDeque<Pair<Long,Double>>()
        var forward:Double?=null
        fun update(sid:Int,s:Sample) {
            if(at>=0 && (s.time-at !in 1L..200L || ((s.seq-seq) and 65535)!=1)) {
                tracks=emptyMap(); drift=null; votes.clear()
            }
            at=s.time; seq=s.seq
            val next=mutableMapOf<Int,Track>()
            val motion=mutableMapOf<Int,Flow>()
            for(h in s.hits) {
                val t=h.target
                if(t.distLong<0.25 || abs(t.distLat)>t.distLong*1.74+0.05)continue
                val pos=Vec(t.distLong,t.distLat).body(sid)
                val tr=tracks[h.id]?.takeIf { (pos-it.pts.last.p).norm<=0.55 } ?: Track()
                tr.push(sid,h,at)?.let { motion[h.id]=it }
                next[h.id]=tr
            }
            tracks=next
            flows=motion
            if(motion.values.any { it.moving }) drift=at
            // Project radial speed onto the forward axis only at useful bearings.
            // One vote per lane per scan, independent of the number of reflections.
            val speeds=motion.values.mapNotNull { q ->
                if(abs(q.p.f)<0.30*q.p.norm || abs(q.radial)<0.13 || q.error>0.25) null
                else (-q.radial*q.p.norm/q.p.f).takeIf { abs(it) in 0.2..2.6 }
            }.sorted()
            if(speeds.isNotEmpty())votes.addLast(at to speeds[speeds.size/2])
            while(votes.isNotEmpty() && at-votes.first.first>650L)votes.removeFirst()
            forward=null
            if(votes.size>=4 && votes.last.first-votes.first.first>=140L &&
                at-votes.last.first<=220L) {
                val median=votes.map { it.second }.sorted()[votes.size/2]
                if(votes.count { abs(it.second-median)<=0.22 }*3>=votes.size*2) forward=median
            }
        }
    }
    private val lanes=Array(5) { Lane() }
    private val pulse=TravelPulse()
    private var since:Long?=null
    private var last:Long?=null
    private var lastFrame:Long?=null
    private var supported:Long?=null

    fun reset(sid:Int) {
        lanes[sid]=Lane()
        pulse.reset(sid)
        since=null; last=null; supported=null
    }

    // Fit translation and a signed rotation from OTHER directions. Translation cancels
    // in a pair difference. Do not infer an exact steering angle from uncalibrated mounts.
    private data class Model(val b:Vec,val w:Double) {
        fun at(p:Vec)=b+p.spin(w)
    }
    private fun model(others:List<Flow>):Model? {
        var best:Model?=null
        var top=0.0
        for(i in others.indices) for(j in i+1 until others.size) {
            val a=others[i]; val b=others[j]
            if(a.sid==b.sid || !(a.moving || b.moving))continue
            val d=b.p-a.p
            if(d.norm<2.0) continue
            val dv=b.v-a.v
            val w=(d.f*dv.r-d.r*dv.f)/(d.norm*d.norm)
            if(abs(w)>0.65 || (dv-d.spin(w)).norm>0.50) continue
            val u=(a.v-a.p.spin(w))+(b.v-b.p.spin(w))
            val translation=Vec(u.f/2,u.r/2)
            if(translation.norm>2.6 || abs(translation.r)>0.32+abs(w)*1.8 ||
                (abs(translation.f)<0.25 && abs(w)<0.085)) continue
            val m=Model(translation,w)
            val scores=DoubleArray(5)
            for(q in others) {
                val fit=m.at(q.p)
                val err=(q.v-fit).norm
                val rad=abs(q.projection(fit)-q.radial)
                if(err>0.47 || rad>0.55) continue
                scores[q.sid]=maxOf(scores[q.sid],1.0-err*0.7-rad*0.4)
            }
            if(scores.count{it>0.0}<2) continue
            if(scores.sum()>top) { best=m;top=scores.sum() }
        }
        return best
    }

    private fun speed(dirs:List<Int>):Double? {
        val v=dirs.mapNotNull { lanes[it].forward }.sorted()
        if(v.size<2 || v.last()-v.first()>0.40) return null
        return v.average().takeIf { abs(it)>=0.30 }
    }

    // Infer whether old 'stop/return' anchors in sensor coordinates are usable.
    // Three independent moving views, sustained in time, are required. A single
    // pedestrian, many hits in one lane or an old snapshot cannot start this mode.
    fun process(sid:Int,s:Sample):Sample {
        val now=s.time
        if(lastFrame?.let { now-it !in 0L..200L }==true) for(i in 1..4) reset(i)
        lastFrame=now
        val lane=lanes[sid]
        lane.update(sid,s)
        pulse.update(sid,s)
        val fresh=(1..4).filter { lanes[it].at>=0 && now-lanes[it].at in 0L..160L }
        if(fresh.size<3) {
            since=null; last=null; supported=null
            for(tr in lane.tracks.values) {
                tr.matchStart=null; tr.evidenceStart=null; tr.alignedAt=null; tr.alignedSince=null
                tr.distinctStart=null; tr.lastCarried=null
            }
            return s
        }
        val moving=fresh.filter { lanes[it].drift?.let { t -> now-t in 0L..700L }==true }
        val peers=fresh.filter { it!=sid }
        val others=peers.flatMap { k ->
            lanes[k].flows.values.filter { it.error<=0.22 && it.v.norm<=3.0 }
                .sortedBy { it.error }.take(5)
        }
        val bg=if(moving.size>=2)model(others) else null
        val speed=speed(peers)
        if(moving.size>=3 && (bg!=null || speed!=null)) supported=now
        if(moving.size>=3) {
            if(since==null) since=now
            if(now-since!!>=200L && supported?.let { now-it<=750L }==true) last=now
        } else since=null
        val driving=last?.let { now-it in 0L..900L }==true && moving.size>=2
        if(driving)lane.lastDrive=now
        val changedView=lane.lastDrive?.let { now-it in 0L..8000L }==true
        if(!changedView) {
            // Do not discard a walking person established just before the vehicle starts.
            for(h in s.hits) {
                val tr=lane.tracks[h.id] ?: continue
                if(h.trial(TRACK_CONTINUOUS)==A.LABEL_PERSON && h.stopped!=null &&
                    !h.returned && h.stopped>=200L) {
                    tr.lastIndependent=now
                    tr.lastDistinct=now
                }
            }
            return s
        }
        val cue=if(driving) pulse.independent(sid,now) else null
        val hits=s.hits.map { h ->
            val tr=lane.tracks[h.id] ?: return@map h
            val flow=lane.flows[h.id]
            val t=h.target
            val expected=if(flow!=null) bg?.at(flow.p) else null
            val residual=if(expected!=null && flow!=null) (flow.v-expected).norm else null
            val rigid=flow!=null && expected!=null && expected.norm>=0.25 &&
                residual!=null && residual<=0.36 && flow.error<=0.18 &&
                abs(flow.projection(expected)-flow.radial)<=0.32 &&
                abs(t.speed-flow.radial)<=0.30 && (abs(t.vrelLat)<0.30 ||
                    (Vec(t.vrelLong,t.vrelLat).body(sid)-expected).norm<=0.40)
            // Rotation around the sensor does not contribute radial speed. Permit
            // small mounting offsets, but veto coherent cross-traffic or a reversal.
            val radial=flow!=null && speed!=null && abs(flow.p.f)>=0.30*flow.p.norm &&
                abs(flow.radial)>=0.15 && abs(flow.radial+speed*flow.p.f/flow.p.norm)<=0.21 &&
                abs(flow.radial-t.speed)<=0.21 && abs(t.vrelLat)<0.30 &&
                flow.error<=0.22 && abs(flow.projection(flow.v)-flow.radial)<=0.34 &&
                (residual ?: (flow.v+Vec(speed,0.0)).norm)<=0.50
            // A single opposing axial radar may disprove a spurious independent leg,
            // but it cannot remove a direct person reading. Check velocity, bearing,
            // and the measured change of range rather than comparing speed alone.
            val aligned=cue!=null && flow!=null && flow.error<=0.19 &&
                abs(t.vrelLat)<0.30 && abs(flow.p.f)>=0.55*flow.p.norm &&
                abs(flow.radial+cue.forward*flow.p.f/flow.p.norm)<=0.34 &&
                abs(flow.v.f+cue.forward)<=0.36 && abs(flow.v.r)<=0.60 &&
                abs(flow.projection(flow.v)-flow.radial)<=0.32 &&
                abs(t.speed-flow.radial)<=0.30
            if(!aligned)tr.alignedSince=null
            else if(tr.alignedSince==null)tr.alignedSince=now
            if(tr.alignedSince?.let { now-it>=300L }==true)tr.alignedAt=now
            val carried=driving && tr.alignedAt?.let { now-it in 0L..800L }==true &&
                flow!=null && abs(flow.v.r)<=0.65 && flow.v.norm<=0.80 &&
                abs(t.vrelLat)<0.30 && abs(t.speed)<0.65
            if(carried) tr.lastCarried=now
            val follows=driving && (rigid || radial)
            // Short agreements with the background are common in turns. A measured
            // pedestrian label needs uninterrupted agreement, not one matching fit.
            if(!follows)tr.matchStart=null
            else if(tr.matchStart==null) tr.matchStart=now
            val confirmed=tr.matchStart?.let { now-it>=300L }==true
            // Keep direct Doppler evidence unless a separate background fit explains
            // it. Require a sustained, coherent leg for pure angular motion.
            val direct=t.dynProp!=0 || hypot(t.vrelLong,t.vrelLat)>=A.SPEED_STATIC
            val leg=flow!=null && flow.error<=0.13 && flow.v.norm in 0.35..2.4 &&
                abs(flow.projection(flow.v)-flow.radial)<=0.32 &&
                (if(residual==null) flow.v.norm>=0.55 else residual>=0.50)
            val strong=abs(t.vrelLat)>=0.50 || abs(t.speed)>=1.1 ||
                (flow!=null && expected!=null && abs(t.speed-flow.projection(expected))>0.50)
            val qualifying=!follows && (leg || direct && (!driving || strong))
            if(qualifying) {
                if(tr.evidenceStart==null)tr.evidenceStart=now
                if(now-tr.evidenceStart!!>=if(direct)200L else 360L) {
                    tr.lastIndependent=now
                    tr.filtered=false
                }
            } else tr.evidenceStart=null
            // Keep the 1.5.14 timeline above for all direct measurements. Only a
            // weak inherited label can consult this independent-motion timeline.
            if(qualifying && !aligned && !carried) {
                if(tr.distinctStart==null)tr.distinctStart=now
                if(now-tr.distinctStart!!>=if(direct)200L else 360L)tr.lastDistinct=now
            } else tr.distinctStart=null
            val weak=driving && !direct && h.base==A.LABEL_STATIC &&
                tr.lastCarried?.let { now-it in 0L..3000L }==true
            // A single erratic background fit must not re-arm a previously rejected
            // slow first-order displacement. Keep real cross-traffic and direct hits.
            val coasting=weak && flow!=null && abs(flow.v.r)<=0.35 && flow.v.norm<=0.55
            val protection=if(weak)tr.lastDistinct else tr.lastIndependent
            if(protection?.let { now-it<=3000L }==true ||
                leg && h.positionMotion && !(weak && (carried || coasting))) return@map h
            // An anchor memorised in a moving sensor frame is not a world position.
            // Never carry it across an ID change. Do not ban a fresh stationary walk.
            // A displacement generated from the same rejected return is not new
            // evidence. A consistent leg (including transverse walking) breaks the lock.
            val inherited=h.base==A.LABEL_STATIC && !direct &&
                (h.returned || driving || tr.filtered)
            if(h.trial(TRACK_CONTINUOUS)!=A.LABEL_PERSON || !(inherited || confirmed)) return@map h
            tr.filtered=true
            h.copy(stopped=null,returned=false,positionMotion=false,displayOverride=A.LABEL_STATIC)
        }
        return s.copy(hits=hits)
    }
}
