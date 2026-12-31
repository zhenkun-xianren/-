package com.sr71.radar

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.*
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

/** Keep the camera Ethernet interface out of the way when a mobile hotspot is available. */
internal object DebugNetwork {
    @Suppress("DEPRECATION")
    fun address(c: Context): Inet4Address? {
        val wifi = linkedSetOf<Inet4Address>()
        val wired = linkedSetOf<Inet4Address>()
        runCatching {
            val manager = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            for (network in manager.allNetworks) {
                val caps = manager.getNetworkCapabilities(network) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                val list = when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> wifi
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> wired
                    else -> continue
                }
                val addresses = manager.getLinkProperties(network)?.linkAddresses ?: continue
                for (link in addresses) {
                    val ip = link.address
                    if (ip is Inet4Address && ip.isSiteLocalAddress) list.add(ip)
                }
            }
        }
        // Some board ROMs do not list a Wi-Fi connection without internet in allNetworks.
        if (wifi.isEmpty()) runCatching {
            for (nic in Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp || nic.isLoopback) continue
                val list = when {
                    nic.name.startsWith("wlan") -> wifi
                    nic.name.startsWith("eth") -> wired
                    else -> continue
                }
                for (ip in Collections.list(nic.inetAddresses)) {
                    if (ip is Inet4Address && ip.isSiteLocalAddress) list.add(ip)
                }
            }
        }
        return wifi.firstOrNull() ?: wired.firstOrNull()
    }
}

private fun colour(s: String) = Color.parseColor(s)
private fun plate(bg: String, edge: String, radius: Float=12f, width: Int=1) = GradientDrawable().apply {
    setColor(colour(bg)); setStroke(width,colour(edge)); cornerRadius=radius
}

private class DebugButton(c: Context): Button(c) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth=1.9f; strokeCap=Paint.Cap.ROUND }
    private var dot = 0
    init {
        tag="debug-open"; text="雷达调试"
        setTextSize(TypedValue.COMPLEX_UNIT_PX,17f)
        typeface=Typeface.DEFAULT_BOLD
        minWidth=0; minHeight=0
        setPadding(28,0,0,0)
        update(false, null)
    }
    fun update(expanded: Boolean, phase: DebugPhase?) {
        val on = if (expanded) "#00E4F5" else "#07333F"
        setTextColor(colour(if(expanded) "#04222D" else "#00E4F5"))
        background=plate(on,"#00E4F5",17f,2)
        dot=when {
            expanded || phase==null -> 0
            phase==DebugPhase.CONNECTED -> colour("#56EE99")
            phase==DebugPhase.WAITING || phase==DebugPhase.STARTING -> colour("#FFC659")
            else -> colour("#F17B65")
        }
        contentDescription="雷达调试"+when(phase) {
            null -> ""
            DebugPhase.CONNECTED -> "，手机已连接"
            DebugPhase.WAITING -> "，等待手机连接"
            DebugPhase.STARTING -> "，正在启动"
            else -> "，共享未开启"
        }
        invalidate()
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) {
        super.onSizeChanged(w,h,oldw,oldh)
        setPadding(if(w>=120) 28 else 0,0,0,0)
    }
    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        if(width>=120) {
            val x=width/2f-45f; val y=height/2f
            ink.color=currentTextColor; ink.style=Paint.Style.STROKE
            c.drawRoundRect(x,y-9,x+11,y+9,2f,2f,ink)
            c.drawLine(x+4,y+6,x+7,y+6,ink)
            c.drawArc(x+5,y-6,x+17,y+6,-41f,82f,false,ink)
            c.drawArc(x+1,y-10,x+21,y+10,-41f,82f,false,ink)
        }
        if(dot!=0) {
            ink.style=Paint.Style.FILL; ink.color=colour("#071624")
            c.drawCircle(width-7f,7f,7f,ink)
            ink.color=dot; c.drawCircle(width-7f,7f,5.5f,ink)
        }
    }
}

internal class RadarDebugPanel(c:Context): FrameLayout(c) {
    private val entry=DebugButton(c)
    val button: Button get()=entry
    private val app=c.applicationContext
    private val mobile=ScrollView(c).apply { isFillViewport=true;visibility=GONE }
    private val menu=RadarDebugMenu(c,::openMobile,{ DownloadSettings.open(c) },::fold)
    @Volatile private var link:RadarDebugLink?=null
    private var shown:DebugPhase?=null
    private val status=label("",22,"#FFD064",true)
    private val note=label("",16,"#A2B8CC")
    private val ip=label("—",24,"#E6F3FF",true)
    private val pin=label("—",31,"#00E4F5",true)
    private val guide=label("",16,"#C5D8E8")
    private val keep=action("收起面板","debug-fold",true)
    private val wifiIcon:View
    private val resizePanel:(Boolean)->Unit
    private var compact=false
    private val refresh=object:Runnable {
        override fun run() {
            val current=link ?: return
            if(shown!=current.phase) render()
            if(shown==DebugPhase.STARTING || shown==DebugPhase.WAITING || shown==DebugPhase.CONNECTED)
                postDelayed(this,350)
        }
    }

    private fun label(value:String, size:Int, tint:String, bold:Boolean=false)=TextView(context).apply {
        text=value; setTextColor(colour(tint)); setTextSize(TypedValue.COMPLEX_UNIT_PX,size.toFloat())
        includeFontPadding=false; gravity=Gravity.CENTER_VERTICAL
        if(bold) typeface=Typeface.DEFAULT_BOLD
    }
    private fun action(value:String,key:String,primary:Boolean)=Button(context).apply {
        text=value;tag=key; isAllCaps=false; typeface=Typeface.DEFAULT_BOLD
        minWidth=0;minHeight=0;setPadding(0,0,0,0)
        setTextSize(TypedValue.COMPLEX_UNIT_PX,18f)
        setTextColor(colour(if(primary)"#04212A" else "#DAE8F2"))
        background=if(primary) plate("#00E4F5","#00E4F5") else plate("#102536","#39526A")
    }
    private fun lp(w:Int,h:Int,weight:Float=0f)=LinearLayout.LayoutParams(w,h,weight)
    private fun row()=LinearLayout(context).apply { gravity=Gravity.CENTER_VERTICAL }
    init {
        tag="debug-panel"; isClickable=true; visibility=GONE
        background=plate("#0A1928","#34516A")
        val body=LinearLayout(c).apply { orientation=LinearLayout.VERTICAL;setPadding(17,12,17,14) }
        addView(menu,LayoutParams(-1,-1))
        addView(mobile,LayoutParams(-1,-1))
        mobile.addView(body,LayoutParams(-1,-2))
        fun gap()=body.addView(View(c),lp(-1,4,1f))
        val title=row()
        title.addView(action("←","debug-back",false).apply {
            contentDescription="返回调试入口"
            setTextSize(TypedValue.COMPLEX_UNIT_PX,24f)
            setOnClickListener { showMenu() }
        },lp(50,44).apply{rightMargin=12})
        title.addView(label("手机雷达调试",23,"#E5F2FC",true),lp(0,-2,1f))
        title.addView(label("只读共享",16,"#89DDF0"))
        body.addView(title,lp(-1,44))
        gap()
        val connection=row()
        val icon=object:View(c) {
            private val ink=Paint(Paint.ANTI_ALIAS_FLAG).apply {strokeWidth=3.2f;strokeCap=Paint.Cap.ROUND}
            override fun onDraw(canvas:Canvas){
                ink.color=status.currentTextColor
                ink.style=Paint.Style.STROKE
                for(r in 6..20 step 7) canvas.drawArc(25f-r,35f-r,25f+r,35f+r,226f,88f,false,ink)
                ink.style=Paint.Style.FILL;canvas.drawCircle(25f,35f,2.4f,ink)
            }
        }
        icon.background=plate("#112B3C","#112B3C")
        wifiIcon=icon
        connection.addView(icon,lp(50,50).apply{rightMargin=13})
        status.tag="debug-status"
        connection.addView(LinearLayout(c).apply {
            orientation=LinearLayout.VERTICAL
            addView(status,lp(-1,28))
            addView(note,lp(-1,24))
        },lp(0,-2,1f))
        body.addView(connection,lp(-1,54))
        gap()
        val numbers=LinearLayout(c).apply {
            orientation=LinearLayout.VERTICAL
            background=plate("#071420","#24465C")
            setPadding(16,1,16,1)
        }
        fun field(name:String, key:String, value:TextView) {
            val line=row()
            line.addView(label(name,17,"#ADC6DB"),lp(0,-2,1f))
            value.typeface=Typeface.create(Typeface.MONOSPACE,Typeface.BOLD)
            value.tag=key; value.isSaveEnabled=false
            line.addView(value)
            numbers.addView(line,lp(-1,50))
        }
        field("安卓板 IP","debug-ip",ip)
        numbers.addView(View(c).apply{setBackgroundColor(colour("#203849"))},lp(-1,1))
        field("8 位连接码","debug-pin",pin)
        body.addView(numbers,lp(-1,-2))
        gap()
        val version=row()
        version.addView(label("围栏雷达 1.2.0",18,"#E8F5FF",true),lp(0,-2,1f))
        version.addView(label("前 / 后 / 左 / 右   1 / 2 / 3 / 4",14,"#8BAAC3"))
        body.addView(version,lp(-1,27))
        guide.setLineSpacing(3f,1f)
        body.addView(guide,lp(-1,-2))
        gap()
        val actions=row()
        actions.addView(action("结束调试","debug-end",false).apply {
            setOnClickListener { stopSharing();showMenu() }
        },lp(0,49,1f))
        keep.setOnClickListener { if(failed(shown)) begin() else fold() }
        actions.addView(keep,lp(0,49,1.32f).apply{leftMargin=12})
        body.addView(actions,lp(-1,49))
        resizePanel={ small ->
            fun fit(view:View,regular:Int,reduced:Int) {
                view.layoutParams.height=if(small) reduced else regular
                view.forceLayout()
            }
            body.setPadding(17,if(small) 5 else 12,17,if(small) 6 else 14)
            fit(numbers.getChildAt(0),50,38)
            fit(numbers.getChildAt(2),50,38)
            numbers.forceLayout()
            fit(version,27,23)
            guide.setTextSize(TypedValue.COMPLEX_UNIT_PX,if(small) 14f else 16f)
            fit(actions,49,44)
            fit(actions.getChildAt(0),49,44)
            fit(keep,49,44)
        }
        entry.setOnClickListener { if(visibility==VISIBLE) fold() else showMenu() }
    }

    private fun showMenu() {
        mobile.visibility=GONE
        menu.visibility=VISIBLE
        visibility=VISIBLE
        menu.update(link?.phase)
        entry.update(true,link?.phase)
    }

    private fun openMobile() {
        if(link==null) begin() else {
            menu.visibility=GONE
            mobile.visibility=VISIBLE
            mobile.scrollTo(0,0)
            render()
        }
    }

    fun back() {
        if(mobile.visibility==VISIBLE) showMenu() else fold()
    }

    override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
        val small=MeasureSpec.getSize(heightMeasureSpec)<380
        if(small!=compact) { compact=small; resizePanel(small) }
        super.onMeasure(widthMeasureSpec,heightMeasureSpec)
    }
    private fun failed(p:DebugPhase?) = p==DebugPhase.BUSY || p==DebugPhase.OFFLINE || p==DebugPhase.FAILED
    private fun begin() {
        stopSharing()
        val service=RadarDebugLink({ DebugNetwork.address(app) }, { SystemClock.elapsedRealtime() })
        link=service
        menu.visibility=GONE
        mobile.visibility=VISIBLE
        visibility=VISIBLE
        mobile.scrollTo(0,0)
        service.start()
        refresh.run()
    }
    private fun render() {
        val session=link ?: return
        val phase=session.phase
        shown=phase
        menu.update(phase)
        entry.update(visibility==VISIBLE,phase)
        val connected=phase==DebugPhase.CONNECTED
        val ready=connected || phase==DebugPhase.WAITING
        status.text=when(phase){
            DebugPhase.STARTING -> "正在开启调试"
            DebugPhase.CONNECTED -> "手机已连接"
            DebugPhase.WAITING -> "等待手机连接"
            DebugPhase.OFFLINE -> "局域网未连接或已切换"
            DebugPhase.BUSY -> "调试端口已占用"
            else -> "调试未开启"
        }
        status.setTextColor(colour(if(connected) "#57E8A6" else "#FFD064"))
        wifiIcon.invalidate()
        note.text=if(connected) "四路雷达数据共享中" else "安卓板与手机需在同一局域网"
        ip.text=if(ready) session.address else "—"
        pin.text=when{
            connected -> "•••• ••••"
            ready -> session.code.chunked(4).joinToString(" ")
            else -> "—"
        }
        guide.text=when {
            connected -> "手机打开「雷达实测」查看目标。收起面板继续共享，结束调试后连接码失效。"
            failed(phase) -> "请确认安卓板已连入手机热点，且没有其他程序占用调试端口，再点「重新开启」。"
            else -> "手机点右上角「连接设置」，手动输入上方 IP 和连接码，再点「连接」。仅在可信局域网使用。"
        }
        keep.text=if(failed(phase)) "重新开启" else "收起面板"
    }
    fun fold() {
        if(visibility==VISIBLE) {
            visibility=GONE
            entry.update(false,link?.phase)
        }
    }
    fun stopSharing() {
        removeCallbacks(refresh)
        val previous=link
        link=null
        previous?.close()
        shown=null
        visibility=GONE
        ip.text="—";pin.text="—"
        entry.update(false,null)
    }
    // No Android views or socket operations are touched on the CAN thread.
    fun offer(sid:Int,type:String,data:ByteArray) {
        val current=link ?: return
        if(current.phase!=DebugPhase.CONNECTED && current.phase!=DebugPhase.WAITING) return
        val frames=current.frames
        if(type=="OBJ_STATUS" || type=="OBJ_GENERAL")
            frames.receive(sid,type=="OBJ_STATUS",data,SystemClock.elapsedRealtime())
    }
    fun reset(sid:Int) { link?.frames?.reset(sid) }
}
