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

    @Test fun fourRadarInputsKeepTheirOwnLabelsAndRespectTheGreenSwitches() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        val root = a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        layout(root,1280,800)
        val panel = nodes(root).filterIsInstance<RadarTargetPanel>().single()
        val toggles = nodes(panel).filterIsInstance<ToggleButton>()
        val people = toggles.single { it.text.toString().startsWith("检测人") }
        val objects = toggles.single { it.text.toString().startsWith("检测物") }
        val channels = listOf("front","rear","left","right").map { read(a,it)!! }
        val switches = read(a,"switchButtons") as Map<*,*>
        val displays = read(a,"showButtons") as Map<*,*>
        val input = MainActivity::class.java.getDeclaredMethod("handleFrame",LongArray::class.java)
            .apply { isAccessible = true }
        val tick = MainActivity::class.java.getDeclaredMethod("tickImpl").apply { isAccessible = true }
        val mb = ModbusSlave(dev = "offline")
        val ppi = PpiMaster(dev = "offline")
        val board = BoardMaster(dev = "offline")
        put(a,"modbus",mb)
        put(a,"ppi",ppi)
        put(a,"board",board)
        val radar = read(a,"radar") as RadarHudView
        val registerIndex = listOf(2,3,10,11)
        val hwZone = Sr71Protocol.RegionState(5,0,1.0,2.0,6.0,-2.0)
        var cycle = 1
        fun send(sensor: Int, type: Int, payload: ByteArray) {
            val ret = LongArray(12)
            ret[0] = Sr71Protocol.msgId(type,sensor).toLong()
            ret[3] = 8L
            payload.forEachIndexed { i, value -> ret[i+4] = value.toLong() and 255L }
            input.invoke(a,ret)
        }
        fun feed(sensor: Int, speedQuarters: Int) {
            val channel = channels[sensor-1]
            put(channel,"regionState",hwZone)
            put(channel,"regionAppliedSeq",1)
            val data = ByteArray(8)
            data[0] = 7 // Deliberately reuse the same object ID on all four radars.
            Sr71Protocol.insertSignal(data,19,13,5000L + 10L * sensor)
            Sr71Protocol.insertSignal(data,24,11,1024)
            Sr71Protocol.insertSignal(data,46,10,512L + speedQuarters)
            Sr71Protocol.insertSignal(data,53,9,256)
            send(sensor,Sr71Protocol.MSG_OBJ_GENERAL,data)
            val status = ByteArray(8)
            status[0] = 1
            Sr71Protocol.insertSignal(status,16,16,(cycle++).toLong())
            send(sensor,Sr71Protocol.MSG_OBJ_STATUS,status)
        }
        fun checkLevels(vararg levels: Int) {
            tick.invoke(a)
            assertEquals(levels.toList(),registerIndex.map { mb.regs[it] })
            val max = levels.maxOrNull()!!
            assertEquals(max,read(a,"radarLevel"))
            assertEquals(max,read(a,"alarmLevel"))
            assertEquals(PpiProtocol.maskForAlarm(max),read(ppi,"wantMask"))
            if (max == 0) assertEquals(0,read(board,"wantMask"))
        }
        feed(1,4)
        feed(2,0)
        feed(3,4)
        feed(4,12)
        checkLevels(2,2,2,2)
        assertEquals(4,mb.regs[4])
        people.performClick()
        checkLevels(0,2,0,2)
        assertEquals(2.0,read(a,"radarNearest") as Double,0.001)
        assertEquals(4,mb.regs[4])
        assertEquals(100,mb.regs[0])
        assertEquals(1,radar.targets.size)
        assertTrue(radar.intruderIds.isEmpty())
        (displays[channels[2]] as Button).performClick()
        checkLevels(0,2,0,2)
        assertEquals(3.0,radar.targets.single().range,0.001)
        assertEquals(Sr71Analysis.LABEL_PERSON,radar.labels[7]?.first)
        objects.performClick()
        checkLevels(0,0,0,0)
        assertEquals(4,mb.regs[4])
        people.performClick()
        checkLevels(2,0,2,0)
        (switches[channels[2]] as Button).performClick()
        checkLevels(2,0,0,0)
        assertTrue(radar.targets.isEmpty())
        feed(3,4)
        checkLevels(2,0,0,0)
        objects.performClick()
        checkLevels(2,2,0,2)
        put(channels[0],"lastFrameTs",System.currentTimeMillis()-5000)
        checkLevels(0,2,0,2)
        (switches[channels[2]] as Button).performClick()
        feed(3,0)
        people.performClick()
        checkLevels(0,2,2,2)
        put(channels[2],"lastProcessTs",System.currentTimeMillis())
        feed(3,4)
        checkLevels(0,2,0,2)
        assertEquals(Sr71Analysis.LABEL_PERSON,radar.labels[7]?.first)
        controller.pause().stop().destroy()
    }

    @Test fun videoFullScreenAndRestoreKeepSwitchesAndExit() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        val root = a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        val panel = nodes(root).filterIsInstance<RadarTargetPanel>().single()
        nodes(panel).filterIsInstance<ToggleButton>().first().performClick()
        val toggle = MainActivity::class.java.getDeclaredMethod("toggleVideoFull",VideoPane::class.java)
            .apply { isAccessible = true }
        val column = read(a,"rightCol") as ViewGroup
        for (name in listOf("videoFront","videoRear")) {
            val pane = read(a,name) as VideoPane
            toggle.invoke(a,pane)
            assertTrue(pane.isFullscreen)
            toggle.invoke(a,pane)
            layout(root,1280,800)
            assertFalse(pane.isFullscreen)
            assertSame(pane,column.getChildAt(if (name == "videoFront") 0 else 2))
            assertSame(panel,column.getChildAt(3))
            assertEquals(452,pane.width)
            assertEquals(254,pane.height)
            assertEquals(TargetSelection(false,true),panel.selection)
            assertTrue(nodes(root).filterIsInstance<Button>().single { it.text == "退出" }.isShown)
        }
        controller.pause().stop().destroy()
    }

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
