package com.sr71.observer

import org.junit.Assert.*
import org.junit.Test

class TravelPulseTest {
    private fun scan(n:Int,sid:Int,dt:Long=n*50L,drive:DriveExample=DriveExample.FORWARD):Sample {
        val e=Engine("demo")
        drive.render(e,n,dt)
        return e.shot(dt).samples.getValue(sid)
    }

    @Test fun noSelfSupportAndNoReusingAFrame() {
        val p=TravelPulse()
        for(n in 0..16) p.update(1,scan(n,1))
        assertNull(p.independent(1,800L))
        assertNull(p.independent(3,800L))
        assertEquals(1,p.independent(2,800L)?.views)
        repeat(10) { p.update(1,scan(16,1)) }
        assertNull(p.independent(2,800L))
    }
    @Test fun resetGapAndStaleInputClearSupport() {
        val p=TravelPulse()
        for(n in 4..18) for(s in 1..2) p.update(s,scan(n,s))
        val cue=p.independent(4,900L)!!
        assertEquals(2,cue.views)
        assertEquals(0.9,cue.forward,0.20)
        assertNull(p.independent(4,1100L))
        p.reset(1)
        assertNull(p.independent(4,900L))
        p.update(2,scan(21,2))
        assertNull(p.independent(1,1050L))
    }
    @Test fun conflictingDirectionsDoNotGiveConsensus() {
        val p=TravelPulse()
        for(n in 6..19) {
            p.update(1,scan(n,1))
            p.update(2,scan(n,2,drive=DriveExample.REVERSE))
        }
        assertTrue(p.independent(1,950L)!!.forward<0.0)
        assertTrue(p.independent(2,950L)!!.forward>0.0)
        assertNull(p.independent(3,950L))
        assertNull(p.independent(4,950L))
    }

    @Test fun emptyFramesAndDiscontinuityDoNotExtendSupport() {
        val p=TravelPulse()
        for(n in 0..10) p.update(1,scan(n,1))
        assertNotNull(p.independent(2,500L))
        for(n in 11..15)p.update(1,scan(n,1).copy(hits=emptyList()))
        assertNull(p.independent(2,750L))
        for(n in 16..26)p.update(1,scan(n,1))
        assertNotNull(p.independent(2,1300L))
        p.update(1,scan(27,1,100L))
        assertNull(p.independent(2,100L))
    }

    @Test fun elapsedTimeAndDistinctMeasurementsAreBothRequired() {
        val p=TravelPulse()
        for(n in 6..16)p.update(1,scan(n,1,n*10L))
        assertNull(p.independent(2,160L))
        for(n in 17..27) p.update(1,scan(n,1,160+(n-16)*40L))
        assertNotNull(p.independent(2,600L))
    }
}
