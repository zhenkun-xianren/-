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
class TargetUiTest {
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
        val b = Bitmap.createBitmap(1280,800,Bitmap.Config.ARGB_8888)
        root.draw(Canvas(b))
        val folder = File(requireNotNull(System.getProperty("proofDir"))).apply { mkdirs() }
        File(folder,"controls-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG,100,it) }
        b.recycle()
    }
    private fun target(id: Int, x: Double, y: Double, speed: Double) =
        Sr71Protocol.RadarTarget(id,x,y,speed,0.0,0,8.0,hypot(x,y),Math.toDegrees(kotlin.math.atan2(y,x)),speed)

    @Test fun independentButtonsKeepEveryTargetVisible() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        val root = a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        shadowOf(Looper.getMainLooper()).idle()
        val panel = nodes(root).filterIsInstance<RadarTargetPanel>().single()
        val toggles = nodes(panel).filterIsInstance<ToggleButton>()
        val people = toggles.single { it.text.toString().startsWith("检测人") }
        val objects = toggles.single { it.text.toString().startsWith("检测物") }
        val exit = nodes(root).filterIsInstance<Button>().single { it.text == "退出" }
        val video = read(a,"videoRear") as VideoPane
        for ((w,h) in listOf(1280 to 800,1280 to 720,1024 to 600,800 to 600)) {
            layout(root,w,h)
            assertTrue(people.isChecked && objects.isChecked)
            assertTrue(panel.top >= video.bottom && panel.bottom <= (panel.parent as View).height)
            assertTrue(people.right < objects.left && objects.right <= (objects.parent as View).width)
            assertTrue(exit.isShown && exit.right <= (exit.parent as View).width)
            assertTrue(people.width >= 200 && people.height >= 48)
        }
        val front = read(a,"front")!!
        val radar = read(a,"radar") as RadarHudView
        val tracker = read(front,"tracker") as Sr71Analysis.TargetTracker
        val tick = MainActivity::class.java.getDeclaredMethod("tickImpl").apply { isAccessible = true }
        val zone = listOf(2.0 to -3.2, 5.8 to -3.2, 5.8 to 3.2, 2.0 to 3.2)
        MainActivity::class.java.getDeclaredMethod("onRegionDrawn", List::class.java).apply {
            isAccessible = true
        }.invoke(a,zone)
        val regs = read(front,"softRegions") as List<*>
        put(front,"regionAppliedSeq",1)
        put(front,"frameCount",156L)
        put(front,"measCount",42)
        val p = PpiMaster(dev = "offline")
        val mb = ModbusSlave(dev = "offline")
        put(a,"ppi",p)
        put(a,"modbus",mb)
        fun display() {
            put(front,"lastFrameTs",System.currentTimeMillis())
            tick.invoke(a)
            (read(a,"tvClock") as TextView).text = "12:00:00"
        }
        for (intruder in listOf("person","item","car")) {
            val raw = listOf(
                if (intruder == "person") target(1,3.8,-1.6,0.9) else target(1,7.2,-4.6,0.9),
                if (intruder == "item") target(2,3.8,-1.6,0.0) else target(2,7.2,if(intruder == "car") 3.8 else -4.6,0.0),
                if (intruder == "car") target(3,3.8,-1.6,3.4) else target(3,8.5,3.3,3.4))
            put(front,"frame",RadarFrame(raw,tracker.update(raw)))
            put(front,"clusters",Sr71Analysis.clusterTargets(raw))
            for ((human,obj) in listOf(true to true,false to true,false to false,true to false)) {
                if (people.isChecked != human) people.performClick()
                if (objects.isChecked != obj) objects.performClick()
                assertEquals(TargetSelection(human, obj), panel.selection)
                assertEquals(panel.selection, read(a, "alarmSelection"))
                display()
                val hit = if (intruder == "person") human else obj
                val id = when (intruder) { "person" -> 1; "item" -> 2; else -> 3 }
                assertEquals(if (hit) setOf(id) else emptySet<Int>(),radar.intruderIds)
                assertEquals(raw,radar.targets)
                assertEquals(3,mb.regs[4])
                assertEquals(Sr71Analysis.LABEL_PERSON,radar.labels[1]?.first)
                assertEquals(Sr71Analysis.LABEL_STATIC,radar.labels[2]?.first)
                assertEquals(Sr71Analysis.LABEL_CAR,radar.labels[3]?.first)
                assertEquals(if (hit) 2 else 0,read(a,"alarmLevel"))
                assertEquals(if (hit) 3 else 0,read(p,"wantMask"))
                val bits = (if (human) "1" else "0") + (if (obj) "1" else "0")
                save(root,"$intruder-$bits")
                put(regs.single()!!,"action","制动")
                display()
                assertEquals(if (hit) 3 else 0,read(a,"alarmLevel"))
                assertEquals(if (hit) 15 else 0,read(p,"wantMask"))
                put(regs.single()!!,"action","报警")
            }
        }
        if (people.isChecked) people.performClick()
        if (objects.isChecked) objects.performClick()
        val camera = read(a,"videoFront") as VideoPane
        camera.aiEnabled = true
        camera.corridor = listOf(0f to 0f,0f to 1f,1f to 1f)
        camera.aiDets = listOf(AiDet(0,0,"test",0.95f,1f,1f,4f,4f,true))
        display()
        assertEquals(0,read(a,"radarLevel"))
        assertEquals(2,read(a,"alarmLevel"))
        assertEquals(3,read(p,"wantMask"))
        controller.pause().stop().destroy()
    }
}
