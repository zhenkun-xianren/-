package com.sr71.radar

import org.junit.Assert.*
import org.junit.Test
import com.sr71.radar.Sr71Protocol as P
import com.sr71.radar.Sr71Analysis as A

class TrackTest {
    private val live = BoardObservation()
    private val cycles = DistanceCycles()
    private var now = 1000L
    private var seq = 0
    private var baseline = ""
    private fun send(dm: Int, speed: Int = 0, ms: Int = 100, id: Int = 7, x: Int = 0): String {
        now += ms
        val h = ByteArray(8)
        h[0] = 1
        P.insertSignal(h,16,16,(seq++).toLong())
        cycles.start(P.parseObjStatus(h), now)
        live.accept(1,"OBJ_STATUS",h,cycles.sample)
        val raw = ByteArray(8)
        raw[0] = id.toByte()
        P.insertSignal(raw,19,13,5000L+dm)
        P.insertSignal(raw,24,11,1024L+x)
        P.insertSignal(raw,46,10,512L+speed)
        P.insertSignal(raw,53,9,256)
        val original = raw.copyOf()
        cycles.add(P.parseObjGeneral(raw),now)
        live.accept(1,"OBJ_GENERAL",raw,cycles.sample)
        val frame = cycles.sample!!.frame
        baseline = frame.labels.getValue(id).first
        val shown = live.labels(1,frame).getValue(id)
        assertArrayEquals(original,raw)
        assertEquals(baseline,frame.labels.getValue(id).first)
        assertEquals(frame.labels.getValue(id).second,shown.second,0.0)
        return shown.first
    }

    @Test fun longitudinalAtLowReportedSpeedThenTurnBack() {
        val approach = (48 downTo 43).map { send(it, -1) }
        assertEquals(A.LABEL_STATIC,baseline)
        assertEquals(A.LABEL_PERSON,approach.last())
        for (y in 44..48) assertEquals(A.LABEL_PERSON,send(y, 1))
        assertEquals(A.LABEL_STATIC,baseline)
    }

    @Test fun departingSlowlyAtFiveHz() {
        val labels = (20..26).map { send(it, 0, 200) }
        assertEquals(A.LABEL_STATIC,baseline)
        assertEquals(A.LABEL_PERSON,labels.last())
    }

    @Test fun trackedStopDoesNotExpireAtTwoOrFiveSeconds() {
        repeat(4) { send(40-it, -4) }
        repeat(400) {
            assertEquals("stopped sample $it",A.LABEL_PERSON,send(37))
            assertEquals(A.LABEL_STATIC,baseline)
        }
    }

    @Test fun staticTargetsJitterStepAndFastVehicleStayOut() {
        repeat(80) { assertEquals(A.LABEL_STATIC,send(35+it%3-1)) }
        // The base displacement rule can fire on an isolated step. Never latch that jump.
        repeat(20) { val shown = send(39); assertEquals(baseline,shown) }
        assertEquals(A.LABEL_STATIC,baseline)
        repeat(6) { assertEquals(A.LABEL_CAR,send(40+it*3,12)) }
        assertEquals(A.LABEL_STATIC,send(55,ms=1100))
    }

    @Test fun highSpeedAndPositionJumpBreakContinuity() {
        repeat(4) { send(42,4) }
        assertEquals(A.LABEL_CAR,send(42,12))
        assertEquals(A.LABEL_STATIC,send(42))
        repeat(4) { send(42,4) }
        assertEquals(A.LABEL_STATIC,send(25))
        repeat(4) { send(25,4) }
        assertEquals(A.LABEL_STATIC,send(36,id=8))
        repeat(4) { send(25,4) }
        assertEquals(A.LABEL_STATIC,send(25,ms=8001))
    }

    @Test fun uniqueReappearanceAtTimeAndRadiusBoundary() {
        repeat(4){ send(25,-4) }
        assertEquals(A.LABEL_PERSON,send(30,ms=8000,id=8))
        assertEquals(A.LABEL_STATIC,baseline)
        assertEquals(setOf(8),live.returnedIds(1,cycles.sample!!.frame))
        assertEquals(A.LABEL_PERSON,send(30,id=8))
        live.hold=0
        assertEquals(A.LABEL_STATIC,send(30,id=8))
    }

    @Test fun noMatchWhenOutsideRadiusOrVehicle() {
        repeat(4){ send(25,-4) }
        assertEquals(A.LABEL_STATIC,send(31,ms=400,id=8))
        assertEquals(A.LABEL_CAR,send(25,12,ms=400,id=9))
        assertEquals(A.LABEL_STATIC,send(25,ms=400,id=10))
    }

    @Test fun lateralWanderWithoutDepthChangeDoesNotLatch() {
        for (x in listOf(1,2,3,4,5,6,5,4,3,2,1,0))
            assertEquals(A.LABEL_STATIC,send(44,x=x))
    }

    @Test fun reappearanceRequiresUniqueMatchInBothDirections() {
        fun simulate(old:List<Int>, fresh:List<Int>) {
            val engine = com.sr71.observer.Engine("can0")
            fun cycle(n:Int,ids:List<Int>,moving:Boolean) {
                val h=byteArrayOf(ids.size.toByte(),0,n.toByte(),0,0,0,0,0)
                engine.accept(0x64A,h,100L*n)
                for ((index,id) in ids.withIndex()) {
                    val data=ByteArray(8)
                    data[0]=id.toByte()
                    P.insertSignal(data,19,13,5035)
                    P.insertSignal(data,24,11,1024L+index)
                    P.insertSignal(data,46,10,if(moving)516L else 512L)
                    P.insertSignal(data,53,9,256)
                    engine.accept(0x64B,data,100L*n)
                }
            }
            repeat(4){cycle(it,old,true)}
            cycle(4,emptyList(),false)
            assertTrue(engine.shot(400).samples.getValue(4).hits.isEmpty())
            cycle(65,fresh,false)
            val hits=engine.shot(6500).samples.getValue(4).hits
            assertEquals(fresh.size,hits.size)
            assertTrue(hits.all { !it.returned && it.trial(255)==A.LABEL_STATIC })
        }
        simulate(listOf(1),listOf(3,4))
        simulate(listOf(1,2),listOf(3))
    }
}
