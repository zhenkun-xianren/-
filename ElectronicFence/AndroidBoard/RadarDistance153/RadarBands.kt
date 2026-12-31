package com.sr71.radar

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import kotlin.math.cos
import kotlin.math.min

internal object RadarBands {
    val RED=Color.rgb(255,82,100)
    val YELLOW=Color.rgb(255,209,72)
    fun colour(level:Int) = if(level>=DistanceLimits.BRAKE) RED else YELLOW
    private val brush=Paint(Paint.ANTI_ALIAS_FLAG)
    private val dashed=DashPathEffect(floatArrayOf(10f,6f),0f)
    private val rect=RectF()
    private val font=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface=Typeface.DEFAULT_BOLD; textAlign=Paint.Align.CENTER
    }
    fun draw(c:Canvas, width:Float, height:Float, cx:Float, cy:Float, scale:Float, down:Boolean,
             viewRange:Double, limits:DistanceLimits, editing:Boolean){
        if(scale<=0 || width<120f || height<125f) return
        val start=if(down)30f else 210f
        val sign=if(down)1 else -1
        val stopR=min(limits.brake/10.0,viewRange).toFloat()*scale
        val warnR=min(limits.warning/10.0,viewRange).toFloat()*scale
        fun curve(r:Float,colour:Int,shade:Boolean,broken:Boolean=false){
            rect.set(cx-r,cy-r,cx+r,cy+r)
            brush.color=colour
            brush.style=if(shade)Paint.Style.FILL else Paint.Style.STROKE
            brush.alpha=if(shade) (if (colour==RED) 55 else 35) else 255
            brush.pathEffect=if(broken)dashed else null;brush.strokeWidth=3f
            c.drawArc(rect,start,120f,shade,brush)
        }
        curve(warnR,YELLOW,true);curve(stopR,RED,true)
        if(limits.warning<=viewRange*10)curve(warnR,YELLOW,false,true)
        if(limits.brake<=viewRange*10)curve(stopR,RED,false)
        fun tag(distance:Int, r:Float, side:Int, label:String,colour:Int){
            val overflow=distance>viewRange*10
            val x=cx+side*r*.809f
            val y=cy+sign*r*.588f
            val ty=(y-sign*38f).coerceIn(22f,height-22f)
            val value=label+" "+DistanceLimits.metres(distance)+"m"+(if(overflow) "↑" else "")
            font.textSize=if(width<450f)12f else 15f
            val w=font.measureText(value)+18f
            val left=if(side<0)12f else width-w-12f
            brush.pathEffect=null;brush.style=Paint.Style.STROKE;brush.strokeWidth=1.4f
            brush.color=colour
            if(!overflow){
                c.drawLine(x,y,x+side*18f,ty,brush)
                c.drawLine(x+side*18f,ty,if(side<0)left+w else left,ty,brush)
                brush.style=Paint.Style.FILL;c.drawCircle(x,y,4f,brush)
            }
            rect.set(left,ty-15f,left+w,ty+15f)
            brush.style=Paint.Style.FILL;brush.color=if(side<0)0xFF341821.toInt() else 0xFF302910.toInt()
            c.drawRoundRect(rect,7f,7f,brush)
            brush.style=Paint.Style.STROKE;brush.color=colour
            c.drawRoundRect(rect,7f,7f,brush)
            font.color=colour
            c.drawText(value,left+w/2f,ty-(font.descent()+font.ascent())/2f,font)
        }
        tag(limits.brake,stopR,-1,"制动",RED)
        tag(limits.warning,warnR,1,"警告",YELLOW)
        if(editing){
            font.textSize=14f;font.color=HudStyle.ACCENT
            c.drawText("距离线预览",cx,height-12f,font)
        }
    }
}

internal class DistanceFlash(context:Context):View(context){
    private val brush=Paint(Paint.ANTI_ALIAS_FLAG)
    var level:Int=0
        set(v){ if(field!=v){field=v;invalidate()} }
    init {
        isClickable=false
        isFocusable=false
        importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    override fun onDraw(canvas:Canvas){
        if(level<DistanceLimits.WARNING)return
        val factor=(.5-.5*cos((SystemClock.uptimeMillis()%1650)*2.0*Math.PI/1650)).toFloat()
        val col=RadarBands.colour(level)
        canvas.drawColor(HudStyle.withAlpha(col, (5+24*factor).toInt()))
        brush.style=Paint.Style.STROKE;brush.color=col;brush.alpha=(90+160*factor).toInt();brush.strokeWidth=8f
        canvas.drawRect(4f,4f,width-4f,height-4f,brush)
        postInvalidateDelayed(65)
    }
}
