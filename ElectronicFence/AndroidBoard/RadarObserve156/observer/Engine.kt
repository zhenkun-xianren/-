package com.sr71.observer

import com.sr71.radar.Sr71Analysis as A
import com.sr71.radar.Sr71Protocol as P
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.Writer
import java.util.Locale
import kotlin.math.*

internal val names=listOf("", "前", "后", "左", "右")
internal fun num(x:Double, digits:Int=1)=String.format(Locale.US,"%."+digits+"f",if(abs(x)<0.00001)0.0 else x)
internal data class Hit(val target:P.RadarTarget,val raw:ByteArray,val base:String,val speed:Double,

                        val stopped:Long?) {
    val id get()=target.objId
    fun trial(seconds:Int):String {

        // 只延长同一条连续行人轨迹的停留显示，不估计叉车速度。
        return if(seconds>0 && stopped!=null && stopped<seconds*1000L) A.LABEL_PERSON else base
    }
}
internal data class Sample(val seq:Int,val time:Long,val header:ByteArray,val hits:List<Hit>)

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
    private val stops=StopHistory()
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
        }
        val labels=tracker.update(points,now)
        sample=stops.classify(h,parts,points,labels,now)
    }
}

internal class StopHistory {
    private var history=mapOf<Int,History>()
    fun classify(h:ByteArray, parts:Map<Int,ByteArray>, points:List<P.RadarTarget>,
                 labels:Map<Int,Pair<String,Double>>, now:Long):Sample {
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
        return Sample(P.parseObjStatus(h).measCount,now,h,hits)
    }
}
internal class Engine(val source:String) {
    private val channels=Array(5){Channel()}
    init { require(source=="demo" || source=="can0" || source=="can1") }
    @Synchronized fun accept(id:Int, bytes:ByteArray, now:Long) {
        if(bytes.size!=8 || id !in 0x61A..0x64B || (id and 15) !in 10..11) return
        val sid=(id shr 4) and 15
        val channel=channels[sid]

        channel.receive(id and 15 == 10,bytes,now)

    }
    @Synchronized fun shot(now:Long):Shot {
        val selected=linkedMapOf<Int,Sample>()

        for(sid in 1..4) channels[sid].sample?.takeIf { now-it.time in 0L until 1200L }?.let {

            selected[sid]=it
        }

        return Shot(now,source,selected)
    }


    // 12 s scenario including a stop, a second moving target, an empty direction and an outage.
    @Synchronized fun demo(index:Int,now:Long) {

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

    for((key,label) in tags) {
        val sample=byTime[key.time]?.samples?.get(key.sensor)?:continue
        if(key.id==-1) {missed++;continue}
        val h=sample.hits.find{it.id==key.id}?:continue
        val person=label=="是人"
        count++
        if((h.base==A.LABEL_PERSON)!=person)a++
        val verdict=h.trial(seconds)

        if((verdict==A.LABEL_PERSON)!=person)b++
    }
    return ReviewScore(count,missed,a,b)
}
