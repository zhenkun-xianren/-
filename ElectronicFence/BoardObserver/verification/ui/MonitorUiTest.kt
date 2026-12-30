package com.sr71.observer
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.*
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.*
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="zh-rCN-w1280dp-h800dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class MonitorUiTest {
 @Test fun exercise() {
    val ctl=Robolectric.buildActivity(MainActivity::class.java).setup()
    val a=ctl.get()
    val v=a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as Monitor
    val dir=File(requireNotNull(System.getProperty("screens")))
    val main=shadowOf(Looper.getMainLooper())
    fun waitFor(ms:Long)=main.idleFor(ms,TimeUnit.MILLISECONDS)
    fun draw(name:String="",w:Int=1280,h:Int=800){
        v.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY))
        v.layout(0,0,w,h)
        val b=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        if(name!="")File(dir,name+".png").outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)}
        b.recycle()
    }
    fun tap(x:Int,y:Int){
        for(state in listOf(0,1)) {
            val t=SystemClock.uptimeMillis()
            val e=MotionEvent.obtain(t,t,state,x.toFloat(),y.toFloat(),0)
            v.dispatchTouchEvent(e)
            e.recycle()
        }
        draw()
    }
    fun get(field:String)=v.javaClass.getDeclaredField(field).apply{isAccessible=true}.get(v)
    fun source(i:Int){
        tap(936,652)
        val d=ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull(d)
        // shadowOf(d).clickOnItem(i)
        assertEquals(3,d.listView.adapter.count)
        assertEquals("模拟    行人走停与断流",d.listView.adapter.getItem(2))
        shadowOf(d).clickOnItem(i)
        waitFor(60)
        draw()
    }
    waitFor(300)
    draw("01-Live")
    assertTrue((get("live") as List<*>).all{!(it as Shot).demo && it.samples.isEmpty()})
    source(2)
    waitFor(2500);draw("02-Walking")
    assertTrue((get("live") as List<*>).all{(it as Shot).demo})
    tap(557,332); assertEquals(3,get("selected"))
    tap(72,715)
    waitFor(2500);draw("03-Stopped")
    val f=(get("live") as List<*>).last() as Shot
    val person=f.samples.getValue(1).hits.first()
    assertEquals("固定物",person.base)
    assertEquals("疑似人",person.trial(2))
    tap(897,487)
    assertTrue(v.inReview && v.unsaved)
    assertEquals(1,(get("marks") as Map<*,*>).size)
    draw("04-Tagged")
    tap(959,369);assertEquals(0,get("hold"))
    tap(1094,369);assertEquals(2,get("hold"))
    tap(350,778)
    assertTrue((get("index") as Int)<30)
    tap(875,765)
    waitFor(500)
    assertTrue((get("index") as Int)>10)
    tap(875,765)
    tap(131,715);assertEquals(2,get("sensor"));draw("05-Rear")
    assertTrue((get("hud") as com.sr71.radar.ui.RadarHudView).dirDown)
    tap(195,715);assertEquals(3,get("sensor"));draw("05-Left")
    tap(256,715);assertEquals(4,get("sensor"))
    tap(1196,489);assertEquals(2,(get("marks") as Map<*,*>).size)
    tap(1158,131)
    tap(974,27);assertEquals(20,get("range"))
    draw("06-Compact",1024,600);draw()
    tap(1199,765)
    val intent=shadowOf(a).nextStartedActivity
    assertEquals(android.content.Intent.ACTION_CREATE_DOCUMENT,intent.action)
    val clip=a.javaClass.getDeclaredField("saving").apply{isAccessible=true}.get(a) as Clip
    assertEquals(2,clip.marks.size)
    File(dir,"Demo.csv").bufferedWriter().use { clip.write(it) }
    tap(1032,765)
    val discard=ShadowAlertDialog.getLatestAlertDialog()
    discard.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
    waitFor(160)
    assertFalse(v.inReview)
    source(0)
    assertTrue((get("live") as List<*>).all{!(it as Shot).demo && it.samples.isEmpty()})
    draw("07-BackToLive")
    tap(883,27)
    /* 1.1.1 仅停车观测，暂存行车逻辑。
    source(3)
    waitFor(2300);draw("08-Forward")
    val forward=(get("live") as List<*>).last() as Shot
    assertTrue(forward.reference.active)
    assertTrue(forward.demo)
    assertEquals("疑似人",forward.samples.getValue(1).hits.single{it.id==7}.trial(2))
    tap(1094,369)
    waitFor(2400);draw("09-StopHold")
    val stopped=(get("live") as List<*>).last() as Shot
    assertEquals("疑似人",stopped.samples.getValue(1).hits.single{it.id==7}.trial(2))
    waitFor(1100);draw("10-StopExpired")
    val afterHold=(get("live") as List<*>).last() as Shot
    assertEquals("停留待核",afterHold.samples.getValue(1).hits.single{it.id==7}.trial(2))
    File(dir,"Forklift.csv").bufferedWriter().use {writer->
        val frames=(get("live") as List<*>).filterIsInstance<Shot>()
        Clip(frames,emptyMap(),2).write(writer)
    }
    source(4);waitFor(2600);draw("11-Reverse")
    assertEquals(2,get("sensor"))
    assertTrue((get("hud") as com.sr71.radar.ui.RadarHudView).dirDown)
    source(5);waitFor(3500);draw("12-Turn")
    assertFalse(((get("live") as List<*>).last() as Shot).reference.active)
    assertTrue(((get("live") as List<*>).last() as Shot).reference.turning)
    */
    source(1);waitFor(200);draw("08-Can1")
    source(0);waitFor(200)
    assertTrue((get("live") as List<*>).all{!(it as Shot).demo && it.samples.isEmpty()})
    tap(1168,650)
    assertTrue(ShadowAlertDialog.getLatestAlertDialog().isShowing)
    ctl.pause().stop().destroy()
 }
}
