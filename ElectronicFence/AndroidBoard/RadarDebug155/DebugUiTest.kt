package com.sr71.radar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.sr71.mobile.FrameReader
import java.io.DataInputStream
import java.io.File
import java.net.Socket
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
@Config(sdk=[34],qualifiers="zh-rCN-w1280dp-h800dp-land-mdpi",application=android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class DebugUiTest {
    private val controller by lazy { Robolectric.buildActivity(MainActivity::class.java).setup() }
    private val app by lazy { controller.get() }
    private val root by lazy { app.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) }
    private fun control(key:String)=root.findViewWithTag<View>("debug-"+key)!!
    private fun click(key:String)=control(key).performClick()
    private fun field(obj:Any,name:String)=obj.javaClass.getDeclaredField(name).apply { isAccessible=true }.get(obj)
    private val panel get()=control("panel") as RadarDebugPanel
    private val current get()=field(panel,"link") as RadarDebugLink?
    private fun waitFor(phase:DebugPhase){
        repeat(200){
            if(current?.phase==phase){
                panel.javaClass.getDeclaredMethod("render").apply{isAccessible=true}.invoke(panel)
                return
            }
            Thread.sleep(15)
        }
        fail("Unexpected connection phase")
    }
    private fun layout(w:Int=1280,h:Int=800) {
        root.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY))
        root.layout(0,0,w,h)
        root.viewTreeObserver.dispatchOnPreDraw()
    }
    private fun save(name:String) {
        layout()
        val b=Bitmap.createBitmap(1280,800,Bitmap.Config.ARGB_8888)
        root.draw(Canvas(b))
        val dir=File(requireNotNull(System.getProperty("proofDir"))).apply{mkdirs()}
        File(dir,"debug-$name.png").outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)}
        b.recycle()
    }
    private fun send(sid:Int,type:Int,bytes:ByteArray) {
        val p=LongArray(12)
        p[0]=Sr71Protocol.msgId(type,sid).toLong()
        p[3]=8
        bytes.forEachIndexed{i,v->p[i+4]=v.toLong() and 255}
        app.javaClass.getDeclaredMethod("handleFrame",LongArray::class.java).apply{isAccessible=true}.invoke(app,p)
    }
    @Test fun menuAndComputerNeverStartPhoneSharing(){
        try {
            layout()
            click("open")
            assertNull(current)
            assertTrue(control("menu").isShown)
            assertFalse(control("pin").isShown)
            save("menu")
            for((w,h) in listOf(1280 to 800,1280 to 720,1024 to 600,800 to 600)){
                layout(w,h)
                val menu=control("menu")
                val phone=control("mobile")
                val pc=control("computer")
                val fold=control("menu-fold")
                assertTrue(phone.isShown && pc.isShown && fold.isShown)
                assertTrue(phone.height>=85 && pc.height>=85)
                assertTrue(phone.bottom<pc.top && pc.bottom<fold.top)
                assertTrue(fold.bottom<=menu.height && menu.height<=panel.height)
                assertTrue(pc.right<=menu.width && phone.left>=0)
                assertTrue(panel.left>=0)
            }
            click("computer")
            val request=shadowOf(app).nextStartedActivity
            assertNotNull(request)
            assertEquals("android.settings.WIRELESS_DEBUGGING_SETTINGS",request.action)
            assertEquals("com.android.settings",request.`package`)
            assertNull(request.extras)
            assertNull(current)
            assertFalse(app.isFinishing)
            click("menu-fold")
            assertFalse(panel.isShown)
            assertNull(current)
            click("open")
            app.onBackPressed()
            assertFalse(panel.isShown)
            assertFalse(app.isFinishing)
        } finally {controller.pause().stop().destroy()}
    }

    @Test fun buttonUsesRealMobileLoginPreservesVideoAndOnlySharesEnabledChannels(){
        try {
            layout()
            assertNull(current)
            save("main")
            val front=field(app,"videoFront") as View
            val rear=field(app,"videoRear") as View
            click("open")
            click("mobile")
            waitFor(DebugPhase.WAITING)
            val link=requireNotNull(current)
            assertEquals(link.address,(control("ip") as TextView).text.toString())
            assertTrue((control("pin") as TextView).text.toString().replace(" ","")==link.code)
            save("waiting")
            assertTrue(front.isShown && rear.isShown)
            val code=(control("pin") as TextView).text.toString().replace(" ","")
            Socket(link.address,link.localPort).use { socket ->
                socket.soTimeout=1800
                val input=DataInputStream(socket.getInputStream())
                val reader=FrameReader()
                assertTrue(reader.login(input,socket.getOutputStream(),code))
                waitFor(DebugPhase.CONNECTED)
                assertFalse((control("pin") as TextView).text.toString().any {it.isDigit()})
                save("connected")
                click("back")
                assertTrue(control("menu").isShown)
                assertSame(link,current)
                click("computer")
                assertNotNull(shadowOf(app).nextStartedActivity)
                controller.pause().stop()
                assertSame(link,current)
                assertEquals(DebugPhase.CONNECTED,link.phase)
                assertFalse(reader.read(input,5900L).demo)
                controller.restart().start().resume().visible()
                assertTrue(control("menu").isShown)
                click("mobile")
                assertSame(link,current)
                assertTrue(code==link.code)
                app.onBackPressed()
                assertTrue(control("menu").isShown)
                click("mobile")
                click("fold")
                assertFalse(panel.isShown)
                assertSame(link,current)
                for (sid in 1..4) {
                    send(sid,Sr71Protocol.MSG_OBJ_STATUS,ByteArray(8).apply{this[0]=1;this[2]=1})
                    send(sid,Sr71Protocol.MSG_OBJ_GENERAL,byteArrayOf(sid.toByte(),0x9D.toByte(),0x34,0x1D,0x47,0xA0.toByte(),0,0x80.toByte()))
                }
                fun receive()=reader.read(input,6000L)
                val full=generateSequence {receive()}.take(15).first{it.points.size==4}
                assertFalse(full.demo)
                assertEquals(listOf(1,2,3,4),full.points.map{it.id})
                val switches=field(app,"switchButtons") as Map<*,*>
                (switches[field(app,"left")] as View).performClick()
                val after=generateSequence{receive()}.take(8).first{it.online.size==3}
                assertEquals(listOf(1,2,4),after.online)
                click("open")
                assertSame(link,current)
                app.onBackPressed()
                assertFalse(panel.isShown)
                assertFalse(app.isFinishing)
                click("open");click("mobile");click("end")
                assertNull(current)
                assertTrue(control("menu").isShown)
                assertFalse(control("pin").isShown)
                assertEquals(DebugPhase.CLOSED,link.phase)
            }
            assertTrue(front.isShown && rear.isShown)
        } finally { controller.pause().stop().destroy() }
    }
    @Test fun fitsBottomBarAndPreservesUnsavedDistanceDraftAndStopsOnDestroy(){
        layout()
        root.findViewWithTag<View>("distance-open").performClick()
        root.findViewWithTag<View>("brake-plus").performClick()
        click("open")
        click("mobile")
        waitFor(DebugPhase.WAITING)
        val service=requireNotNull(current)
        for((w,h) in listOf(1280 to 800,1280 to 720,1024 to 600,800 to 600)) {
            layout(w,h)
            val entry=control("open")
            val distance=root.findViewWithTag<View>("distance-open")
            val row=entry.parent as ViewGroup
            assertTrue(entry.left>=0 && entry.width>=88 && entry.right<distance.left)
            assertTrue(row.getChildAt(row.childCount-1).right<=row.width)
            val pos=IntArray(2)
            control("fold").getLocationOnScreen(pos)
            val top=IntArray(2)
            panel.getLocationOnScreen(top)
            val bottom=pos[1]+control("fold").height
            assertTrue("width=$w height=$h buttonBottom=$bottom panelBottom="+(top[1]+panel.height),
                bottom<=top[1]+panel.height)
        }
        click("fold")
        assertTrue(root.findViewWithTag<View>("distance-save").isShown)
        assertEquals("3.1",(root.findViewWithTag<View>("brake-input") as TextView).text.toString())
        root.findViewWithTag<View>("distance-cancel").performClick()
        assertSame(service,current)
        controller.pause().stop().destroy()
        assertEquals(DebugPhase.CLOSED,service.phase)
        assertEquals("",service.code)
    }
}
