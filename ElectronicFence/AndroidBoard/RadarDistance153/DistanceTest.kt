package com.sr71.radar

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.hypot

class DistanceTest {
    private val limits=DistanceLimits()
    private fun obj(id:Int,lo:Double,lat:Double=0.0,v:Double=0.0) =
        Sr71Protocol.RadarTarget(id,lo,lat,v,0.0,0,6.0,hypot(lo,lat),0.0,v)
    private fun frame(vararg points:Sr71Protocol.RadarTarget):RadarFrame {
        val data=points.toList()
        return RadarFrame(data,Sr71Analysis.TargetTracker().update(data))
    }
    private fun status(n:Int,seq:Int) = Sr71Protocol.ObjStatus(n,seq,1)
    @Test fun boundariesUseRealRangeBeforeFormatting(){
        val expected=listOf(3,3,2,2,0,0,0,0)
        val values=listOf(0.0,3.0,3.001,5.0,5.001,Double.NaN,Double.POSITIVE_INFINITY,-1.0)
        assertEquals(expected,values.map(limits::level))
        assertEquals(2,limits.evaluate(frame(obj(2,3.0,4.0)),TargetSelection(),true).level)
        assertEquals(0,limits.evaluate(frame(obj(1,3.0,4.1)),TargetSelection(),true).level)
        assertEquals(3,limits.evaluate(frame(obj(1,1.8,-2.4)),TargetSelection(),true).level)
    }
    @Test fun savedLimitsAreAtomicAndBounded(){
        for(b in 1..199)for(w in b+1..200) {
            val pair=DistanceLimits(b,w)
            assertEquals(pair,DistanceLimits.unpack(pair.packed))
            assertEquals(3,pair.level(b/10.0))
            assertEquals(2,pair.level(w/10.0))
            assertEquals(0,pair.level(w/10.0+.01))
        }
        for(pair in listOf(0 to 1,30 to 30,50 to 30,100 to 201)){
            assertTrue(runCatching {DistanceLimits(pair.first,pair.second)}.isFailure)
        }
        assertEquals(limits,DistanceLimits.unpack(-1))
    }
    @Test fun allChannelsUseTheSameSelectionAndBothOutputs(){
        val data=frame(obj(1,1.0,v=0.75),obj(2,4.5),obj(3,6.0,v=4.0))
        val objects=limits.evaluate(data,TargetSelection(false,true),true)
        assertEquals(2,objects.level); assertEquals(4.5,objects.nearest,0.00001)
        assertEquals(3,limits.evaluate(data,TargetSelection(true,false),true).level)
        assertEquals(0,limits.evaluate(data,TargetSelection(),false).level)
        assertEquals(0,limits.evaluate(data,TargetSelection(false,false),true).level)
        assertEquals(3,data.targets.size)
        assertEquals(3,DistanceLimits(45,50).evaluate(data,TargetSelection(false,true),true).level)
    }
    @Test fun incompleteRepeatedAndEmptyCycles(){
        val c=DistanceCycles()
        c.add(obj(1,1.0),20);assertNull(c.sample)
        c.start(status(2,65535),100)
        c.add(obj(1,1.0),110);c.add(obj(1,1.0),115)
        assertNull(c.sample)
        c.add(obj(2,4.0),120)
        val s=requireNotNull(c.sample)
        assertEquals(2,s.frame.targets.size)
        c.start(status(0,65535),130);assertSame(s,c.sample)
        c.start(status(0,0),140);assertTrue(c.sample!!.frame.targets.isEmpty())
        c.start(status(1,65535),145);c.add(obj(3,2.0),160)
        assertTrue(c.sample!!.frame.targets.isEmpty())
        c.reset();assertNull(c.sample)
    }
    @Test fun oldFramesAndHeartbeatCannotRenewAnAlarm(){
        val c=DistanceCycles()
        c.start(status(1,0),100);c.add(obj(1,2.0),130)
        assertTrue(c.sample!!.fresh(2630))
        c.start(status(2,1),160);c.add(obj(1,9.0),180)
        assertEquals(2.0,c.sample!!.frame.targets.single().range,0.0)
        assertFalse(c.sample!!.fresh(2631))
        c.start(status(1,2),3300);c.add(obj(1,1.5),3850)
        assertNull(c.sample)
    }
    @Test fun discardedHeaderCannotCompleteAnEarlierCycle(){
        val c=DistanceCycles()
        c.start(status(2,9),100)
        c.add(obj(1,2.5),110)
        c.start(status(1,8),120)
        c.add(obj(2,4.5),130)
        assertNull(c.sample)
        c.start(status(1,10),150)
        c.add(obj(3,5.0),160)
        assertEquals(3,c.sample!!.frame.targets.single().objId)
    }
    @Test fun controllerMappingForEveryDistanceAndNoData(){
        val result=mapOf(2.9 to 1,3.0 to 1,3.01 to 3,5.0 to 3,5.1 to 2)
        for((r,mask) in result){
            assertEquals(mask,PpiProtocol.maskForAlarm(limits.level(r)))
            assertEquals(setOf(0,1),PpiProtocol.writeOrder(mask).toSet())
        }
        assertEquals(2,PpiProtocol.maskForAlarm(DistanceHit.NONE.level))
    }
}
