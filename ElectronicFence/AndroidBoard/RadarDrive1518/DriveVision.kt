package com.sr71.radar

import com.sr71.observer.MotionEstimator
import com.sr71.observer.Shot
import kotlin.math.*

internal object Travel {
    const val UNKNOWN=0
    const val FORWARD=1
    const val REVERSE=2
    const val STILL=3
    const val CONFLICT=4
    fun name(n:Int)=when(n) {
        FORWARD -> "前进"
        REVERSE -> "倒车"
        STILL -> "静止"
        CONFLICT -> "判断不一致"
        else -> "方向待定"
    }
    // Stay conservative on a turn and when references disagree.
    fun combine(radar:Int, front:Int, rear:Int):Int {
        val votes=listOf(radar,front,rear).filter { it!=UNKNOWN }
        if (votes.isEmpty()) return UNKNOWN
        if (votes.distinct().size>1) return CONFLICT
        return votes.first()
    }
}

/** Separate diagnostic instance. It cannot publish classification, alarm or vehicle controls. */
internal class DriveRadar {
    private val monitor=MotionEstimator()
    private val sparse=RadialVotes()
    var turn=0
        private set
    fun observe(shot:Shot):Int {
        val secondary=sparse.observe(shot)
        val motion=monitor.compare(shot).motion
        turn=0
        if (motion==null || !motion.active || motion.offsets.size<3) return secondary
        val f=motion.offsets.values.map { it.f }.sorted()
        val forward=(f[(f.size-1)/2]+f[f.size/2])/2
        val yaw=motion.yaw ?: return Travel.UNKNOWN
        turn=when { yaw < -0.04 -> 1; yaw > 0.04 -> 2; else -> 0 }
        if (abs(forward)<0.32 || f.count { it*forward>0.0 }<3) return Travel.UNKNOWN
        val sign=if(forward<0) Travel.FORWARD else Travel.REVERSE
        return if(secondary!=0 && sign!=secondary)Travel.UNKNOWN else sign
    }
}

/** When background tracks are sparse, compare the sign of projected radial velocities.
 * One vote per sensor per scan. A single walking person in one view cannot decide. */
private class RadialVotes {
    private data class Vote(val at:Long, val speed:Double)
    private val lanes=Array(5){java.util.ArrayDeque<Vote>()}
    private val previous=LongArray(5){-1L}
    private val priorSeq=IntArray(5){-1}
    private var source=""
    private fun median(values:List<Double>)=values.sorted()[values.size/2]
    fun observe(shot:Shot):Int {
        val now=shot.time
        val good=mutableMapOf<Int,Double>()
        for(sid in 1..4){
            val queue=lanes[sid]
            val scan=shot.samples[sid]
            if(source!=shot.source || scan==null || now-scan.time !in 0L..230L ||
               scan.time-previous[sid] !in 0L..250L) {
                queue.clear();previous[sid]=-1;priorSeq[sid]=-1
            }
            if(scan==null || now-scan.time !in 0L..230L) continue
            if(previous[sid]!=scan.time && scan.seq!=priorSeq[sid]){
                previous[sid]=scan.time;priorSeq[sid]=scan.seq
                val speeds=scan.hits.mapNotNull {
                    val t=it.target
                    val forward=when(sid){1->t.distLong;2->-t.distLong;3->t.distLat;else->-t.distLat}
                    if(t.distLong<0.25 || t.range<0.50 || abs(forward)<0.30*t.range ||
                       abs(t.speed)<0.13 || abs(t.distLat)>1.74*t.distLong+0.05) null
                    else (-t.speed*t.range/forward).takeIf { v->abs(v) in 0.20..5.5 }
                }
                if(speeds.isNotEmpty()){
                    val v=median(speeds)
                    if(speeds.count{it*v>0}*3>=speeds.size*2)queue.addLast(Vote(scan.time,v))
                }
            }
            while(queue.isNotEmpty() && now-queue.first.at>750L)queue.removeFirst()
            if(queue.size<4 || now-queue.last.at>240L || queue.last.at-queue.first.at<260L)continue
            val v=median(queue.map{it.speed})
            if(queue.count{it.speed*v>0 && abs(it.speed-v)<0.32+abs(v)*0.55}*4>=queue.size*3)good[sid]=v
        }
        source=shot.source
        if(good.size<2)return Travel.UNKNOWN
        val v=median(good.values.toList())
        if(good.values.any { it*v<=0 })return Travel.UNKNOWN
        // Opposing views can have different magnitudes on a bend. Never infer yaw from this.
        if(good.size==2){
            val pair=(1 in good && 2 in good) || (3 in good && 4 in good)
            val delta=abs(good.values.first()-good.values.last())
            if(!pair && delta>0.38+0.35*abs(v))return Travel.UNKNOWN
            if(pair && delta>0.95+0.50*abs(v))return Travel.UNKNOWN
        }
        return if(v>0)Travel.FORWARD else Travel.REVERSE
    }
}

/** Sparse patch flow. Compare left and right background after removing common image translation.
 * A rear-facing camera reverses the expansion sign. No absolute distance or speed is inferred. */
internal class DriveVision(private val rear:Boolean) {
    companion object { const val W=176; const val H=104 }
    private var last:IntArray?=null
    private var at=-1L
    private var candidate=0
    private var run=0
    private data class Flow(val x:Int,val y:Int,val u:Int,val v:Int)

    fun observe(gray:IntArray,time:Long):Int {
        require(gray.size==W*H)
        val previous=last
        val elapsed=time-at
        last=gray; at=time
        if (previous==null || elapsed !in 180L..2300L) {
            candidate=0;run=0;return Travel.UNKNOWN
        }
        val result=measure(previous,gray)
        if(result==Travel.UNKNOWN) { candidate=0;run=0;return result }
        if(result==candidate)run++ else { run=1;candidate=result }
        if(run<2)return Travel.UNKNOWN
        return result
    }
    private fun match(a:IntArray,b:IntArray,x:Int,y:Int):Flow? {
        val k=y*W+x
        var total=0; var square=0
        for (j in -3..3) for(i in -3..3) {
            val px=a[k+j*W+i]
            if(px<0)return null // tracked person or vehicle, excluded from background
            total+=px;square+=px*px
        }
        if(square*49-total*total<49*49*100)return null
        var best=Int.MAX_VALUE;var next=Int.MAX_VALUE
        var u=0;var v=0
        for (dy in -10..10) for(dx in -15..15) {
            val ref=k+dy*W+dx
            var error=0
            patch@ for(j in -3..3) {
                for(i in -3..3){
                    val d=j*W+i
                    val p=b[ref+d]
                    if(p<0){error=Int.MAX_VALUE;break@patch}
                    error+=abs(a[k+d]-p)
                }
                if(error>=next)break
            }
            if(error<best){next=best;best=error;u=dx;v=dy}
            else if(error<next)next=error
        }
        if(best>49*25 || next<=best*1.14+18 || abs(u)==15 || abs(v)==10)return null
        return Flow(x,y,u,v)
    }
    private fun median(x:List<Double>):Double {
        val v=x.sorted()
        return (v[(v.size-1)/2]+v[v.size/2])/2
    }
    private fun measure(a:IntArray,b:IntArray):Int {
        val flows=ArrayList<Flow>(60)
        for(y in 21..89 step 13) for(x in 20..156 step 15)
            match(a,b,x,y)?.let { flows.add(it) }
        if (flows.size<12)return Travel.UNKNOWN
        val left=flows.filter{it.x<65}
        val right=flows.filter{it.x>111}
        if(left.size<4 || right.size<4 || flows.count{it.y<52}<3 ||
            flows.count{it.y>=52}<3)return Travel.UNKNOWN
        // The median divergence is insensitive to a common pan during a shallow turn.
        val growth=median(left.flatMap { l->right.map { r->(r.u-l.u).toDouble()/(r.x-l.x) } })
        val pan=median(flows.map { it.u-growth*(it.x-W/2) })
        val tilt=median(flows.map { it.v-growth*(it.y-H/2) })
        if (abs(growth)<0.01 && flows.count { it.u==0 && it.v==0 }*5 >= flows.size*4) return Travel.STILL
        if(abs(growth) !in 0.018..0.205 || abs(pan)>8.5 || abs(tilt)>6.0)return Travel.UNKNOWN
        val tol=1.4+abs(growth)*14
        val good=flows.filter{
            abs(it.u-pan-growth*(it.x-W/2))<=tol && abs(it.v-tilt-growth*(it.y-H/2))<=tol
        }
        if(good.size*5<flows.size*3 || good.count{it.x<65}<3 || good.count{it.x>111}<3 ||
            good.count{it.y<52}<2 || good.count{it.y>=52}<2)return Travel.UNKNOWN
        // Require consistent vertical expansion as well. Pure lateral flow has no driving sign.
        val lower=good.filter{it.y>=56}
        val upper=good.filter{it.y<=47}
        if(lower.size<2 || upper.size<2)return Travel.UNKNOWN
        val vertical=median(lower.map{it.v.toDouble()})-median(upper.map{it.v.toDouble()})
        if(vertical*growth<=0.0 || abs(vertical)<0.5)return Travel.UNKNOWN
        return if((growth>0) xor rear) Travel.FORWARD else Travel.REVERSE
    }
}
