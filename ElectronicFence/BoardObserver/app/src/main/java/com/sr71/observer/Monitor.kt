package com.sr71.observer

import android.graphics.*
import com.sr71.radar.ui.*
import com.sr71.radar.control.Sr71Analysis
import android.view.*
import kotlin.math.*

internal class Monitor(private val activity:MainActivity):View(activity) {
    private val live=ArrayList<Shot>()
    private var review:List<Shot>?=null
    private var index=0
    private val marks=mutableMapOf<Tag,String>()
    var unsaved=false
        private set
    val inReview get()=review!=null
    private var portInfo=""
    private var sharing:String?=null
    private var sensor=1
    private var selected:Int?=null
    private var hold=2
    private var range=12
    private var playing=false
    private var screenScale=1f
    private var left=0f
    private var top=0f
    private val frames get()=review?:live
    private val cursor get()=if(inReview)index else live.lastIndex
    private val buttons=mutableListOf<Pair<RectF,()->Unit>>()
    private var drag=false
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private lateinit var c:Canvas
    private val bg=HudStyle.BG
    private val panel=0xff081423.toInt()
    private val raised=0xff10202e.toInt()
    private val stroke=HudStyle.GRID_MAJOR
    private val text=HudStyle.TXT
    private val sub=0xff97adc1.toInt()
    private val cyan=HudStyle.ACCENT
    private val teal=0xff003640.toInt()
    private val gold=HudStyle.AMBER
    private val green=HudStyle.NEON
    private val warm=0xff402f1e.toInt()
    private fun color(label:String)=HudStyle.LABEL_COLORS[label]?:text
    init {isClickable=true;isFocusable=true}
    fun clearLive(direction:Int){live.clear();if(!inReview){selected=null;sensor=direction}}
    fun update(shot:Shot,status:String,link:String?){
        live.add(shot)
        while(live.size>301 || live.first().time<shot.time-30000) live.removeAt(0)
        portInfo=status
        sharing=link
        if(!inReview || playing) hud.tickFrame()
        if(playing && inReview){
            if(index<frames.lastIndex)index++ else playing=false
        }
        invalidate()
    }
    private fun freeze() {
        if(!inReview) {review=live.toList();index=frames.lastIndex}
        playing=false
    }
    fun resumeLive(){
        playing=false;review=null;marks.clear();selected=null;unsaved=false
        invalidate()
    }
    fun saved(clip:Clip){if(review===clip.frames && marks==clip.marks && hold==clip.hold)unsaved=false}
    private fun mark(id:Int,label:String) {
        freeze()
        val key=Tag(frames[index].time,sensor,id)
        if(marks[key]==label) marks.remove(key) else marks[key]=label
        unsaved=true
    }
    private fun box(x:Float,y:Float,w:Float,h:Float,fill:Int,border:Int=0,r:Float=12f){
        paint.color=fill;paint.style=Paint.Style.FILL
        c.drawRoundRect(x,y,x+w,y+h,r,r,paint)
        if(border!=0){
            paint.color=border;paint.style=Paint.Style.STROKE;paint.strokeWidth=1.3f
            c.drawRoundRect(x,y,x+w,y+h,r,r,paint)
        }
    }
    private fun line(x:Float,y:Float,u:Float,v:Float,ink:Int=stroke,width:Float=1f) {
        paint.style=Paint.Style.STROKE;paint.strokeWidth=width;paint.color=ink
        c.drawLine(x,y,u,v,paint)
    }
    private fun dot(x:Float,y:Float,r:Float,ink:Int,width:Float=0f){
        paint.color=ink;paint.strokeWidth=width
        paint.style=if(width==0f)Paint.Style.FILL else Paint.Style.STROKE
        c.drawCircle(x,y,r,paint)
    }
    private fun label(s:String,x:Float,y:Float,size:Float=17f,ink:Int=text,bold:Boolean=false,
                      centered:Boolean=false,maxWidth:Float=999f) {
        paint.typeface=if(bold)Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        paint.textSize=size
        val width=paint.measureText(s)
        if(width>maxWidth)paint.textSize=size*maxWidth/width
        paint.color=ink;paint.style=Paint.Style.FILL
        paint.textAlign=if(centered) Paint.Align.CENTER else Paint.Align.LEFT
        c.drawText(s,x,y-(paint.ascent()+paint.descent())/2,paint)
    }
    private fun action(x:Float,y:Float,w:Float,h:Float,fn:()->Unit){
        buttons.add(RectF(x,y,x+w,y+h) to fn)
    }
    private fun button(s:String,x:Float,y:Float,w:Float,h:Float,fg:Int=text,fill:Int=raised,
                       enabled:Boolean=true,fn:()->Unit){
        box(x,y,w,h,if(enabled)fill else panel,
            if(enabled && (fill==warm || fill==teal))fg else stroke,9f)
        label(s,x+w/2,y+h/2,17f,if(enabled)fg else 0xff62798e.toInt(),true,true,w-12)
        if(enabled)action(x,y,w,h,fn)
    }
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        buttons.clear()
        c=canvas
        canvas.drawColor(bg)
        screenScale=min(width/1280f,height/800f)
        left=(width-1280*screenScale)/2
        top=(height-800*screenScale)/2
        c.save()
        c.translate(left,top);c.scale(screenScale,screenScale)
        val shot=frames.getOrNull(cursor)
        if(shot!=null){
            val sample=shot.samples[sensor]
            val rows=sample?.hits.orEmpty().sortedBy{it.target.range}
            // val hit=rows.find{it.id==selected}?:rows.firstOrNull{it.trial(hold)=="疑似人"}?:rows.firstOrNull{it.trial(hold)==PAUSED}?:rows.firstOrNull()
            val hit=rows.find{it.id==selected}?:rows.firstOrNull{it.trial(hold)=="疑似人"}?:rows.firstOrNull()
            header(shot)
            chart(shot,rows,hit)
            compare(shot,rows,hit)
            timeline(shot)
        }
        c.restore()
    }
    private val hud=RadarHudView(activity).apply {layout(0,0,812,630)}
    private val prox=ProxBarView(activity).apply {layout(0,0,86,16)}
    private val clock=java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.US)
    private val bar=0xff0a1622.toInt()
    private val chip=0xff0b141d.toInt()
    private fun pill(x:Float,y:Float,w:Float,h:Float,s:String,active:Boolean,fn:()->Unit) {
        box(x,y,w,h,if(active)cyan else chip,if(active)cyan else stroke,h/2)
        label(s,x+w/2,y+h/2,14f,if(active)bg else sub,true,true,w-6)
        action(x,y,w,h,fn)
    }
    private fun header(f:Shot){
        box(0f,0f,1280f,56f,bar,0,0f)
        paint.shader=LinearGradient(0f,56f,1280f,56f,intArrayOf(bg,HudStyle.GOLD,bg),null,Shader.TileMode.CLAMP)
        line(0f,57f,1280f,57f,HudStyle.GOLD,2f)
        paint.shader=null
        label("电子围栏",16f,19f,16f,gold,true)
        label("SR71  77GHz   毫米波雷达  ×4    ·    CAN    ·    只读观测",16f,40f,11f,HudStyle.TXT_DIM)
        label("叉车雷达观测系统",625f,28f,20f,text,true,true)
        for((i,r) in listOf(8,12,20).withIndex()){
            pill(749f+94*i,12f,88f,32f,r.toString()+"M",range==r){range=r}
        }
        label(clock.format(java.util.Date()),1040f,28f,17f,cyan,true)
        for(s in 1..4){
            val online=s in f.samples
            val ink=if(online)green else HudStyle.TXT_DIM
            label(names[s],1130f+34*(s-1),28f,13f,ink,true)
            dot(1151f+34*(s-1),28f,4.5f,ink)
        }
    }
    private fun chart(f:Shot,hits:List<Hit>,hit:Hit?){
        val sample=f.samples[sensor]
        val backwards=sensor==2
        val scale=min(772f/(range*1.732f),420f/range)
        fun shown(p:Hit)=p.target.distLong>=0 && p.target.range<=range+0.05 &&
            abs(p.target.distLat)<=p.target.distLong*1.733+0.05
        val visible=hits.filter(::shown)
        hud.viewRange=range.toDouble()
        hud.dirDown=backwards
        hud.connected=sample!=null
        hud.modeText=when{inReview -> if(f.demo)"DEMO  /  REPLAY" else "REPLAY"
            f.demo->"DEMO";sample==null->"OFFLINE";else->"LIVE"}
        hud.blink=f.time/500%2==0L
        hud.offHint=when{
            sample==null->"等待"+names[sensor]+"雷达完整数据"
            hits.isEmpty()->"通道在线，未检测到目标"
            visible.isEmpty()->"目标在当前视野外"
            else->null
        }
        hud.selectedId=hit?.id?:-1
        hud.targets=visible.map{it.target}
        hud.labels=visible.associate{it.id to (it.trial(hold) to it.speed)}
        hud.clusters=Sr71Analysis.clusterTargets(hud.targets)
        val paths=mutableMapOf<Int,List<List<Pair<Double,Double>>>>()
        val tracks=visible.filter{it.trial(hold)!="固定物"}.take(32)
        if(tracks.isNotEmpty()){
            val previous=(cursor downTo maxOf(0,cursor-36)).map{frames[it].samples[sensor]?.hits?.associateBy(Hit::id)}
            for(p in tracks){
                val track=mutableListOf<Pair<Double,Double>>()
                var prev=p
                for(map in previous){
                    val old=map?.get(p.id)?:break
                    if(!shown(old) || hypot(old.target.distLong-prev.target.distLong,
                            old.target.distLat-prev.target.distLat)>1.0)break
                    track.add(old.target.distLong to old.target.distLat)
                    prev=old
                }
                paths[p.id]=listOf(track)
            }
        }
        hud.trails=paths
        c.save()
        c.translate(0f,58f);c.clipRect(0,0,812,630)
        hud.draw(c)
        c.restore()
        for(p in visible.asReversed()){
            val x=406f+(p.target.distLat*scale).toFloat()
            val y=58f+(if(backwards)90f else 540f)+(p.target.distLong*scale*(if(backwards)1 else -1)).toFloat()
            action(x-26,y-26,52f,52f){selected=p.id}
        }
        /* 1.1.1 仅停车观测，暂存行车逻辑。
        val scene=when(f.source){
            "forward"->"叉车前进"
            "reverse"->"叉车倒车"
            "turn"->"叉车转向"
            else->"行人走停"
        }
        */
        val scene="行人走停"
        val words=when{
            inReview->"片段回看   ·   "+(if(f.demo)"模拟" else "实测")
            f.demo->"模拟   ·   "+scene
            else->f.source+"   ·   "+portInfo
        }
        label(words,643f,87f,15f,if(f.demo || inReview)gold else cyan,true,true,261f)
        /* 1.1.1 仅停车观测，暂存行车逻辑。
        val ref=f.reference
        val moving=ref.active
        val state=when{ref.turning->"转向待核   ·   "+ref.sensors+" 路一致"; moving->"背景补偿中   ·   "+ref.sensors+" 路  "+ref.supporting+" 点";else->"未补偿   ·   "+ref.reason}
        */
        val legend=(listOf("疑似人")+visible.map{it.trial(hold)}).distinct().take(4)
        for((i,n) in legend.withIndex()){
            dot(40f+i*99,655f,5f,color(n));label(n,53f+i*99,655f,15f,sub)
        }
        // label(state,619f,655f,16f,if(moving)cyan else if(ref.turning)gold else sub,true,true,312f)
        label("停车模式   ·   仅限叉车静止时使用",619f,655f,16f,gold,true,true,312f)
        box(0f,688f,1280f,112f,bar,0,0f)
        label("显示",12f,716f,13f,sub)
        label("状态",299f,716f,13f,sub)
        for(i in 1..4){
            pill(43f+62*(i-1),694f,58f,44f,names[i],sensor==i){sensor=i;selected=null}
            val x=330f+88*(i-1)
            val on=i in f.samples
            val ink=if(on)green else HudStyle.TXT_DIM
            box(x,694f,84f,44f,if(on)0xff14352a.toInt() else chip,if(on)green else stroke,22f)
            label(names[i]+"雷达 "+if(on)"在线" else "离线",x+42,716f,13f,ink,true,true,77f)
            action(x,694f,84f,44f){sensor=i;selected=null}
        }
        label(names[sensor]+"雷达  ▪  视野 "+range+"M  ▪  "+(if(sample==null)"离线" else "目标 "+hits.size),
            703f,716f,16f,cyan,true,maxWidth=245f)
        label("最近目标距离",975f,702f,11f,sub)
        val near=hits.firstOrNull()?.target?.range
        label(near?.let{num(it)+" m"}?:"—",975f,724f,20f,if(near==null)sub else green,true)
        label("目标 "+hits.size+" 个",1090f,722f,13f,sub)
        prox.viewRange=range.toDouble()
        prox.nearest=near
        c.save()
        c.translate(1178f,714f);prox.draw(c)
        c.restore()
    }
    private fun compare(f:Shot,rows:List<Hit>,hit:Hit?) {
        // Same right-hand column as the two original video panes.
        box(820f,66f,452f,254f,panel,stroke,7f)
        box(820f,328f,452f,254f,panel,stroke,7f)
        val sample=f.samples[sensor]
        val t=hit?.target
        val caption=names[sensor]+"雷达"+(hit?.let{"    /    目标 #"+it.id}?:"    /    未选目标")
        label(caption,836f,96f,19f,text,true)
        button("上一点",1082f,76f,81f,40f,sub,raised,rows.size>1){selected=rows[(rows.indexOf(hit)-1+rows.size)%rows.size].id}
        button("下一点",1172f,76f,84f,40f,sub,raised,rows.size>1){selected=rows[(rows.indexOf(hit)+1)%rows.size].id}
        line(836f,126f,1256f,126f)
        val titles=listOf("横向 / m","纵向 / m","距离 / m","相对速度 m/s")
        val values=if(t==null)List(4){"—"} else listOf(num(t.distLat),num(t.distLong),num(t.range),num(hit.speed,2))
        for(i in 0..3){
            label(titles[i],836f+109*i,146f,14f,sub)
            label(values[i],836f+109*i,176f,23f,text,true)
        }
        val original=hit?.base?:"—"
        val alt=hit?.trial(hold)?:"—"
        for(i in 0..1){
            val x=836f+218*i
            val n=if(i==0)original else alt
            val ink=if(hit==null)sub else color(n)
            val changed=i==1 && alt!=original
            box(x,203f,202f,75f,if(changed)warm else raised,if(changed)gold else stroke,8f)
            label(if(i==0)"原版判断" else "试验判断",x+14,222f,15f,sub)
            label(n,x+14,254f,23f,ink,true)
            if(changed)label("有差异",x+128,254f,14f,gold,true)
        }
        /* 1.1.1 仅停车观测，暂存行车逻辑。
        val prediction=hit?.prediction
        val speedText=prediction?.relative?.let{"相对背景 "+num(it,2)+" m/s    "}.orEmpty()
        */
        val hint=when {
            hit==null -> if(sample==null)"等待完整目标数据，离线不表示无人。" else "当前方向没有目标点。"
            /* 1.1.1 仅停车观测，暂存行车逻辑。
            f.reference.turning && prediction!=null -> "多路呈转动特征，目标保留，人员身份待确认"
            alt==PAUSED -> "曾有行走迹象，仍有回波。请核对停留人员。"
            prediction!=null && alt=="疑似人" && prediction.sinceWalk!=null ->
                "此前有行走迹象，暂留 "+num(prediction.sinceWalk/1000.0)+" / "+hold+" 秒"
            prediction!=null -> speedText+when(alt) {
                BACKGROUND -> "与背景同动，可能有静止人员"
                UNCERTAIN -> "证据不足，保留目标待确认"
                FAST -> "移动较快，类别不确定"
                else -> "连续位移符合行走特征"
            }
            */
            alt!=original -> "原版转为固定物约 "+num((hit.stopped?:0L)/1000.0)+" 秒，暂留疑似人"
            // f.reference.active -> "该方向等待新测量，暂用原版判断"
            hold==0 -> "未启用停留延长，当前按原版判断"
            // else -> "背景未补偿，使用原版判断与短暂停留"
            else -> "按目标速度与轨迹判断，行人停留延长 "+hold+" 秒"
        }
        label(hint,836f,299f,15f,if(alt!=original)gold else sub,maxWidth=419f)
        label("短暂停留",836f,369f,17f,text,true)
        for((i,s) in listOf(0,1,2,3,5).withIndex()){
            button(if(s==0)"关闭" else s.toString()+" s",928f+i*67,346f,60f,46f,
                if(hold==s)bg else sub,if(hold==s)cyan else raised){
                if(hold!=s && marks.isNotEmpty())unsaved=true
                hold=s
            }
        }
        line(836f,408f,1256f,408f)
        label("人工标注",836f,435f,18f,text,true)
        val tag=hit?.let{marks[Tag(f.time,sensor,it.id)]}
        val noPoint=Tag(f.time,sensor,-1) in marks
        val stats=score(frames,marks,hold)
        label("已标 "+stats.labelled+" 个目标  ·  无点 "+stats.noPoint+" 条",1040f,435f,15f,sub,maxWidth=214f)
        for((i,name) in listOf("是人","不是人","有人无点").withIndex()){
            val marked=if(i==2)noPoint else tag==name
            button((if(marked)"✓  " else "")+name,836f+i*143,462f,134f,48f,
                if(marked)cyan else text,if(marked)teal else raised,if(i==2)sample!=null else hit!=null){
                mark(if(i==2)-1 else hit!!.id,name)
            }
        }
        if(stats.labelled>0){
            // label("判人错误   原版 "+stats.originalErrors+"  /  试验 "+stats.trialErrors+"      未定类 "+stats.undecided,836f,533f,17f,cyan,true,maxWidth=419f)
            label("判人错误   原版 "+stats.originalErrors+"  /  试验 "+stats.trialErrors,836f,533f,17f,cyan,true,maxWidth=419f)
            label("已标为人的目标若未提示为人，计入漏判。",836f,559f,14f,sub,maxWidth=417f)
        }else label(if(inReview)"再点取消标注。导出 CSV 可保留数据和标签。" else "标注时自动暂停画面，后台继续采集。",836f,546f,15f,sub,maxWidth=417f)
        label("数据来源",821f,605f,15f,text,true)
        label(if(f.demo)"模拟数据  ·  未连接硬件" else "仅接收雷达数据  ·  无控制输出",985f,605f,14f,
            if(f.demo)gold else green,true,maxWidth=280f)
        button(if(f.demo)"模拟演示  ▾" else "实测  "+f.source+"  ▾",820f,623f,220f,55f,
            if(f.demo)gold else cyan,if(f.demo)warm else teal){activity.sourceMenu()}
        button(if(sharing==null)"连接电脑 / 手机" else "共享 · "+sharing,1051f,623f,221f,55f,
            if(sharing==null)text else cyan,if(sharing==null)raised else teal){activity.shareMenu()}
    }
    private fun timeline(f:Shot){
        val last=frames.last()
        val start=frames.first().time
        val duration=last.time-start
        label(if(inReview)"片段回看" else "最近 30 秒",14f,760f,15f,text,true)
        label(if(inReview && last.time==f.time)"片段末尾" else if(inReview)"−"+num((last.time-f.time)/1000.0)+" s" else "已缓存 "+num(duration/1000.0)+" s",
            14f,781f,13f,if(inReview)gold else cyan)
        val begin=143f;val end=777f
        label("橙色为差异  ·  青色为标注",begin,752f,12f,sub)
        if(sharing=="已连接")label("正在共享实时目标",620f,752f,12f,green)
        fun at(ts:Long)=begin+(end-begin)*(ts-start)/max(1L,duration).toFloat()
        line(begin,777f,end,777f,stroke,5f)
        if(frames.size>1){
            for(frame in frames){
                val x=at(frame.time)
                val sample=frame.samples[sensor]?:continue
                val diff=sample.hits.any{it.base!=it.trial(hold)}
                line(x,if(diff)763f else 770f,x,785f,if(diff)gold else 0xff39627b.toInt(),2f)
            }
            marks.keys.filter{it.sensor==sensor}.forEach{dot(at(it.time),762f,4f,cyan)}
        }
        dot(at(f.time),777f,8f,text)
        button(if(!inReview)"暂停回看" else if(playing)"暂停" else "播放",821f,744f,140f,47f,
            if(inReview)gold else bg,if(inReview)warm else cyan){
            if(!inReview)freeze() else {
                if(index==frames.lastIndex)index=0
                playing=!playing
            }
        }
        button("返回实时",973f,744f,139f,47f,cyan,raised,inReview){activity.leaveClip()}
        button("导出 CSV",1124f,744f,145f,47f,text,raised){
            freeze()
            activity.export(Clip(frames,marks.toMap(),hold))
        }
    }
    private fun seek(x:Float){
        freeze()
        val t=((x-143)/634f).coerceIn(0f,1f)*(frames.last().time-frames.first().time)
        index=frames.indices.minByOrNull { abs((frames[it].time-frames.first().time)-t) }?:0
    }
    override fun onTouchEvent(e:MotionEvent):Boolean {
        val x=(e.x-left)/screenScale
        val y=(e.y-top)/screenScale
        if(frames.isEmpty())return true
        when(e.actionMasked){
            MotionEvent.ACTION_DOWN -> {
                drag=x in 128f..795f && y in 746f..799f
                if(drag)seek(x)
            }
            MotionEvent.ACTION_MOVE -> if(drag)seek(x)
            MotionEvent.ACTION_UP -> {
                if(drag)seek(x) else {
                    performClick()
                    buttons.lastOrNull{it.first.contains(x,y)}?.second?.invoke()
                }
                drag=false
            }
            MotionEvent.ACTION_CANCEL -> drag=false
        }
        invalidate()
        return true
    }
    override fun performClick():Boolean {super.performClick();return true}
}
