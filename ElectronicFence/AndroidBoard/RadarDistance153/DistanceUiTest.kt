package com.sr71.radar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.ToggleButton
import java.io.File
import kotlin.math.hypot
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w1280dp-h800dp-land-mdpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class DistanceUiTest {
    private fun read(obj: Any, name: String) =
        obj.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(obj)
    private fun put(obj: Any, name: String, value: Any) =
        obj.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(obj, value)
    private fun nodes(v: View): List<View> =
        listOf(v) + if(v is ViewGroup) (0 until v.childCount).flatMap { nodes(v.getChildAt(it)) } else emptyList()
    private fun layout(root: View, w: Int, h: Int) {
        root.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY))
        root.layout(0,0,w,h)
    }
    private fun save(root: View, name: String) {
        layout(root,1280,800)
        root.viewTreeObserver.dispatchOnPreDraw()
        val b = Bitmap.createBitmap(1280,800,Bitmap.Config.ARGB_8888)
        root.draw(Canvas(b))
        val folder = File(requireNotNull(System.getProperty("proofDir"))).apply { mkdirs() }
        File(folder,"distance-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG,100,it) }
        b.recycle()
    }

    private val controller by lazy { Robolectric.buildActivity(MainActivity::class.java).setup() }
    private val a by lazy { controller.get() }
    private val root by lazy { a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) }
    private val sensors by lazy {listOf("front","rear","left","right").map { read(a,it)!! }}
    private val radar by lazy {read(a,"radar") as RadarHudView}
    private val ppi=PpiMaster(dev="offline")
    private val mb=ModbusSlave(dev="offline")
    private val relay=BoardMaster(dev="offline")
    private val tick=MainActivity::class.java.getDeclaredMethod("tickImpl").apply{isAccessible=true}
    private val input=MainActivity::class.java.getDeclaredMethod("handleFrame",LongArray::class.java).apply{isAccessible=true}
    private var seq=1

    @org.junit.Before fun prepare(){
        put(a,"ppi",ppi);put(a,"modbus",mb);put(a,"board",relay)
        sensors.forEach {put(it,"regionAppliedSeq",1)}
        layout(root,1280,800)
        refresh()
    }
    @org.junit.After fun stop(){controller.pause().stop().destroy()}
    private fun refresh(){
        tick.invoke(a)
        (read(a,"tvClock") as TextView).text="12:00:00"
    }
    private fun send(sid:Int,type:Int,data:ByteArray){
        val buf=LongArray(12)
        buf[0]=Sr71Protocol.msgId(type,sid).toLong()
        buf[3]=8L
        data.forEachIndexed {i,v->buf[i+4]=v.toLong() and 255L}
        input.invoke(a,buf)
    }
    private fun feed(sid:Int,dm:Int?,speed:Int=4){
        val h=ByteArray(8)
        h[0]=if(dm==null) 0 else 1
        Sr71Protocol.insertSignal(h,16,16,(seq++).toLong())
        send(sid,Sr71Protocol.MSG_OBJ_STATUS,h)
        if(dm==null)return
        val d=ByteArray(8);d[0]=7
        Sr71Protocol.insertSignal(d,19,13,5000L+dm)
        Sr71Protocol.insertSignal(d,24,11,1024)
        Sr71Protocol.insertSignal(d,46,10,512L+speed)
        Sr71Protocol.insertSignal(d,53,9,256)
        send(sid,Sr71Protocol.MSG_OBJ_GENERAL,d)
    }
    private fun control(tag:String)=root.findViewWithTag<View>(tag)!!
    private fun click(tag:String){control(tag).performClick()}
    private fun edit(tag:String,v:String){(control(tag+"-input") as android.widget.EditText).setText(v)}
    private fun checkLevel(level:Int,mask:Int){
        refresh()
        assertEquals(level,read(a,"radarLevel"))
        assertEquals(level,read(a,"alarmLevel"))
        assertEquals(mask,read(ppi,"wantMask"))
        assertEquals(level,(read(a,"distanceFlash") as DistanceFlash).level)
        val b=if(level>=3 && AppConfig.relayBrake>0)1 shl (AppConfig.relayBrake-1) else 0
        val w=if(level>=2 && AppConfig.relayAlarm>0)1 shl (AppConfig.relayAlarm-1) else 0
        assertEquals(b or w,read(relay,"wantMask"))
    }
    @Test fun liveBoundariesAndEmptyCycle(){
        checkLevel(0,2)
        feed(1,51);checkLevel(0,2)
        feed(1,50);checkLevel(2,3)
        feed(1,40);checkLevel(2,3)
        save(root,"yellow")
        feed(1,31);checkLevel(2,3)
        feed(1,30);checkLevel(3,1)
        feed(1,24);checkLevel(3,1)
        save(root,"red")
        feed(1,0);checkLevel(3,1)
        feed(1,null);checkLevel(0,2)
        assertTrue(radar.targets.isEmpty())
        feed(1,30);checkLevel(3,1)
        val sample=(read(sensors.first(),"cycles") as DistanceCycles).sample!!
        put(sample,"time",android.os.SystemClock.elapsedRealtime()-2600)
        send(1,Sr71Protocol.MSG_HEARTBEAT,ByteArray(8))
        checkLevel(0,2)
        assertTrue(radar.targets.isEmpty())
    }
    @Test fun heartbeatAndCompleteEmptyMeasurementHaveDistinctIndicators(){
        val indicator=(read(a,"connViews") as Map<*,*>)[sensors[0]] as TextView
        val info=read(a,"tvCanInfo") as TextView
        feed(1,25);feed(2,42)
        checkLevel(3,1)
        assertEquals("前·●",indicator.text.toString())
        val sample=(read(sensors.first(),"cycles") as DistanceCycles).sample!!
        put(sample,"time",android.os.SystemClock.elapsedRealtime()-2600)
        send(1,Sr71Protocol.MSG_HEARTBEAT,ByteArray(8))
        checkLevel(2,3)
        assertEquals("前·!",indicator.text.toString())
        assertEquals("前雷达无数据",info.text.toString())
        feed(2,null)
        checkLevel(0,2)
        (read(sensors[1],"cycles") as DistanceCycles).reset()
        checkLevel(0,2)
        assertEquals("雷达无数据",info.text.toString())
        feed(1,null)
        checkLevel(0,2)
        assertEquals("前·●",indicator.text.toString())
        assertTrue(info.text.startsWith("500K"))
    }
    @Test fun draftCancelSaveAndRecreate(){
        feed(1,40);checkLevel(2,3)
        click("distance-open")
        for((key,value) in listOf("brake" to "3.0","warning" to "5.0")) {
            val field=control(key+"-input") as android.widget.EditText
            assertTrue(field.isShown)
            assertEquals(value,field.text.toString())
        }
        save(root,"settings")
        edit("brake","5.0");assertFalse(control("distance-save").isEnabled)
        edit("brake","0");assertFalse(control("distance-save").isEnabled)
        edit("brake","4.1");edit("warning","21");assertFalse(control("distance-save").isEnabled)
        edit("warning","6.0");assertTrue(control("distance-save").isEnabled)
        assertEquals(DistanceLimits(41,60),radar.bands)
        checkLevel(2,3)
        click("distance-cancel");checkLevel(2,3)
        assertEquals(DistanceLimits(),radar.bands)
        click("distance-open");click("brake-plus");click("warning-minus")
        assertEquals(DistanceLimits(31,49),radar.bands)
        (control("brake-slider") as android.widget.SeekBar).let{assertEquals(30,it.progress)}
        edit("brake","4.0");edit("warning","6.0")
        click("distance-save")
        checkLevel(3,1)
        assertEquals(DistanceLimits(40,60),DistanceStore.read(a))
        assertEquals(View.GONE,(read(a,"distanceEditor") as View).visibility)
        for(sid in 1..4)feed(sid,40)
        checkLevel(3,1)
        assertEquals(listOf(3,3,3,3),listOf(2,3,10,11).map{mb.regs[it]})
        for(sid in 1..4)feed(sid,60)
        checkLevel(2,3)
        assertEquals(listOf(2,2,2,2),listOf(2,3,10,11).map{mb.regs[it]})
        val other=Robolectric.buildActivity(MainActivity::class.java).setup()
        assertEquals(DistanceLimits(40,60),read(other.get(),"limits"))
        other.pause().stop().destroy()
        DistanceStore.save(a,DistanceLimits())
    }
    @Test fun highestOfFourWithoutSwitchingAndIndependentCategories(){
        val buttons=nodes(root).filterIsInstance<ToggleButton>()
        val person=buttons.single{it.text.toString().startsWith("检测人")}
        val item=buttons.single{it.text.toString().startsWith("检测物")}
        val switches=read(a,"switchButtons") as Map<*,*>
        feed(1,56);feed(2,40,0);feed(3,22);feed(4,45,12)
        checkLevel(3,1)
        assertSame(sensors.first(),read(a,"activeChan"))
        assertEquals(listOf(0,2,3,2),listOf(2,3,10,11).map{mb.regs[it]})
        person.performClick();checkLevel(2,3)
        assertEquals(4,mb.regs[4]);assertEquals(1,radar.targets.size)
        assertEquals(4.0,read(a,"radarNearest") as Double,0.0001)
        person.performClick();checkLevel(3,1)
        (switches[sensors[2]] as Button).performClick()
        feed(3,10);checkLevel(2,3)
        item.performClick();checkLevel(0,2)
        feed(1,28);checkLevel(3,1)
        person.performClick();checkLevel(0,2)
        assertEquals(1,radar.targets.size)
        assertEquals(0,radar.intruderIds.size)
        val camera=read(a,"videoFront") as VideoPane
        camera.aiEnabled=true;camera.corridor=listOf(0f to 0f,0f to 1f,1f to 1f)
        camera.aiDets=listOf(AiDet(0,0,"test",0.95f,1f,1f,4f,4f,true))
        refresh()
        assertEquals(0,read(a,"radarLevel"));assertEquals(2,read(a,"alarmLevel"))
        assertEquals(3,read(ppi,"wantMask"))
        assertEquals(0,(read(a,"distanceFlash") as DistanceFlash).level)
    }
    @Test fun referenceRegionsNeverOverrideDistance(){
        val points=listOf(1.0 to -3.0,8.0 to -3.0,8.0 to 3.0,1.0 to 3.0)
        MainActivity::class.java.getDeclaredMethod("onRegionDrawn",List::class.java).apply{isAccessible=true}.invoke(a,points)
        val regions=read(sensors.first(),"softRegions") as List<*>
        put(regions.single()!!,"action","制动")
        put(sensors.first(),"regionState",Sr71Protocol.RegionState(5,0,1.0,2.0,8.0,-2.0))
        feed(1,55);checkLevel(0,2)
        feed(1,45);checkLevel(2,3)
        feed(1,5);checkLevel(3,1)
        val ranges=read(a,"rangeBtns") as List<*>
        for(b in ranges){(b as Button).performClick();checkLevel(3,1)}
    }
    @Test fun videoSizeAndLayout(){
        val exit=nodes(root).filterIsInstance<Button>().single{it.text=="退出"}
        val entry=control("distance-open")
        val column=read(a,"rightCol") as ViewGroup
        val toggle=MainActivity::class.java.getDeclaredMethod("toggleVideoFull",VideoPane::class.java).apply{isAccessible=true}
        for(name in listOf("videoFront","videoRear")){
            val pane=read(a,name) as VideoPane
            toggle.invoke(a,pane);toggle.invoke(a,pane)
            layout(root,1280,800)
            assertSame(column,pane.parent);assertEquals(254,pane.height);assertEquals(452,pane.width)
        }
        click("distance-open")
        for ((w,h) in listOf(1280 to 800,1280 to 720,1024 to 600,800 to 600)) {
            layout(root,w,h)
            assertTrue(entry.isShown&&entry.left>=0&&entry.width>=100)
            assertTrue(exit.isShown && exit.right<=(exit.parent as View).width)
            val editor=read(a,"distanceEditor") as View
            assertTrue(editor.isShown && editor.height>=290)
            assertTrue(control("distance-save").isShown)
        }
        a.onBackPressed()
        assertEquals(View.GONE,(read(a,"distanceEditor") as View).visibility)
        assertFalse(a.isFinishing)
    }
}
