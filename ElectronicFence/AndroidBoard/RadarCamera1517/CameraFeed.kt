package com.sr71.radar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.sr71.diagnostics.SourceWire
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** A read-only tap. No references to camera addresses, controls, or saved recordings. */
internal class CameraFeed {
    private data class Shot(val stamp:Long,val at:Long,val count:Int,
        var image:ByteArray=byteArrayOf())
    private val shots=arrayOfNulls<Shot>(2)
    private val compressing=AtomicBoolean()
    private var active=false
    private var allowed=false
    private var requested=false
    private var personOn=false
    private var ai=0
    private var radar=0
    private var camera=0
    private var updated=-1L
    private var generation=0L

    @Synchronized fun allow(value:Boolean) {
        allowed=value
        if (!value) discardImages()
    }
    @Synchronized fun session(value:Boolean) {
        active=value
        requested=false
        discardImages()
        shots.fill(null)
    }
    @Synchronized fun preview(value:Boolean) {
        requested=value
        if (!value) discardImages()
    }
    private fun discardImages() {
        generation++
        shots.forEach { it?.image=byteArrayOf() }
    }

    @Synchronized fun status(at:Long, people:Boolean, aiMask:Int, radarMask:Int, videoMask:Int) {
        updated=at; personOn=people; ai=aiMask; radar=radarMask; camera=videoMask
        for (i in 0..1) if ((ai and (1 shl i))==0) shots[i]=null
    }

    @Synchronized fun snapshot(now:Long):SourceWire.State {
        val fresh=updated>=0 && now-updated in 0L..1000L
        fun view(i:Int):SourceWire.View {
            val s=shots[i] ?: return SourceWire.View()
            if (!fresh || now-s.at !in 0L until 3000L || ai and (1 shl i)==0) return SourceWire.View()
            val image=if(active && allowed && requested) s.image else byteArrayOf()
            s.image=byteArrayOf() // each snapshot is sent only once
            return SourceWire.View(s.count,(now-s.at).toInt(),image)
        }
        return SourceWire.State(personOn,if(fresh) ai else 0,if(fresh) radar else 0,
            if(fresh) camera else 0,allowed,view(0),view(1))
    }

    // Called by the existing AI worker before coordinates are scaled back to the source video.
    // A slow phone can never queue images or hold up radar processing.
    fun offer(index:Int, stamp:Long?, at:Long, image:Bitmap, detections:List<AiDet>) {
        if (stamp==null) return
        val item:Shot
        val token:Long
        synchronized(this) {
            if (!active || ai and (1 shl index)==0 || shots[index]?.stamp==stamp) return
            item=Shot(stamp,at,detections.count { it.cat==0 }.coerceAtMost(255))
            shots[index]=item
            if (!allowed || !requested || !compressing.compareAndSet(false,true)) return
            token=generation
        }
        var temp:Bitmap?=null
        try {
            val k=minOf(512f/image.width,384f/image.height,1f)
            val width=(image.width*k).roundToInt().coerceAtLeast(1)
            val height=(image.height*k).roundToInt().coerceAtLeast(1)
            val copy=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
            temp=copy
            val canvas=Canvas(copy)
            val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(image,null,Rect(0,0,width,height),paint)
            paint.style=Paint.Style.STROKE
            for (d in detections) if (d.cat==0) {
                paint.color=Color.BLACK; paint.strokeWidth=4f
                canvas.drawRect(k*d.x1,k*d.y1,k*d.x2,k*d.y2,paint)
                paint.color=Color.rgb(255,198,55);paint.strokeWidth=2f
                canvas.drawRect(k*d.x1,k*d.y1,k*d.x2,k*d.y2,paint)
            }
            thread(name="SR71-preview",isDaemon=true,priority=Thread.MIN_PRIORITY) {
                try {
                    val bytes=ByteArrayOutputStream()
                    for (quality in intArrayOf(65,40)) {
                        bytes.reset()
                        if (copy.compress(Bitmap.CompressFormat.JPEG,quality,bytes) &&
                            bytes.size() in 1..SourceWire.MAX_IMAGE) {
                            synchronized(this@CameraFeed) {
                                if (token==generation && shots[index]===item && active && allowed && requested)
                                    item.image=bytes.toByteArray()
                            }
                            break
                        }
                    }
                } catch (_:Exception) { /* skip this preview */ }
                finally { copy.recycle(); compressing.set(false) }
            }
        } catch (_:Throwable) {
            temp?.recycle()
            compressing.set(false)
        }
    }
}
