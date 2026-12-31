package com.sr71.radar

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Merely opening the menu never starts a network listener. */
internal class RadarDebugMenu(
    c: Context,
    private val onMobile:()->Unit,
    private val onDownload:()->Unit,
    private val onFold:()->Unit
): LinearLayout(c) {
    private val phoneTint="#12E2F4"
    private val pcTint="#89B9FF"
    private val phoneStatus=label("8 位连接码",17,phoneTint,true)
    private val header=row()
    private val phone=choice(true)
    private val computer=choice(false)
    private val collapse=Button(c)
    private val footer=row()
    var onObserve:()->Unit={}
    private var compact=false
    private fun lp(w:Int,h:Int,weight:Float=0f)=LayoutParams(w,h,weight)
    private fun row()=LinearLayout(context).apply {gravity=Gravity.CENTER_VERTICAL}
    private fun bg(color:String,edge:String,r:Float=15f)=GradientDrawable().apply{
        setColor(Color.parseColor(color)); setStroke(1,Color.parseColor(edge));cornerRadius=r
    }
    private fun label(s:String,size:Int,tint:String,bold:Boolean=false)=TextView(context).apply{
        text=s;setTextSize(TypedValue.COMPLEX_UNIT_PX,size.toFloat());setTextColor(Color.parseColor(tint))
        gravity=Gravity.CENTER_VERTICAL;includeFontPadding=false
        if(bold)typeface=Typeface.DEFAULT_BOLD
    }
    private enum class Mark { RADAR, PHONE, COMPUTER, KEY, RIGHT, EXTERNAL }
    private fun glyph(mark:Mark,tint:String) = object:View(context) {
        private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply{
            color=Color.parseColor(tint);style=Paint.Style.STROKE
            strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND
        }
        override fun onDraw(canvas:Canvas){
            val scale=minOf(width,height)/32f
            canvas.save()
            canvas.translate(width/2f,height/2f)
            canvas.scale(scale,scale)
            pen.strokeWidth=if(mark==Mark.PHONE || mark==Mark.COMPUTER) 1.25f else 2.3f
            fun line(x:Float,y:Float,x2:Float,y2:Float)=canvas.drawLine(x,y,x2,y2,pen)
            fun arc(r:Float,start:Float,sweep:Float)=canvas.drawArc(-r,-r,r,r,start,sweep,false,pen)
            when(mark){
                Mark.RADAR->{
                    arc(13f,0f,270f);arc(8f,0f,270f);line(0f,0f,11f,-11f)
                    canvas.drawCircle(0f,0f,1.3f,pen)
                }
                Mark.PHONE->{
                    canvas.drawRoundRect(-5.4f,-8.3f,5.4f,8.3f,1.7f,1.7f,pen)
                    line(-1.5f,6f,1.5f,6f)
                    canvas.translate(0f,1.4f);arc(4.5f,226f,88f);arc(2.4f,226f,88f)
                    canvas.drawPoint(0f,0f,pen)
                }
                Mark.COMPUTER->{
                    canvas.drawRoundRect(-8.5f,-7.4f,8.5f,4.1f,1.5f,1.5f,pen)
                    line(0f,4.1f,0f,7.7f);line(-4f,7.7f,4f,7.7f)
                    line(0f,-5f,0f,1.5f);line(-3f,-1.5f,0f,1.5f);line(0f,1.5f,3f,-1.5f)
                }
                Mark.KEY->{
                    canvas.drawCircle(-6f,0f,6f,pen)
                    line(0f,0f,13f,0f);line(12f,0f,12f,5f);line(6f,0f,6f,4f)
                }
                Mark.RIGHT->{line(-4f,-9f,5f,0f);line(5f,0f,-4f,9f)}
                Mark.EXTERNAL->{line(-8f,8f,8f,-8f);line(-6f,-8f,8f,-8f);line(8f,-8f,8f,6f)}
            }
            canvas.restore()
        }
    }

    private fun choice(mobile:Boolean):LinearLayout {
        val tint=if(mobile)phoneTint else pcTint
        val title=if(mobile)"手机雷达调试" else "电脑程序下载"
        val subtitle=if(mobile)"围栏雷达 1.2.1 · 同步分类" else "下载助手 · 系统无线调试"
        val card=row().apply {
            tag=if(mobile)"debug-mobile" else "debug-computer"
            background=if(mobile)bg("#0D2836","#196478") else bg("#101F36","#32547D")
            setPadding(21,0,21,0); isFocusable=true
            setOnClickListener { if(mobile)onMobile() else onDownload() }
            contentDescription=title+"，"+subtitle+if(mobile)"，8 位连接码" else "，6 位配对码"
        }
        val icon=glyph(if(mobile)Mark.PHONE else Mark.COMPUTER,tint)
        val fill=if(mobile)"#0B3C49" else "#19365B"
        icon.background=bg(fill,fill,16f)
        card.addView(icon,lp(65,65).apply{rightMargin=19})
        val text=LinearLayout(context).apply{ orientation=VERTICAL;gravity=Gravity.CENTER_VERTICAL }
        text.addView(label(title,23,"#F3F9FF",true),lp(-1,31))
        text.addView(label(subtitle,16,"#ABC2D6"),lp(-1,26))
        val key=row()
        key.addView(glyph(Mark.KEY,tint),lp(19,19).apply{rightMargin=6})
        key.addView(if(mobile)phoneStatus else label("6 位配对码",17,tint,true),lp(0,-1,1f))
        text.addView(key,lp(-1,27))
        card.addView(text,lp(0,-2,1f))
        card.addView(glyph(if(mobile)Mark.RIGHT else Mark.EXTERNAL,tint),lp(24,24))
        return card
    }

    init {
        tag="debug-menu";orientation=VERTICAL
        setPadding(18,15,18,18)
        header.addView(glyph(Mark.RADAR,phoneTint),lp(27,27).apply{rightMargin=8})
        header.addView(label("雷达调试",23,"#EEF8FF",true),lp(0,-1,1f))
        header.addView(label("选择连接方式",16,"#ABC2D6"))
        addView(header,lp(-1,38))
        addView(phone,lp(-1,0,1f).apply{topMargin=17})
        addView(computer,lp(-1,0,1f).apply{topMargin=14})
        collapse.apply {
            tag="debug-menu-fold";text="收起面板"
            minHeight=0;setPadding(0,0,0,0)
            setTextSize(TypedValue.COMPLEX_UNIT_PX,18f);typeface=Typeface.DEFAULT_BOLD
            background=bg("#0C3343","#216477",13f);setTextColor(Color.parseColor("#C9F9FF"))
            setOnClickListener { onFold() }
        }
        footer.addView(Button(c).apply {
            text="人员识别优化"; tag="debug-observe"
            minHeight=0;setPadding(0,0,0,0)
            setTextSize(TypedValue.COMPLEX_UNIT_PX,18f);typeface=Typeface.DEFAULT_BOLD
            background=bg("#113B37","#278370",13f);setTextColor(Color.parseColor("#78FFD5"))
            setOnClickListener { onObserve() }
        },lp(0,-1,1.4f).apply { rightMargin=12 })
        footer.addView(collapse,lp(0,-1,1f))
        addView(footer,lp(-1,53).apply { topMargin=17 })
    }

    override fun onMeasure(w:Int,h:Int) {
        val small=MeasureSpec.getMode(h)!=MeasureSpec.UNSPECIFIED && MeasureSpec.getSize(h)<380
        if(small!=compact){
            compact=small
            if(small)setPadding(14,6,14,7) else setPadding(18,15,18,18)
            header.layoutParams.height=if(small)32 else 38
            footer.layoutParams.height=if(small)44 else 53
            for(v in listOf(phone,computer,footer)) {
                (v.layoutParams as LayoutParams).topMargin=if(small)7 else if(v==computer)14 else 17
            }
        }
        super.onMeasure(w,h)
    }
    fun update(phase:DebugPhase?){
        phoneStatus.text=when(phase){
            DebugPhase.CONNECTED -> "手机已连接 · 只读共享"
            DebugPhase.STARTING -> "正在开启共享"
            DebugPhase.WAITING -> "共享中 · 查看 8 位连接码"
            null, DebugPhase.CLOSED -> "8 位连接码"
            else -> "共享未开启 · 点此查看"
        }
        phone.contentDescription="手机雷达调试，"+phoneStatus.text
    }
}
