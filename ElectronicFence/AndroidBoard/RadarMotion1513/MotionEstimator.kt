package com.sr71.observer

import kotlin.math.abs
import kotlin.math.hypot
import com.sr71.radar.Sr71Protocol.RadarTarget

// Vehicle coordinates: forward, right. Positive body yaw is a right turn.
// Only the diagnostics view creates an estimator. Never modify a Hit or its raw bytes.
internal data class Vec(val f:Double,val r:Double) {
    operator fun minus(b:Vec)=Vec(f-b.f,r-b.r)
    operator fun plus(b:Vec)=Vec(f+b.f,r+b.r)
    fun spin(w:Double)=Vec(-r*w,f*w)
    val norm get()=hypot(f,r)
    fun body(sid:Int)=when(sid) {
        1 -> this
        2 -> Vec(-f,-r)
        3 -> Vec(r,-f)
        4 -> Vec(-r,f)
        else -> error("Unknown radar")
    }
}
internal data class Estimate(val label:String,val residual:Double)
internal data class MotionView(val status:String, val yaw:Double?=null, val support:Int=0,
    val offsets:Map<Int,Vec> = emptyMap(), val estimates:Map<Int,Map<Int,Estimate>> = emptyMap()) {
    val active get()=yaw!=null
    fun result(sid:Int,id:Int)=estimates[sid]?.get(id)
}
private fun median(v:List<Double>):Double {
    val a=v.sorted()
    return (a[(a.size-1)/2]+a[a.size/2])/2
}
private fun middle(v:List<Vec>)=Vec(median(v.map { it.f }),median(v.map { it.r }))

private data class Timed(val at:Long,val pos:Vec)
private data class Fit(val id:Int,val pos:Vec,val velocity:Vec)
private class Path {
    private val points=java.util.ArrayDeque<Timed>()
    private var movingSince:Long?=null
    private var lastWalk:Long?=null
    private var still:Long?=null
    private var lastEvidence:Long?=null
    private var epoch=-1L

    fun follows(t:Long,p:Vec):Boolean {
        val last=points.peekLast() ?: return false
        return t-last.at in 1..250L && (p-last.pos).norm<=1.0
    }

    // Fit a velocity centred on the mean position. Only the radial component
    // is compared to Doppler, since tangential velocity is often poorly observed.
    fun fit(sid:Int,now:Long,q:RadarTarget,p:Vec):Fit? {
        points.addLast(Timed(now,p))
        while(points.size>24 || now-points.first.at>650) points.removeFirst()
        if(points.size<5 || now-points.first.at<400 || q.distLong<=0 || p.norm<0.35 ||
            abs(q.distLat)>q.distLong*1.733+0.05) return null
        var t=0.0
        var f=0.0
        var r=0.0
        for(v in points) {
            t+=(v.at-now)*0.001
            f+=v.pos.f
            r+=v.pos.r
        }
        val n=points.size
        t/=n
        val centre=Vec(f/n,r/n)
        var ff=0.0
        var rr=0.0
        var tt=0.0
        for(v in points) {
            val dt=(v.at-now)*0.001-t
            ff+=(v.pos.f-centre.f)*dt
            rr+=(v.pos.r-centre.r)*dt
            tt+=dt*dt
        }
        if(tt<=0) return null
        val velocity=Vec(ff/tt,rr/tt)
        if(velocity.norm>9.0) return null
        for(v in points) {
            val dt=(v.at-now)*0.001-t
            if(hypot(v.pos.f-centre.f-velocity.f*dt,v.pos.r-centre.r-velocity.r*dt)>0.17) return null
        }
        val doppler=(velocity.f*p.f+velocity.r*p.r)/p.norm
        if(abs(doppler-q.speed)>0.55) return null
        return Fit(q.objId,centre.body(sid),velocity.body(sid))
    }

    fun label(now:Long,residual:Double,period:Long):Estimate {
        if(epoch!=period || lastEvidence?.let { now-it>250L }==true) {
            movingSince=null
            lastWalk=null
            still=null
            epoch=period
        }
        lastEvidence=now
        fun result(name:String)=Estimate(name,residual)
        if(residual>=0.40 && residual<2.0) {
            still=null
            val start=movingSince ?: now.also { movingSince=it }
            if(now-start>=180L) {
                lastWalk=now
                return result("疑似人")
            }
            return result("待确认")
        }
        movingSince=null
        if(residual<=0.25) {
            val start=still ?: now.also { still=it }
            if(lastWalk!=null && now-start<=3000L) return result("人·停留")
            lastWalk=null
            return result("随背景")
        }
        // A decelerating walk may land between the two thresholds for one or
        // two samples. Keep its identity briefly, without counting this as rest.
        still=null
        if(residual>=2.0 || lastWalk?.let { now-it>250L }==true) lastWalk=null
        return result(if(residual>=2.0) "快速目标" else "待确认")
    }
}

// For one radar, fixed points have v = b_sensor + w * J * p.
// Pair differences eliminate the installation offset contained in b_sensor.
// A common angular rate is required across directions. No assumed wheelbase.
private data class Group(val centre:Vec,val members:List<Fit>)
private class Lane {
    var seq=-1
    var last=-1L
    var paths=emptyMap<Int,Path>()
    var fits=emptyList<Fit>()
    var spin:Double?=null

    fun accept(sid:Int,sample:Sample) {
        val t=sample.time
        val delta=(sample.seq-seq) and 65535
        if(seq!=-1 && t-last in 0L..250L && (delta==0 || delta>=32768)) return
        if(t-last !in 1L..250L) paths=emptyMap()
        last=t
        seq=sample.seq
        val next=mutableMapOf<Int,Path>()
        fits=sample.hits.mapNotNull { h ->
            val p=Vec(h.target.distLong,h.target.distLat)
            val path=paths[h.id]?.takeIf { it.follows(t,p) } ?: Path()
            next[h.id]=path
            path.fit(sid,t,h.target,p)
        }
        paths=next
        spin=rotation()
    }
    fun background(w:Double):Group? {
        if(fits.size<3) return null
        fun offset(p:Fit)=p.velocity-p.pos.spin(w)
        val v=middle(fits.map(::offset))
        val kept=fits.filter { (offset(it)-v).norm<=0.24 }
        if(kept.size<3 || kept.size*3<fits.size*2 ||
            kept.none { (it.pos-kept.first().pos).norm>=1.8 }) return null
        return Group(middle(kept.map(::offset)),kept)
    }
    private fun rotation():Double? {
        if(fits.size<3) return null
        val votes=mutableListOf<Double>()
        val step=(fits.size+17)/18
        for(i in fits.indices step step) for(j in i+step until fits.size step step) {
            val d=fits[j].pos-fits[i].pos
            if(d.norm<2.4) continue
            val v=fits[j].velocity-fits[i].velocity
            if(abs(d.f*v.f+d.r*v.r)>0.24*d.norm) continue
            val w=(d.f*v.r-d.r*v.f)/(d.f*d.f+d.r*d.r)
            if(abs(w)<=0.9) votes.add(w)
        }
        if(votes.size<2) return null
        val w=median(votes)
        if(votes.count { abs(it-w)<=0.060 }*2<votes.size) return null
        return w.takeIf { background(it)!=null }
    }
}

/** One instance per live comparison source. Sampling the same immutable frame
 * twice does not create new motion evidence or renew an expired estimate. */
internal class MotionEstimator {
    private val lanes=Array(5){Lane()}
    private var previous=MotionView("等待多路数据")
    private var rounds=0
    private var since=0L
    private var epoch=0L
    private var mode=""
    private var anchor=Vec(0.0,0.0)
    private var rate=0.0
    private var lastRound=-1L
    private var lastTime=-1L
    private var source=""
    private val counted=LongArray(5){-1L}

    fun compare(frame:Shot):Shot {
        if(source!=frame.source || frame.time<lastTime || frame.time-lastTime>250) {
            for(i in 1..4) lanes[i]=Lane()
            mode=""
            source=frame.source
        }
        lastTime=frame.time
        val fresh=mutableListOf<Int>()
        var advanced=false
        for(sid in 1..4) {
            val sample=frame.samples[sid]
            if(sample==null || frame.time-sample.time !in 0L..200L) {
                if(lanes[sid].seq>=0) lanes[sid]=Lane()
                continue
            }
            val lane=lanes[sid]
            val before=lane.last
            lane.accept(sid,sample)
            if(lane.last!=sample.time || lane.seq!=sample.seq) continue
            fresh.add(sid)
            if(lane.last!=before) advanced=true
        }
        fun unavailable(why:String):Shot {
            mode=""
            previous=MotionView(why)
            return frame.copy(motion=previous)
        }
        if(fresh.size<3) return unavailable("有效雷达不足")
        val dense=fresh.filter { lanes[it].spin!=null }
        if(dense.isEmpty()) return unavailable("背景轨迹不足")
        val rates=dense.map { lanes[it].spin!! }
        val raw=median(rates)
        if(rates.any { abs(it-raw)>0.060 }) return unavailable("转向估计不一致")
        if(abs(raw)>0.041 && abs(raw)<0.075) return unavailable("转向待确认")
        if(dense.size<3 && rates.any { abs(it)>0.041 }) return unavailable("转向证据不足")
        val w=if(abs(raw)<=0.041) 0.0 else raw
        val groups=mutableMapOf<Int,Group>()
        for(sid in dense) {
            val g=lanes[sid].background(w) ?: return unavailable("轨迹分散")
            groups[sid]=g
        }
        val centre=middle(groups.values.map { it.centre })
        if(groups.values.any { (it.centre-centre).norm>0.25+abs(w)*3.0 })
            return unavailable("各路运动不一致")
        if(w==0.0 && centre.norm<0.35) return unavailable("未见明显车动")
        val sparse=dense.size<3
        if(sparse) {
            // No angular extrapolation from a single rich view. For translation,
            // require a wide, well-supported lane and independent cross-checks.
            val strong=groups.values.any { g -> g.members.size>=4 &&
                g.members.any { (it.pos-g.members.first().pos).norm>=3.0 } }
            if(!strong) return unavailable("直行背景不足")
            for(sid in fresh) {
                if(sid in dense) continue
                val points=lanes[sid].fits
                if(points.isEmpty()) continue
                val support=points.filter { (it.velocity-centre).norm<=0.19 }
                if(support.size*3<points.size*2) return unavailable("直行核对不一致")
                // Use the independently estimated velocity, never fit to a lone point.
                groups[sid]=Group(centre,support)
            }
            if(groups.size<3) return unavailable("独立方向不足")
        }
        val voters=groups.keys
        val direction=when {
            w<0 -> "右转"
            w>0 -> "左转"
            abs(centre.r)>abs(centre.f) -> return unavailable("横移待确认")
            centre.f<0 -> "前进"
            else -> "倒车"
        }
        val now=frame.time
        val key=direction+if(sparse)"-cross" else "-full"
        if(mode!=key || abs(w-rate)>0.065 || (centre-anchor).norm>0.32 ||
            now-lastRound>250) {
            epoch++
            since=now
            anchor=centre
            rate=w
            mode=key
            rounds=0
            counted.fill(-1L)
            lastRound=now
            previous=MotionView("多路核对中")
        }
        if(!advanced && previous.offsets.keys==groups.keys) return frame.copy(motion=previous)
        if(voters.count { lanes[it].last>counted[it] }<3) {
            return frame.copy(motion=MotionView("等待同步"))
        }
        for(sid in voters) counted[sid]=lanes[sid].last
        lastRound=now
        rounds++
        if(rounds<3 || now-since<180L) return frame.copy(motion=MotionView("多路核对中"))
        val values=mutableMapOf<Int,Map<Int,Estimate>>()
        for((sid,g) in groups) {
            val lane=lanes[sid]
            val out=mutableMapOf<Int,Estimate>()
            // The local translation used to assess a return never contains that
            // return's own velocity. Rotation comes from the multi-lane consensus.
            val offsets=g.members.associate { it.id to (it.velocity-it.pos.spin(w)) }
            val sum=offsets.values.reduce { a,b -> a+b }
            for(fit in lane.fits) {
                val self=offsets[fit.id]
                val b=if(self==null || sid !in dense) g.centre else {
                    val other=sum-self
                    val n=offsets.size-1
                    Vec(other.f/n,other.r/n)
                }
                val r=(fit.velocity-b-fit.pos.spin(w)).norm
                out[fit.id]=lane.paths.getValue(fit.id).label(lane.last,r,epoch)
            }
            values[sid]=out
        }
        previous=MotionView(direction,-w,groups.values.sumOf { it.members.size },
            groups.mapValues { it.value.centre },values)
        return frame.copy(motion=previous)
    }
}
