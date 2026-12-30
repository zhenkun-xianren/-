package com.sr71.observer

/* 1.1.1 仅停车观测。保留原行车算法和测试源码，整个区块不参与编译。
import com.sr71.radar.control.Sr71Analysis as A
import com.sr71.radar.protocol.Sr71Protocol.RadarTarget
import kotlin.math.abs
import kotlin.math.hypot

/** Truck axes are forward and right. The four boresights must face outwards. */
internal data class XY(val f:Double,val r:Double) {
    operator fun minus(v:XY)=XY(f-v.f,r-v.r)
    val norm get()=hypot(f,r)
    fun truck(sensor:Int)=when(sensor) {
        1->this
        2->XY(-f,-r)
        3->XY(r,-f)
        4->XY(-r,f)
        else->error("Unexpected radar ID")
    }
}

internal const val BACKGROUND="随背景"
internal const val UNCERTAIN="待确认"
internal const val FAST="快速目标"
internal const val PAUSED="停留待核"

internal data class Reference(val reason:String,val flow:XY?=null,val sensors:Int=0,val supporting:Int=0,val turnRate:Double?=null) {
    val turning get()=turnRate!=null
    val active get()=flow!=null
}
internal data class Prediction(val label:String,val relative:Double?,val sinceWalk:Long?=null)
private data class Observation(val time:Long,val p:XY)

/** Per-ID least-squares velocity in a short time window. Use Doppler as a cross-check,
 * not as a second estimate of tangential speed. A single return cannot set the baseline. */
private class Trajectory {
    val points=java.util.ArrayDeque<Observation>()
    var center=XY(0.0,0.0)
    var startCandidate:Long?=null
    var count=0
    var lastPerson:Long?=null
    var lastEpoch=-1L
    fun add(t:RadarTarget,now:Long):XY? {
        points.addLast(Observation(now,XY(t.distLong,t.distLat)))
        while(points.size>48 || now-points.first.time>600L)points.removeFirst()
        if(points.size<5 || now-points.first.time<400L || t.range<0.3)return null
        var time=0.0;var lon=0.0;var lat=0.0
        for(p in points){time+=(p.time-now)*0.001;lon+=p.p.f;lat+=p.p.r}
        time/=points.size;lon/=points.size;lat/=points.size
        // The regression slope is centred in time. Pair it with the mean position,
        // since using the endpoint biases the rotation estimate as the bearing changes.
        center=XY(lon,lat)
        var covF=0.0;var covR=0.0;var varT=0.0
        for(p in points){
            val dt=(p.time-now)*0.001-time
            covF+=dt*(p.p.f-lon);covR+=dt*(p.p.r-lat);varT+=dt*dt
        }
        if(varT<0.0001)return null
        val slope=XY(covF/varT,covR/varT)
        if(slope.norm>9.0)return null
        for(p in points){
            val dt=(p.time-now)*0.001-time
            if(hypot(p.p.f-lon-slope.f*dt,p.p.r-lat-slope.r*dt)>0.18)return null
        }
        val mismatch=((slope.f-t.vrelLong)*t.distLong+(slope.r-t.vrelLat)*t.distLat)/t.range
        return slope.takeIf { abs(mismatch)<=0.50 }
    }
    fun decide(flow:XY?,ref:XY,epoch:Long,now:Long):Prediction {
        if(epoch!=lastEpoch){
            startCandidate=null;count=0;lastPerson=null;lastEpoch=epoch
        }
        val velocity=flow?.let{(it-ref).norm}
        if(velocity!=null && velocity in 0.40..2.40){
            if(count==0)startCandidate=now
            count++
            if(count>=3 && now-(startCandidate?:now)>=120L) {
                lastPerson=now
                return Prediction(A.LABEL_PERSON,velocity)
            }
        } else {
            startCandidate=null;count=0
        }
        if(velocity!=null && velocity>2.40) {
            lastPerson=null
            return Prediction(FAST,velocity)
        }
        val label=if(velocity!=null && velocity<=0.25) BACKGROUND else UNCERTAIN
        return Prediction(label,velocity,lastPerson?.let{now-it})
    }
}

private data class VectorPoint(val id:Int,val pos:XY,val v:XY)
private data class Turn(val rate:Double,val members:Set<Int>)

// Translation (including an unknown radar mounting offset) cancels in velocity
// differences. Only flag a common rotation pattern, never infer a driver's speed.
private fun turnVote(points:List<VectorPoint>):Turn? {
    if(points.size<3)return null
    val rates=ArrayList<Double>()
    // Bound fitting cost on crowded scans. Verify the model against every return below.
    val step=(points.size+15)/16
    for(i in points.indices step step)for(j in i+step until points.size step step){
        val d=points[i].pos-points[j].pos
        if(d.norm<2.4)continue
        val v=points[i].v-points[j].v
        val omega=(d.f*v.r-d.r*v.f)/(d.f*d.f+d.r*d.r)
        if(abs(omega) in 0.075..0.9 && abs(d.f*v.f+d.r*v.r)/d.norm<0.18)rates.add(omega)
    }
    if(rates.size<2)return null
    rates.sort()
    val w=rates[rates.size/2]
    fun offset(v:VectorPoint)=v.v-XY(-v.pos.r*w,v.pos.f*w)
    val center=median(points.map(::offset))
    val matched=points.filter{(offset(it)-center).norm<=0.19}
    if(matched.size<3 || matched.size*3<points.size*2)return null
    if(matched.none{(it.pos-matched.first().pos).norm>=2.6})return null
    return Turn(w,matched.mapTo(mutableSetOf()){it.id})
}

private data class Vote(val v:XY,val points:Int)
private class Direction {
    var last=-1L
    var tracks=mapOf<Int,Trajectory>()
    var speeds=mapOf<Int,XY?>()
    var vote:Vote?=null
    var turn:Turn?=null
    var many=false
    fun receive(sensor:Int,sample:Sample){
        val fitted=mutableListOf<VectorPoint>()
        val velocities=mutableMapOf<Int,XY?>()
        tracks=sample.hits.associate { hit->
            val p=hit.target
            val pos=XY(p.distLong,p.distLat)
            val path=tracks[hit.id]?.takeIf {
                sample.time-last in 1..350L && (pos-it.points.last.p).norm<=1.0
            }?:Trajectory()
            val v=path.add(p,sample.time)?.truck(sensor)
            velocities[hit.id]=v
            if(v!=null && p.distLong>0 && abs(p.distLat)<=p.distLong*1.733+0.05)
                fitted.add(VectorPoint(hit.id,path.center.truck(sensor),v))
            hit.id to path
        }
        speeds=velocities
        last=sample.time
        turn=turnVote(fitted)
        many=fitted.size>=3
        vote=null
        if(fitted.size<2)return
        val proposal=median(fitted.map{it.v})
        val inliers=fitted.filter{(it.v-proposal).norm<=0.29}
        if(inliers.size<2 || inliers.size*5<fitted.size*3)return
        if(inliers.none{(it.pos-inliers.first().pos).norm>=1.2})return
        vote=Vote(median(inliers.map{it.v}),inliers.size)
    }
}

private fun median(items:List<XY>):XY {
    fun mid(nums:List<Double>):Double {
        val s=nums.sorted()
        return (s[(s.size-1)/2]+s[s.size/2])/2
    }
    return XY(mid(items.map{it.f}),mid(items.map{it.r}))
}

/** Conservative common translation only. Never fit a turn from unknown mount offsets.
 * Run on completed input cycles. Display/phone refreshes must not build evidence. */
internal class Forklift {
    private val sensors=Array(5){Direction()}
    private var anchor:XY?=null
    private var stableSince=0L
    private var latestRound=0L
    private var rounds=0
    private var epoch=0L
    private var state=Reference("等待多路轨迹")
    private var validUntil=-1L
    private var turnSince:Long?=null
    private var previousTurn=0.0
    private var turnUpdate=-1L
    private val versions=LongArray(5){-1L}
    private val results=Array(5){emptyMap<Int,Prediction>()}
    private val seenEpoch=LongArray(5){-1L}
    private fun clear(reason:String){
        state=Reference(reason)
        anchor=null
        rounds=0
        epoch++
    }
    private fun estimate(now:Long){
        val fresh=(1..4).filter{ sensors[it].last>=0L && now-sensors[it].last in 0..200L }
        if(fresh.size<3){turnSince=null;clear("新鲜通道不足");return}
        val turnIds=fresh.filter {sensors[it].turn!=null}
        val spins=turnIds.map{sensors[it].turn!!}
        if(spins.size>=3 && spins.maxOf{it.rate}-spins.minOf{it.rate}<=0.075) {
            val rate=spins.map{it.rate}.average()
            if(turnSince==null || now-turnUpdate>200 || abs(previousTurn-rate)>0.07)turnSince=now
            turnUpdate=now
            previousTurn=rate
            clear("疑似转向")
            if(now-turnSince!!>=180L){
                state=Reference("转向待核",null,spins.size,spins.sumOf{it.members.size},rate)
                validUntil=turnIds.minOf{sensors[it].last}+200L
            }
            return
        }
        turnSince=null
        if(spins.size>=2){clear("疑似转向");return}
        val ids=fresh.filter{sensors[it].vote!=null}
        if(fresh.any{sensors[it].many && sensors[it].vote==null}){
            clear("轨迹分散");return
        }
        if(ids.size<3){clear("背景点不足");return}
        val votes=ids.map{sensors[it].vote!!}
        val flow=median(votes.map{it.v})
        if(votes.any{(it.v-flow).norm>0.28} || votes.any{a->votes.any{b->(a.v-b.v).norm>0.42}}) {
            clear("各向不一致");return
        }
        if(flow.norm<0.35){clear("背景移动不明显");return}
        if(anchor==null || now-latestRound>220 || (anchor!!-flow).norm>0.28) {
            clear("校验中")
            stableSince=now
            anchor=flow
            versions.fill(-1L)
        }
        if(ids.count{sensors[it].last>versions[it]}>=3) {
            latestRound=now
            rounds++
            for(id in ids) versions[id]=sensors[id].last
        }
        validUntil=ids.minOf{sensors[it].last}+200
        if(rounds<3 || now-stableSince<160) { state=Reference("校验中");return }
        state=Reference("背景补偿",flow,ids.size,votes.sumOf{it.points})
    }
    fun update(id:Int,sample:Sample){
        val now=sample.time
        sensors[id].receive(id,sample)
        estimate(now)
        val ref=state.flow?:return
        val channel=sensors[id]
        results[id]=channel.tracks.mapValues { (key,path)->
            path.decide(channel.speeds[key],ref,epoch,now)
        }
        seenEpoch[id]=epoch
    }
    fun status(now:Long)=if((state.active || state.turning) && now>validUntil) Reference("背景已失效") else state
    fun apply(id:Int,raw:Sample,now:Long,ref:Reference):Sample {
        if(now-raw.time !in 0..200L)return raw
        if(ref.turning){
            val matched=sensors[id].turn?.members?:return raw
            return raw.copy(hits=raw.hits.map {
                if(it.id in matched)it.copy(prediction=Prediction(UNCERTAIN,null)) else it
            })
        }
        if(!ref.active || seenEpoch[id]!=epoch)return raw
        val decisions=results[id]
        return raw.copy(hits=raw.hits.map {it.copy(prediction=decisions[it.id])})
    }
}
*/
