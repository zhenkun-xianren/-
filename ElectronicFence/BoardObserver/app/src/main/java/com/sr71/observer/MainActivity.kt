package com.sr71.observer

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.*
import android.view.*
import android.widget.Toast
import java.net.*
import java.text.SimpleDateFormat
import java.util.*
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var view: Monitor
    private val timer=Handler(Looper.getMainLooper())
    // private val simulated=setOf("demo","forward","reverse","turn")
    private val simulated=setOf("demo")
    private var engine=Engine("can0")
    private var reader:CanReader?=null
    private var mirror:RadarMirror?=null
    private var sequence=0
    private var saving:Clip?=null
    private var started=false
    private val tick=object:Runnable{
        override fun run() {
            if(!started)return
            val now=SystemClock.elapsedRealtime()
            if(engine.source in simulated)engine.demo(sequence++,now)
            view.update(engine.shot(now),reader?.status?:"行人走停演示",mirror?.state)
            timer.postDelayed(this,100)
        }
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        view=Monitor(this)
        setContentView(view)
    }
    override fun onWindowFocusChanged(focus:Boolean) {
        super.onWindowFocusChanged(focus)
        if(focus) window.decorView.systemUiVisibility=5894
    }
    override fun onStart(){
        super.onStart()
        started=true
        startSource(engine.source)
    }
    private fun closeSource() {
        timer.removeCallbacks(tick)
        mirror?.close()
        mirror=null
        reader?.stop()
        reader=null
    }
    override fun onStop(){
        started=false
        closeSource()
        super.onStop()
    }
    private fun startSource(kind:String){
        closeSource()
        engine=Engine(kind)
        sequence=0
        // view.clearLive(if(kind=="reverse")2 else 1)
        view.clearLive(1)
        if(kind !in simulated) reader=CanReader(kind.last()-'0',engine).also{it.start()}
        tick.run()
    }
    internal fun sourceMenu() {
        // val kinds=listOf("can0","can1","demo","forward","reverse","turn")
        val kinds=listOf("can0","can1","demo")
        AlertDialog.Builder(this).setTitle("数据来源  ·  切换后关闭共享")
            /* 1.1.1 仅停车观测，暂存行车逻辑。
            .setItems(arrayOf("实测    can0    ·    只读","实测    can1    ·    只读","模拟    行人走停与断流",
                "模拟    叉车前进 · 同速行人","模拟    叉车倒车 · 后方行人","模拟    叉车转向 · 背景冲突")) {_,i->
            */
            .setItems(arrayOf("实测    can0    ·    只读","实测    can1    ·    只读","模拟    行人走停与断流")) {_,i->
                if(kinds[i]!=engine.source) leaveClip {startSource(kinds[i])}
            }.setNegativeButton("取消",null).show()
    }
    internal fun notice(message:String) {Toast.makeText(this,message,Toast.LENGTH_SHORT).show()}
    internal fun leaveClip(after:()->Unit={}) {
        val resume={view.resumeLive();after()}
        if(view.unsaved) AlertDialog.Builder(this).setTitle("标注尚未导出")
            .setMessage("离开后清除本段标注。可先取消并导出 CSV。")
            .setPositiveButton("放弃标注"){_,_->resume()}.setNegativeButton("取消",null).show()
        else resume()
    }
    override fun onBackPressed() {
        if(view.inReview) leaveClip() else finish()
    }
    internal fun shareMenu(){
        val current=mirror
        if(current!=null) {
            val mode=if(engine.source in simulated)"模拟报文" else "实测报文"
            AlertDialog.Builder(this).setTitle("局域网共享  ·  "+current.state)
                .setMessage("板端地址    "+current.host.hostAddress+"    /    38771\n八位连接码    "+current.code+
                    "\n\n"+mode+"    ·    仅限可信局域网\n电脑选择「安卓板 · 局域网中继」，或用手机手动直连。一次连接一台。\n共享实时目标，回看和人工标注不外发。")
                .setPositiveButton("知道了",null)
                .setNegativeButton("关闭共享"){_,_->current.close();mirror=null}.show()
            return
        }
        val addresses=runCatching {
            Collections.list(NetworkInterface.getNetworkInterfaces()).filter { it.isUp && !it.isLoopback }
                .flatMap { n-> Collections.list(n.inetAddresses).filterIsInstance<Inet4Address>()
                    .filter{ it.isSiteLocalAddress }.map{n.name to it} }
        }.getOrDefault(emptyList())
        if(addresses.isEmpty()){
            AlertDialog.Builder(this).setTitle("未找到局域网地址")
                .setMessage("请先让控制板与电脑或手机处于可互通的局域网。未开启共享。")
                .setPositiveButton("返回",null).show()
            return
        }
        AlertDialog.Builder(this).setTitle("选择网卡  ·  仅限可信局域网，数据未加密")
            .setItems(addresses.map{it.first+"    "+it.second.hostAddress}.toTypedArray()){_,i->
                val src=engine
                mirror=RadarMirror(addresses[i].second){src.shot(SystemClock.elapsedRealtime()).packet()}.also{it.start()}
                shareMenu()
            }.setNegativeButton("取消",null).show()
    }
    internal fun export(clip:Clip){
        if(clip.frames.isEmpty() || saving!=null)return
        val stamp=SimpleDateFormat("yyyyMMdd-HHmmss",Locale.US).format(Date())
        val doc=Intent(Intent.ACTION_CREATE_DOCUMENT).apply{
            addCategory(Intent.CATEGORY_OPENABLE)
            type="text/csv"
            putExtra(Intent.EXTRA_TITLE,"SR71-"+clip.frames.first().source+"-"+stamp+".csv")
        }
        saving=clip
        try { startActivityForResult(doc,70) } catch(_:android.content.ActivityNotFoundException) {
            saving=null
            notice("系统没有可用的文件保存器")
        }
    }
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode!=70)return
        val clip=saving?:return
        saving=null
        val uri=data?.data?:return
        if(resultCode!=RESULT_OK)return
        thread(isDaemon=true,name="ExportClip"){
            val ok=runCatching{
                requireNotNull(contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use {clip.write(it)}
            }.isSuccess
            runOnUiThread {
                if(ok)view.saved(clip)
                notice(if(ok)"已导出 "+clip.frames.size+" 帧，"+clip.marks.size+" 条标注" else "导出失败，请检查保存位置")
            }
        }
    }
}
