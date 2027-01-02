package com.sr71.radar

import android.graphics.*
import com.sr71.diagnostics.SourceWire
import com.sr71.observer.Shot
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** Ephemeral session data only. No app controls, frame queues or disk writes. */
internal class CameraFeed {
    private class ShotImage(val stamp:Long,val at:Long,val people:Int) {
        var image=byteArrayOf()
        var sent=-1L
        var attempts=0
        var failed=false
    }
    private val samples=arrayOfNulls<ShotImage>(2)
    private val busy=Array(2){AtomicBoolean()}
    private var vision=Array(2){DriveVision(it==1)}
    private var radarFilter=DriveRadar()
    private val signs=IntArray(2)
    private val signTime=LongArray(2){-1L}
    private var radarSign=0
    private var turn=0
    private var radarAt=-1L
    private var allowed=false
    private var requested=false
    private var extended=false
    private var controlsAt=-1L
    private var people=false
    private var ai=0
    private var radarWarning=0
    private var videoWarning=0
    private var epoch=0L
    private var permissionEpoch=0L
    @Volatile var running=false
        private set
    @Volatile var direction=0
        private set

    @Synchronized fun allow(value:Boolean) {
        allowed=value
        if (!value) discard()
    }
    @Synchronized fun session(value:Boolean,withDrive:Boolean=false) {
        running=value
        extended=value && withDrive
        requested=false
        epoch++
        discard()
        samples.fill(null)
        vision=Array(2){DriveVision(it==1)}
        radarFilter=DriveRadar()
        signs.fill(0);signTime.fill(-1L)
        radarSign=0;turn=0;radarAt=-1L;direction=0
    }
    @Synchronized fun preview(value:Boolean) {
        requested=value
        if (!value) discard()
    }
    private fun discard() {
        permissionEpoch++
        samples.forEach { it?.image=byteArrayOf() }
    }
    @Synchronized fun status(at:Long, people:Boolean, aiMask:Int, radarMask:Int, videoMask:Int) {
        controlsAt=at;this.people=people;ai=aiMask;radarWarning=radarMask;videoWarning=videoMask
    }
    fun radar(shot:Shot) {
        val filter=synchronized(this){if(!extended)return;radarFilter}
        val result=runCatching { filter.observe(shot) }.getOrDefault(0)
        synchronized(this) {
            if(filter!==radarFilter)return
            radarSign=result;turn=filter.turn;radarAt=shot.time
        }
    }
    @Synchronized fun snapshot(now:Long):SourceWire.State {
        val fresh=controlsAt>=0 && now-controlsAt in 0L..1000L
        val send=running && allowed && requested
        fun health(i:Int):Int {
            val s=samples[i] ?: return 0
            if(now-s.at !in 0L until 3000L)return 3
            if(send && s.failed)return 2
            return if(s.people<0)4 else 1
        }
        fun view(i:Int):SourceWire.View {
            val s=samples[i] ?: return SourceWire.View()
            if(now-s.at !in 0L until 3000L)return SourceWire.View()
            val counts=if(fresh && (ai and (1 shl i))!=0)s.people else -1
            // The previous implementation dropped an image after a single UI scheduling delay.
            if(send && s.image.isNotEmpty() && s.attempts<2 && (s.sent<0 || now-s.sent>=550L)){
                s.sent=now;s.attempts++
                return SourceWire.View(counts,(now-s.at).toInt(),s.image)
            }
            return SourceWire.View(counts,(now-s.at).toInt())
        }
        val r=if(radarAt>=0 && now-radarAt in 0L..450L)radarSign else 0
        fun sign(i:Int)=if(signTime[i]>=0 && now-signTime[i] in 0L..2200L)signs[i] else 0
        val f=sign(0);val b=sign(1)
        direction=Travel.combine(r,f,b)
        val drive=if(extended)SourceWire.Drive(direction,r,f,b,if(r==0)0 else turn,
            if(requested)1 else 0,health(0),health(1)) else null
        return SourceWire.State(people,if(fresh)ai else 0,if(fresh)radarWarning else 0,
            if(fresh)videoWarning else 0,allowed,view(0),view(1),drive)
    }

    // A null detection list means AI was disabled or unavailable, never zero people.
    fun offer(i:Int,stamp:Long?,at:Long,image:Bitmap,detections:List<AiDet>?) {
        if(stamp==null || !running)return
        val item:ShotImage
        val own:Long
        val permit:Long
        val jpeg:Boolean
        val estimator:DriveVision?
        synchronized(this) {
            if(!running || samples[i]?.stamp==stamp)return
            item=ShotImage(stamp,at,detections?.count { it.cat==0 }?.coerceAtMost(255) ?: -1)
            samples[i]=item
            jpeg=allowed && requested
            estimator=if(extended)vision[i] else null
            if((!jpeg && estimator==null) || !busy[i].compareAndSet(false,true))return
            own=epoch;permit=permissionEpoch
        }
        var owned:Bitmap?=null
        try {
            val scale=minOf(512f/image.width,384f/image.height,1f)
            val w=(image.width*scale).roundToInt().coerceAtLeast(1)
            val h=(image.height*scale).roundToInt().coerceAtLeast(1)
            val copy=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
            owned=copy
            Canvas(copy).drawBitmap(image,null,Rect(0,0,w,h),Paint(Paint.FILTER_BITMAP_FLAG))
            val boxes=detections.orEmpty().filter{it.cat==0 || it.cat==1}.map {
                RectF(it.x1*scale,it.y1*scale,it.x2*scale,it.y2*scale) to it.cat
            }
            thread(name="SR71-camera-"+i,isDaemon=true,priority=Thread.MIN_PRIORITY) {
                try {
                    if(estimator!=null) {
                        val estimate=runCatching { estimator.observe(gray(copy,boxes),at) }.getOrDefault(0)
                        synchronized(this@CameraFeed) {
                            if(epoch==own && running) {signs[i]=estimate; signTime[i]=at}
                        }
                    }
                    if(jpeg) {
                        val bytes=runCatching { encode(copy,boxes) }.getOrNull()
                        synchronized(this@CameraFeed) {
                            if(epoch==own && permit==permissionEpoch && requested && allowed && samples[i]===item) {
                                if(bytes==null)item.failed=true else item.image=bytes
                            }
                        }
                    }
                } finally { copy.recycle();busy[i].set(false) }
            }
        } catch (_:Throwable) {
            owned?.recycle();busy[i].set(false)
            synchronized(this) { item.failed=true }
        }
    }

    private fun gray(image:Bitmap,boxes:List<Pair<RectF,Int>>):IntArray {
        val w=DriveVision.W; val h=DriveVision.H
        val small=Bitmap.createScaledBitmap(image,w,h,true)
        val a=IntArray(w*h)
        try { small.getPixels(a,0,w,0,0,w,h) } finally { if(small!==image)small.recycle() }
        for(k in a.indices){
            val c=a[k]
            a[k]=(77*((c ushr 16) and 255)+150*((c ushr 8) and 255)+29*(c and 255)) ushr 8
        }
        for((rect,_) in boxes){
            val l=(rect.left*w/image.width).toInt().coerceIn(0,w)
            val r=(rect.right*w/image.width).toInt().coerceIn(0,w)
            val t=(rect.top*h/image.height).toInt().coerceIn(0,h)
            val b=(rect.bottom*h/image.height).toInt().coerceIn(0,h)
            if(l<r)for(y in t until b)a.fill(-1,y*w+l,y*w+r)
        }
        return a
    }

    private fun encode(copy:Bitmap,boxes:List<Pair<RectF,Int>>):ByteArray? {
        val canvas=Canvas(copy)
        val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply { style=Paint.Style.STROKE }
        for ((box,category) in boxes) if(category==0){
            pen.color=Color.BLACK;pen.strokeWidth=4f;canvas.drawRect(box,pen)
            pen.color=Color.rgb(255,198,55);pen.strokeWidth=2f;canvas.drawRect(box,pen)
        }
        val out=ByteArrayOutputStream()
        for (quality in intArrayOf(68,45,28)){
            out.reset()
            if(copy.compress(Bitmap.CompressFormat.JPEG,quality,out) && out.size() in 1..SourceWire.MAX_IMAGE)
                return out.toByteArray()
        }
        return null
    }
}
