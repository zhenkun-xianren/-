package com.sr71.observer

import com.sr71.radar.control.Sr71Analysis as A
import com.sr71.radar.protocol.Sr71Protocol as P
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.Writer
import java.util.Locale
import kotlin.math.*

internal val names=listOf("", "前", "后", "左", "右")
internal fun num(x:Double, digits:Int=1)=String.format(Locale.US,"%."+digits+"f",if(abs(x)<0.00001)0.0 else x)
internal data class Hit(val target:P.RadarTarget,val raw:ByteArray,val base:String,val speed:Double,
                        // val stopped:Long?,val prediction:Prediction?=null) {
                        val stopped:Long?) {
    val id get()=target.objId
    fun trial(seconds:Int):String {
        /* 1.1.1 仅停车观测，暂存行车逻辑。
        val age=if(prediction==null)stopped else prediction.sinceWalk
        if(seconds>0 && age!=null && age<seconds*1000L)return A.LABEL_PERSON
        if(prediction!=null && seconds>0 && age!=null && prediction.label==BACKGROUND)return PAUSED
        return prediction?.label?:base
        */
        // 只延长同一条连续行人轨迹的停留显示，不估计叉车速度。
        return if(seconds>0 && stopped!=null && stopped<seconds*1000L) A.LABEL_PERSON else base
    }
}
internal data class Sample(val seq:Int,val time:Long,val header:ByteArray,val hits:List<Hit>)
/* 1.1.1 仅停车观测，暂存行车逻辑。
internal data class Shot(val time:Long,val source:String,val samples:Map<Int,Sample>,val reference:Reference=Reference("未补偿")) {
    val demo get()=source in listOf("demo","forward","reverse","turn")
*/
internal data class Shot(val time:Long,val source:String,val samples:Map<Int,Sample>) {
    val demo get()=source=="demo"
    fun packet():ByteArray {
        val bytes=ByteArrayOutputStream()
        val out=DataOutputStream(bytes)
        out.writeByte(if(demo) 1 else 0)
        for(s in 0..7) {
            val data=samples[s]
            if(data==null) out.writeByte(0)
            else {
                out.writeByte(1)
                out.writeShort(data.seq)
                out.writeByte(data.hits.size)
                data.hits.forEach {out.write(it.raw)}
            }
        }
        return bytes.toByteArray()
    }
}

// Compare a time-limited stop hypothesis with the unchanged original estimates.
private class History(val count:Int,val last:Long,val lastMoving:Long?,val x:Double,val y:Double)
private class Channel {
    var tracker=A.TargetTracker()
    var history=mapOf<Int,History>()
    var sample:Sample?=null
    var header:ByteArray?=null
    var start=0L
    val parts=linkedMapOf<Int,ByteArray>()
    fun receive(isHeader:Boolean, data:ByteArray, now:Long) {
        if(isHeader) {
            parts.clear()
            header=null
            val seq=P.parseObjStatus(data).measCount
            sample?.let { prev ->
                val delta=(seq-prev.seq) and 65535
                if(delta==0 || (now-prev.time<1200 && delta>=32768)) return
            }
            start=now
            header=data.copyOf()
        } else {
            if(header==null || now-start !in 0..500L) return
            parts[data[0].toInt() and 255]=data.copyOf()
        }
        val h=header ?: return
        if(parts.size!=(h[0].toInt() and 255)) return
        header=null
        val points=parts.values.map { P.parseObjGeneral(it) }
        if(sample?.let { now-it.time>=1200 }==true || points.isEmpty()) {
            tracker=A.TargetTracker()
            history=emptyMap()
        }
        val labels=tracker.update(points,now)
        val next=mutableMapOf<Int,History>()
        val hits=points.map { p ->
            val id=p.objId
            val (label,speed)=labels.getValue(id)
            val old=history[id]?.takeIf { now-it.last in 1L..350L &&
                    hypot(p.distLat-it.x,p.distLong-it.y)<=1.0 }
            val count=if(label==A.LABEL_PERSON) (old?.count ?: 0)+1 else 0
            val mark=when {
                count>=3 -> now
                label==A.LABEL_STATIC -> old?.lastMoving
                else -> null
            }
            next[id]=History(count,now,mark,p.distLat,p.distLong)
            Hit(p,parts.getValue(id),label,speed,
                if(label==A.LABEL_STATIC && mark!=null) now-mark else null)
        }
        history=next
        sample=Sample(P.parseObjStatus(h).measCount,now,h,hits)
    }
}
internal class Engine(val source:String) {
    private val channels=Array(5){Channel()}
    // private val forklift=Forklift()
    init { require(source=="demo" || source=="can0" || source=="can1") }
    @Synchronized fun accept(id:Int, bytes:ByteArray, now:Long) {
        if(bytes.size!=8 || id !in 0x61A..0x64B || (id and 15) !in 10..11) return
        val sid=(id shr 4) and 15
        val channel=channels[sid]
        // val before=channel.sample
        channel.receive(id and 15 == 10,bytes,now)
        /* 1.1.1 仅停车观测，暂存行车逻辑。
        val after=channel.sample
        if(after!=null && after!==before)forklift.update(sid,after)
        */
    }
    @Synchronized fun shot(now:Long):Shot {
        val selected=linkedMapOf<Int,Sample>()
        // val ref=forklift.status(now)
        for(sid in 1..4) channels[sid].sample?.takeIf { now-it.time in 0L until 1200L }?.let {
            // selected[sid]=forklift.apply(sid,it,now,ref)
            selected[sid]=it
        }
        // return Shot(now,source,selected,ref)
        return Shot(now,source,selected)
    }
    /* 1.1.1 仅停车观测，暂存行车逻辑。
    // Object lists only, built in each sensor's local frame. No speed is supplied to the estimator.
    private fun scenario(index:Int,now:Long) {
        val step=index%80
        val t=step*0.1
        // Reset all IDs between loops instead of pretending that a teleport is a measurement.
        val reverse=source=="reverse"
        val lead=if(reverse)2 else 1
        val travel=0.75*t
        fun row(id:Int,x:Double,y:Double,vx:Double,vy:Double)=ByteArray(8).also{
            it[0]=id.toByte()
            P.insertSignal(it,19,13,5000L+(y*10).roundToInt())
            P.insertSignal(it,24,11,1024L+(x*10).roundToInt())
            P.insertSignal(it,46,10,512L+(vy*4).roundToInt())
            P.insertSignal(it,53,9,256L+(vx*4).roundToInt())
            P.insertSignal(it,48,3,if(hypot(vx,vy)<0.1)0 else 1)
            P.insertSignal(it,56,8,126)
        }
        fun send(s:Int,rows:List<ByteArray>){
            val list=if(index>0 && step==0)emptyList() else rows
            val h=byteArrayOf(list.size.toByte(),(index shr 8).toByte(),index.toByte(),0,0,0,0,0)
            accept(P.msgId(P.MSG_OBJ_STATUS,s),h,now)
            list.forEach{accept(P.msgId(P.MSG_OBJ_GENERAL,s),it,now)}
        }
        for(s in 1..4) {
            if(source=="turn"){
                // Synthetic rotating local returns, intentionally incompatible with one translation.
                val rows=listOf(-1.0,1.8,4.6).mapIndexed{i,x->
                    val y=5.7+i*1.2
                    val w=if(t<2.0)0.0 else 0.14
                    val a=w*(t-2)
                    val posX=x*cos(a)-y*sin(a)
                    val posY=x*sin(a)+y*cos(a)
                    row(21+i,posX,posY,-w*posY,w*posX)
                }
                send(s,rows)
                continue
            }
            val sign=if(s==lead) -1 else 1
            val side=if((s==3) xor reverse) -1 else 1
            val rows=mutableListOf<ByteArray>()
            if(s<=2){
                val y=(if(s==lead)10.1 else 4.1)+sign*travel
                rows.add(row(3,-3.4,y,0.0,sign*0.75))
                rows.add(row(12,3.1,y+0.5,0.0,sign*0.75))
                rows.add(row(16,-1.2,y+1.65,0.0,sign*0.75))
            } else {
                val x=side*(travel-3.0)
                rows.add(row(3,x-1.9,5.0,side*0.75,0.0))
                rows.add(row(4,x+0.4,7.4,side*0.75,0.0))
                rows.add(row(6,x+2.7,4.4,side*0.75,0.0))
            }
            if(s==lead) {
                // Same direction and speed as the forklift first, then stationary, then lateral.
                val dx=if(t>=6.0)-1.25 else 0.0
                val dy=if(t>=3.5)-0.75 else 0.0
                rows.add(row(7,0.7+dx*(t-6.0),5.1+dy*(t-3.5),dx,dy))
            }
            if(s==3) rows.add(row(9,side*(travel-3.0),3.5+0.5*t,side*0.75,0.5))
            send(s,rows)
        }
    }
    */

    // 12 s scenario including a stop, a second moving target, an empty direction and an outage.
    @Synchronized fun demo(index:Int,now:Long) {
        // if(source in setOf("forward","reverse","turn")){scenario(index,now);return}
        require(source=="demo")
        fun point(id:Int,x:Double,y:Double,v:Double)=ByteArray(8).also {
            it[0]=id.toByte()
            P.insertSignal(it,19,13,5000L+(y*10).roundToInt())
            P.insertSignal(it,24,11,1024L+(x*10).roundToInt())
            P.insertSignal(it,46,10,512L)
            P.insertSignal(it,53,9,256L+(v*4).roundToInt())
            P.insertSignal(it,48,3,if(v==0.0)0 else 3)
            P.insertSignal(it,56,8,124)
        }
        fun frame(s:Int,vararg points:ByteArray) {
            val header=byteArrayOf(points.size.toByte(),(index shr 8).toByte(),index.toByte(),0,0,0,0,0)
            accept(P.msgId(P.MSG_OBJ_STATUS,s),header,now)
            points.forEach { accept(P.msgId(P.MSG_OBJ_GENERAL,s),it,now) }
        }
        val t=(index%120)/10.0
        val x=when {t<4 -> -2.7+t; t<8 -> 1.3;else -> 9.3-t}
        frame(1,point(7,x,5.0,if(t<4)1.0 else if(t<8)0.0 else -1.0),point(3,4.3,7.6,0.0),point(12,-4.6,6.1,0.0))
        frame(2,point(2,-2.6,6.5,0.0),point(4,-4.8+(t%3)*3.2,8.5,3.25))
        frame(3,point(9,1.6*sin(t),4.3,cos(t)))
        if(t<8.0) frame(4)
    }
}

internal data class Tag(val time:Long,val sensor:Int,val id:Int)
internal data class Clip(val frames:List<Shot>,val marks:Map<Tag,String>,val hold:Int) {
    fun write(out:Writer) {
        val hex=Array(256) { String.format(Locale.US,"%02X",it) }
        fun raw(data:ByteArray)=data.joinToString("") {hex[it.toInt() and 255]}
        out.write("\uFEFFsource,ms,sensor,online,seq,target_id,lateral_m,longitudinal_m,range_m,speed_m_s,dyn_prop,rcs,original,trial,hold_s,reference,header_hex,target_hex,age_ms,comp_status,bg_forward_m_s,bg_right_m_s,support_dirs,support_tracks,residual_m_s,track_decision,hold_age_ms,turn_pattern_rad_s\n")
        for(f in frames) for(s in 1..4) {
            val sample=f.samples[s]
            val prefix=listOf(f.source,f.time-frames.first().time,s,if(sample!=null)1 else 0,sample?.seq?:"")
            fun row(p:Hit?,ref:String) {
                val t=p?.target
                val cols=prefix+listOf(t?.objId,t?.let{num(it.distLat)},t?.let{num(it.distLong)},t?.let{num(it.range,3)},
                    p?.let{num(it.speed,3)},t?.dynProp,t?.rcs,p?.base,p?.trial(hold),hold,ref,
                    sample?.let{raw(it.header)},p?.let{raw(it.raw)},sample?.let{f.time-it.time},
                    /* 1.1.1 仅停车观测，暂存行车逻辑。
                    f.reference.reason,f.reference.flow?.let{num(it.f,3)},f.reference.flow?.let{num(it.r,3)},
                    f.reference.sensors,f.reference.supporting,p?.prediction?.relative?.let{num(it,3)},
                    p?.prediction?.label,if(p?.prediction!=null)p.prediction.sinceWalk else p?.stopped,f.reference.turnRate?.let{num(it,3)})
                    */
                    "停车模式",null,null,null,null,null,null,p?.stopped,null)
                out.write(cols.joinToString(","){it?.toString()?:""}+"\n")
            }
            val missing=marks[Tag(f.time,s,-1)]
            if(sample==null || sample.hits.isEmpty() || missing!=null) row(null,missing?:"")
            sample?.hits?.forEach {row(it,marks[Tag(f.time,s,it.id)]?:"")}
        }
        out.flush()
    }
}

// Count per annotated sample, never per unlabelled point or inferred person.
internal data class ReviewScore(val labelled:Int,val noPoint:Int,val originalErrors:Int,val trialErrors:Int)
internal fun score(frames:List<Shot>,tags:Map<Tag,String>,seconds:Int):ReviewScore {
    if(tags.isEmpty())return ReviewScore(0,0,0,0)
    val byTime=frames.associateBy{it.time}
    var a=0
    var b=0
    var count=0
    var missed=0
    // var unclear=0
    for((key,label) in tags) {
        val sample=byTime[key.time]?.samples?.get(key.sensor)?:continue
        if(key.id==-1) {missed++;continue}
        val h=sample.hits.find{it.id==key.id}?:continue
        val person=label=="是人"
        count++
        if((h.base==A.LABEL_PERSON)!=person)a++
        val verdict=h.trial(seconds)
        /* 1.1.1 仅停车观测，暂存行车逻辑。
        if(verdict==PAUSED || verdict==UNCERTAIN || verdict==BACKGROUND || verdict==FAST)unclear++
        // A labelled person with no person indication counts as a miss, even when uncertain.
        */
        if((verdict==A.LABEL_PERSON)!=person)b++
    }
    return ReviewScore(count,missed,a,b)
}
