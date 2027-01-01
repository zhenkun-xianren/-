package com.sr71.radar

import org.junit.Assert.*
import org.junit.Test
import com.sr71.radar.Sr71Analysis as A

class PersonWarningTest {
    private val people=TargetSelection(true,false)
    private val objects=TargetSelection(false,true)
    private val both=TargetSelection(true,true)
    private val none=TargetSelection(false,false)
    private fun point(id:Int, x:Double,y:Double=0.0)=
        Sr71Protocol.RadarTarget(id,x,y,0.0,0.0,0,6.0,kotlin.math.hypot(x,y),0.0,0.0)
    private fun frame(vararg hits:Pair<Sr71Protocol.RadarTarget,String>) =
        RadarFrame(hits.map { it.first },hits.associate { it.first.objId to (it.second to 0.0) })

    @Test fun originalAndAddedPeopleShareWarningOnlyInBothZones() {
        for (base in listOf(A.LABEL_PERSON,A.LABEL_STATIC,A.LABEL_CAR)) {
            for (controls in listOf(people,both)) {
                for (limits in listOf(DistanceLimits(),DistanceLimits(17,42),DistanceLimits(1,2),DistanceLimits(199,200))) {
                    val red=limits.brake/10.0
                    val yellow=limits.warning/10.0
                    for (distance in listOf(0.0,red-0.001,red,red+0.001,yellow-0.001,yellow,yellow+0.001)) {
                        val f=frame(point(2,distance) to base)
                        val shown=mapOf(2 to (A.LABEL_PERSON to 0.0))
                        val hit=limits.evaluate(f,controls,true,shown)
                        val inside=distance<=yellow
                        assertEquals(if(inside) DistanceLimits.WARNING else 0,hit.level)
                        assertEquals(if(inside) 3 else 2,PpiProtocol.maskForAlarm(hit.level))
                        assertEquals(if(inside) mapOf(2 to 2) else emptyMap<Int,Int>(),hit.levels)
                        assertEquals(base,f.labels.getValue(2).first)
                    }
                }
            }
        }
    }

    @Test fun warningIsNotRecomputedFromTheNearestPointAndDoesNotMaskBraking() {
        for (order in listOf(false,true)) {
            val person=point(1,0.8) to A.LABEL_STATIC
            val item=point(2,1.8,-2.4) to A.LABEL_STATIC
            val far=point(3,0.0,4.2) to A.LABEL_CAR
            val f=if(order) frame(item,person,far) else frame(person,far,item)
            val shown=f.labels+(1 to (A.LABEL_PERSON to 0.0))
            val mixed=DistanceLimits().evaluate(f,both,true,shown)
            assertEquals(mapOf(1 to 2,2 to 3,3 to 2),mixed.levels)
            assertEquals(3,mixed.level)
            assertEquals(3.0,mixed.nearest,1e-8)
            assertEquals(1,PpiProtocol.maskForAlarm(mixed.level))
            val noObject=DistanceLimits().evaluate(f,people,true,shown)
            assertEquals(mapOf(1 to 2),noObject.levels)
            assertEquals(2,noObject.level)
            assertEquals(0.8,noObject.nearest,1e-8)
            assertEquals(2,DistanceLimits(29,50).evaluate(f,both,true,shown).level)
        }
    }

    @Test fun originalObjectOnlyPathAndOffSwitches() {
        val f=frame(point(1,1.0) to A.LABEL_STATIC,point(2,2.0) to A.LABEL_PERSON)
        val display=f.labels+(1 to (A.LABEL_PERSON to 0.0))
        val limits=DistanceLimits()
        assertEquals(mapOf(1 to 3),limits.evaluate(f,objects,true,display).levels)
        assertEquals(mapOf(1 to 2,2 to 2),limits.evaluate(f,both,true,display).levels)
        assertEquals(mapOf(2 to 2),limits.evaluate(f,people,true).levels)
        assertEquals(DistanceHit.NONE,limits.evaluate(f,none,true,display))
        assertEquals(DistanceHit.NONE,limits.evaluate(f,both,false,display))
        assertEquals(DistanceHit.NONE,limits.evaluate(RadarFrame.EMPTY,both,true,display))
        assertEquals(DistanceHit.NONE,limits.evaluate(frame(point(2,Double.NaN) to A.LABEL_PERSON),people,true))
    }

    @Test fun newLimitsApplyToAlreadyVisibleFrameWithoutChangingRangeGeometry() {
        val f=frame(point(6,3.0,4.0) to A.LABEL_PERSON)
        assertEquals(0,DistanceLimits(12,49).evaluate(f,people,true).level)
        assertEquals(2,DistanceLimits(12,50).evaluate(f,people,true).level)
        assertEquals(2,DistanceLimits(50,60).evaluate(f,both,true).level)
        assertEquals(0,DistanceLimits(5,25).evaluate(f,both,true).level)
    }

    @Test fun independentDirectionsDoNotReuseOneIdOrCancelAnotherRequest() {
        val limits=DistanceLimits()
        val lanes=List(4){ frame(point(7,1.5) to A.LABEL_STATIC) }
        for (sid in lanes.indices) {
            val warning=lanes.mapIndexed { index,f ->
                limits.evaluate(f,both,index==sid,mapOf(7 to (A.LABEL_PERSON to 0.0))).level
            }
            assertEquals(2,warning.maxOrNull())
            assertEquals(1,warning.count{it>0})
            val mixed=lanes.mapIndexed { index,f ->
                val labels=if(index==sid) mapOf(7 to (A.LABEL_PERSON to 0.0)) else f.labels
                limits.evaluate(f,both,true,labels).level
            }
            assertEquals(2,mixed[sid])
            assertEquals(3,mixed.maxOrNull())
            assertEquals(3,mixed.count{it==3})
        }
    }

    private val limits=DistanceLimits()
    private fun observation(timer:PersonWarningWindow, time:Long, distance:Double=2.0,
                            type:String=A.LABEL_PERSON, selection:TargetSelection=people) {
        val f=frame(point(1,distance) to A.LABEL_STATIC)
        timer.observe(DistanceCycles.Sample(f,time,emptyList(),emptyMap()),
            mapOf(1 to (type to 0.0)), limits,selection)
    }

    @Test fun reappearanceAtFourSecondsMovesDeadlineToNineSeconds() {
        val timer=PersonWarningWindow()
        observation(timer,0)
        assertEquals(2,timer.apply(0,true,people,DistanceHit.NONE).level)
        assertEquals(2,timer.apply(3999,true,people,DistanceHit.NONE).level)
        observation(timer,4000)
        assertEquals(2,timer.apply(5000,true,people,DistanceHit.NONE).level)
        val held=timer.apply(8999,true,people,DistanceHit.NONE)
        assertSame(PersonWarningWindow.DELAYED,held)
        assertTrue(held.levels.isEmpty())
        assertEquals(Double.MAX_VALUE,held.nearest,0.0)
        assertEquals(3,PpiProtocol.maskForAlarm(held.level))
        assertSame(DistanceHit.NONE,timer.apply(9000,true,people,DistanceHit.NONE))
    }

    @Test fun denseCyclesDoNotStackAndRedrawsDoNotRefresh() {
        val timer=PersonWarningWindow()
        for(t in 0L..4000L step 20L) observation(timer,t)
        for(t in 4000L..6400L step 50L) {
            observation(timer,4000)
            assertEquals(2,timer.apply(t,true,people,DistanceHit.NONE).level)
        }
        observation(timer,3999)
        assertEquals(2,timer.apply(8999,true,people,DistanceHit.NONE).level)
        assertEquals(0,timer.apply(9000,true,people,DistanceHit.NONE).level)
    }

    @Test fun onlyInRangePeopleRefreshAndObjectsNeverExtendTheTimer() {
        val timer=PersonWarningWindow()
        observation(timer,1,5.001)
        observation(timer,2,type=A.LABEL_STATIC)
        observation(timer,3,selection=objects)
        assertEquals(0,timer.apply(5,true,people,DistanceHit.NONE).level)
        observation(timer,50,5.0)
        observation(timer,4000,5.001)
        observation(timer,4100,type=A.LABEL_CAR)
        val brake=limits.evaluate(frame(point(2,1.3) to A.LABEL_STATIC),both,true)
        assertSame(brake,timer.apply(4200,true,both,brake))
        assertEquals(3,brake.level)
        assertEquals(2,timer.apply(5049,true,both,DistanceHit.NONE).level)
        assertEquals(0,timer.apply(5050,true,both,DistanceHit.NONE).level)
        assertSame(brake,timer.apply(6000,true,both,brake))
        assertEquals(0,timer.apply(6001,true,both,DistanceHit.NONE).level)
    }

    @Test fun eachChannelExpiresIndependentlyAndExplicitOffCancels() {
        val four=List(4){PersonWarningWindow()}
        four.forEachIndexed { i,timer -> observation(timer,i*1000L) }
        fun levels(t:Long)=four.map { it.apply(t,true,people,DistanceHit.NONE).level }
        assertEquals(listOf(0,2,2,2),levels(5000L))
        four[1].apply(5200L,false,people,DistanceHit.NONE)
        four[2].apply(5200L,true,objects,DistanceHit.NONE)
        assertEquals(listOf(0,0,0,2),levels(5201L))
        assertEquals(listOf(0,0,0,0),levels(8000L))
        assertEquals(0,PersonWarningWindow().apply(9000,true,people,DistanceHit.NONE).level)
    }
}
