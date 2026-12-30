package com.sr71.radar.control

import com.sr71.radar.control.RadarFixture.feed
import com.sr71.radar.control.RadarFixture.point
import com.sr71.radar.protocol.PpiProtocol
import com.sr71.radar.ui.DetectionPreview
import org.junit.Assert.*
import org.junit.Test

class BoardDetectionTest {
    private val all = setOf(1, 2, 3, 4)
    private val on = DetectionPreview(all, true, true)
    private val cycles = RadarCycles().apply { select(all) }
    private val board = BoardDetection()

    private fun read(state: DetectionPreview = on, now: Long = 50L): BoardReading {
        board.select(state)
        return board.read(cycles.snapshot(), state, now)
    }

    @Test fun independentSourcesAndScopedManualAcknowledgement() {
        feed(cycles, 1, 10, 1, point(29, true))
        feed(cycles, 3, 10, 1, point(20, false))
        assertEquals(2, read().level)
        val noLeft = on.copy(enabledRadarIds = all - 3)
        assertEquals(setOf(3), read(noLeft).waiting)
        assertEquals(1, read(noLeft).global.direction)
        board.acknowledge(1)
        assertEquals(3, board.next)
        board.acknowledge(3)
        assertEquals(2, read(noLeft).level)
        val off = noLeft.copy(detectPerson = false)
        assertEquals(setOf(1), read(off).waiting)
        assertNull(read(off).nearest[1])
        assertEquals(2, read(off).level)
        board.acknowledge(1)
        assertEquals(0, read(off).level)
    }

    @Test fun categorySwitchCapturesAllAffectedRadarsAndNoOthers() {
        feed(cycles, 1, 10, 1, point(20, true), point(10, false))
        feed(cycles, 2, 10, 1, point(30, true))
        feed(cycles, 3, 10, 1, point(30, false))
        feed(cycles, 4, 10, 1, point(31, true))
        read()
        val stationaryOnly = on.copy(detectPerson = false)
        assertEquals(setOf(1, 2), read(stationaryOnly).waiting)
        board.acknowledge(1)
        assertEquals(setOf(2), read(stationaryOnly).waiting)
        board.acknowledge(2)
        assertEquals(2, read(stationaryOnly).level)
        assertTrue(read(stationaryOnly).waiting.isEmpty())
        assertEquals(setOf(1, 3), read(stationaryOnly).nearest.keys)
    }

    @Test fun normalExitAndFaultHaveDifferentMeaning() {
        val front = on.copy(enabledRadarIds = setOf(1))
        feed(cycles, 1, 10, 1, point(30, true))
        assertEquals(2, read(front).level)
        val expired = read(front, 1210)
        assertEquals(0, expired.level)
        assertEquals(setOf(1), expired.global.missing)
        assertFalse(expired.writeBrakeBit)
        assertTrue(expired.waiting.isEmpty())
        feed(cycles, 1, 1220, 2, point(31, true))
        val moved = read(front, 1220)
        assertEquals(1, moved.level)
        assertTrue(moved.writeBrakeBit)
        feed(cycles, 1, 1240, 3)
        assertEquals(0, read(front, 1240).level)
        assertNull(board.next)
    }

    @Test fun noSavedBrakeState() {
        feed(cycles, 2, 10, 1, point(20, false))
        read()
        read(on.copy(detectStationary = false))
        assertEquals(2, board.next)
        val restart = BoardDetection()
        assertNull(restart.next)
        val current = restart.read(emptyMap(), on, 10)
        assertEquals(0, current.level)
        assertFalse(current.writeBrakeBit)
    }

    @Test fun faultEdgesAreRecordedOnceAndDeliberateOffIsSilent() {
        val history = FaultHistory()
        val events = mutableListOf<String>()
        fun update(t: Long, missing: Boolean, plc: Boolean = false, enabled: Boolean = true) =
            history.update(t, if(enabled) setOf(1) else emptySet(),
                if(missing) setOf(1) else emptySet(), mapOf(1 to 0L), plc) { id, reason, active ->
                events.add("$id $reason $active")
            }
        update(0,false)
        assertTrue(update(1199,true).isEmpty())
        assertEquals("目标数据中断",update(1200,true)[1])
        update(2500,true)
        assertEquals("通信离线",update(2501,true,true)[1])
        update(2600,true,true)
        history.update(2700, setOf(1), emptySet(), mapOf(1 to 2700L), false) { id,reason,active ->
            events.add("$id $reason $active")
        }
        assertEquals(5,events.size)
        assertTrue("0 通信故障 false" in events)
        assertTrue("1 通信离线 false" in events)
        update(5000,true,false,false)
        assertEquals(5,events.size)
    }

    @Test fun independentCanEncodingCombinations() {
        // Cross-check without using the application's field encoder.
        fun send(c: RadarCycles, sid: Int, dm: Int, moving: Boolean) {
            c.receive(0x60a + sid * 16, byteArrayOf(if(dm == -1) 0 else 1, 0, 1, 0,0,0,0,0),100)
            if (dm == -1) return
            val raw = 5000 + dm
            val bytes = byteArrayOf(17,(raw shr 5).toByte(),((raw shl 3) or 4).toByte(),0,
                (if(moving) 127 else 128).toByte(),32,if(moving) 1 else 0,128.toByte())
            c.receive(0x60b + sid * 16,bytes,100)
        }
        var checked = 0
        for (mask in 0..15) for (types in 0..3) {
            val ids = all.filter { mask and (1 shl (it-1)) != 0 }.toSet()
            val state = DetectionPreview(ids, types and 1 != 0, types and 2 != 0)
            for (sid in all) for (kind in 1..2) for (dm in listOf(0,29,30,31,50,51)) {
                val c = RadarCycles()
                c.select(ids)
                for (id in all) send(c,id,if (id == sid) dm else -1,kind==1)
                val result = BoardDetection().read(c.snapshot(),state,100)
                val selected = sid in ids && types and kind != 0
                val expected = when {
                    !selected || dm > 50 -> 0
                    dm <= 30 -> 2
                    else -> 1
                }
                assertEquals("mask=$mask types=$types id=$sid kind=$kind dm=$dm",expected,result.level)
                assertTrue(result.global.missing.isEmpty())
                assertEquals(if(selected) sid else null,result.global.direction)
                assertEquals(selected,sid in result.nearest.keys)
                assertTrue(result.writeBrakeBit)
                assertEquals(listOf(2,3,1)[expected],PpiProtocol.maskForAlarm(result.level))
                checked++
            }
            val d = listOf(50,30,20,51)
            val c = RadarCycles().apply { select(ids) }
            for (id in all) send(c,id,d[id-1],id==1 || id==4)
            val choice = ids.filter { if(it==1 || it==4) state.detectPerson else state.detectStationary }
            val winner = choice.minByOrNull { d[it-1] }
            val result = BoardDetection().read(c.snapshot(),state,100)
            assertEquals(winner,result.global.direction)
            assertEquals(when(winner) { 2,3 -> 2; 1 -> 1; else -> 0 },result.level)
            checked++
        }
        assertEquals(3136,checked)
    }
}
