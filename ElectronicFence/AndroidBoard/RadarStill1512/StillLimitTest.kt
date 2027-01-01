package com.sr71.radar

import com.sr71.radar.Sr71Analysis as A
import com.sr71.radar.Sr71Protocol as P
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import org.junit.Assert.*
import org.junit.Test

/** Only synthetic cycles. Times are absolute measurement times in milliseconds. */
class StillLimitTest {
    private val live = BoardObservation()
    private val lanes = Array(5) { DistanceCycles() }
    private val seq = IntArray(5)
    private val limits = DistanceLimits()
    private val both = TargetSelection()
    private val people = TargetSelection(true,false)
    private val objects = TargetSelection(false,true)
    private val warnings = Array(5) { PersonWarningWindow() }

    private fun point(id:Int=23, y:Int=25, vy:Int=0, x:Int=0, dyn:Int=0) = ByteArray(8).also {
        it[0] = id.toByte()
        P.insertSignal(it,19,13,5000L+y)
        P.insertSignal(it,24,11,1024L+x)
        P.insertSignal(it,46,10,512L+vy)
        P.insertSignal(it,53,9,256)
        P.insertSignal(it,48,3,dyn.toLong())
        P.insertSignal(it,56,8,142)
    }
    private fun step(now:Long, vararg raw:ByteArray, lane:Int=1):Map<Int,String> {
        val h=ByteArray(8)
        h[0]=raw.size.toByte()
        P.insertSignal(h,16,16,(++seq[lane]).toLong())
        val a=lanes[lane]
        a.start(P.parseObjStatus(h),now)
        live.accept(lane,"OBJ_STATUS",h,a.sample)
        for (p in raw) {
            a.add(P.parseObjGeneral(p),now)
            live.accept(lane,"OBJ_GENERAL",p,a.sample)
        }
        val sample=a.sample!!
        assertEquals(now,sample.time)
        val labels=live.labels(lane,sample.frame)
        warnings[lane].observe(sample,labels,limits,people)
        return labels.mapValues { it.value.first }
    }
    private fun walk(lane:Int=1,y:Int=25) {
        repeat(6) {
            assertEquals(A.LABEL_PERSON,step(100L*it,point(y=y+5-it,vy=-4),lane=lane)[23])
        }
    }
    private fun hit(sel:TargetSelection, enabled:Boolean=true, lane:Int=1):DistanceHit {
        val frame=lanes[lane].sample!!.frame
        return limits.evaluate(frame,sel,enabled,live.labels(lane,frame))
    }
    private fun phone(now:Long,tracking:Boolean):Int {
        val bytes=ByteArrayOutputStream()
        live.write(DataOutputStream(bytes),now,tracking)
        val reader=DataInputStream(bytes.toByteArray().inputStream())
        assertEquals(2,reader.readUnsignedByte())
        reader.readUnsignedByte()
        assertEquals(0,reader.readUnsignedByte())
        assertEquals(1,reader.readUnsignedByte())
        reader.readUnsignedShort()
        assertEquals(1,reader.readUnsignedByte())
        reader.readFully(ByteArray(8))
        return reader.readUnsignedByte()
    }
    @Test fun strictlyAfterThreeSecondsChangesWireAndObjectZoneAtOnce() {
        walk()
        for(t in 600L..3600L step 100) assertEquals(A.LABEL_PERSON,step(t,point())[23])
        assertEquals(3,phone(3600,true))
        assertEquals(3,phone(3600,false))
        assertEquals(2,hit(both).level)
        assertEquals(A.LABEL_STATIC,step(3601,point())[23])
        assertEquals(0,phone(3601,true))
        assertEquals(0,phone(3601,false))
        assertEquals(3,hit(both).level)
        assertEquals(3,hit(objects).level)
        assertEquals(0,hit(both,false).level)
        assertEquals(0,hit(people).level)
        assertEquals(0,hit(TargetSelection(false,false)).level)
        assertEquals(3,warnings[1].apply(3601,true,both,hit(both)).level)
        // Only people enabled: continued static packets cannot extend the old clock.
        for(t in 3700L..8600L step 100) {
            assertEquals(A.LABEL_STATIC,step(t,point())[23])
            assertEquals(if(t<8600L) 2 else 0,warnings[1].apply(t,true,people,hit(people)).level)
        }
    }
    @Test fun eachLaneUsesItsOwnTrackAndZone() {
        val ranges=intArrayOf(0,30,31,50,51)
        for(i in 1..4) walk(i,ranges[i])
        for(t in 600L..3700L step 100) for(i in 1..4) {
            val speed=if(i==2 && t==3000L) 4 else 0
            step(t,point(y=ranges[i],vy=speed),lane=i)
        }
        for(i in 1..4) {
            assertEquals(if(i==2) 2 else 0,hit(people,lane=i).level)
            assertEquals(listOf(3,2,2,0)[i-1],hit(both,lane=i).level)
        }
        for(t in 3800L..6200L step 100) step(t,point(y=31),lane=2)
        assertEquals(0,hit(people,lane=2).level)
        assertEquals(2,hit(both,lane=2).level)
    }
    @Test fun jitterIsAllowedButAccumulatingDisplacementAndMotionRestartTheClock() {
        walk()
        for(i in 0..30) assertEquals(A.LABEL_PERSON,step(600L+i*100,point(x=i%2))[23])
        // Each step is only one reporting bin, but now two bins from the origin.
        assertEquals(A.LABEL_PERSON,step(3700,point(x=2))[23])
        for(i in 1..29) assertEquals(A.LABEL_PERSON,step(3700L+i*100,point(x=2))[23])
        assertEquals(A.LABEL_PERSON,step(6700,point(x=2,vy=4))[23])
        for(i in 0..30) assertEquals(A.LABEL_PERSON,step(6800L+i*100,point(x=2+i%2))[23])
        assertEquals(A.LABEL_STATIC,step(9900,point(x=2))[23])
        for(i in 1..8) assertEquals(A.LABEL_PERSON,step(9900L+i*100,point(y=25+i,vy=4,x=2))[23])
        assertEquals(A.LABEL_PERSON,step(10800,point(y=33,x=2))[23])
    }
    @Test fun emptyCycleAndMissingTimeDoNotSpendTheNewTracksStillnessBudget() {
        walk()
        for(t in 600L..3500L step 100) step(t,point())
        assertTrue(step(3600).isEmpty())
        assertTrue(live.snapshot(6000).samples.isEmpty())
        for(t in 7000L..10000L step 100) assertEquals(A.LABEL_PERSON,step(t,point(id=34))[34])
        assertEquals(5,phone(10000,true))
        assertEquals(A.LABEL_STATIC,step(10040,point(id=34))[34])
        assertEquals(0,phone(10040,true))
        assertTrue(live.returnedIds(1,lanes[1].sample!!.frame).isEmpty())
        assertTrue(step(10100).isEmpty())
        assertEquals(A.LABEL_STATIC,step(10500,point(id=39))[39])
    }
    @Test fun activeDopplerAndDirectionAreNotStillnessAndNoUiTickExpiresATrack() {
        walk()
        for(t in 600L..6900L step 100) {
            val p=if(t==2900L) point(dyn=3) else if(t==5200L) point(vy=-2) else point()
            assertEquals(A.LABEL_PERSON,step(t,p)[23])
        }
        repeat(20) { assertEquals(2,hit(people).level) }
        assertEquals(A.LABEL_PERSON,step(11100,point())[23])
        assertEquals(5,phone(11100,true))
    }
    @Test fun independentTargetsAndReset() {
        for(i in 0..5) step(100L*i,point(y=30-i,vy=-4),point(46,43-i,-4,x=20))
        for(i in 0..35) {
            val labels=step(600L+i*100,point(),point(46,38,if(i==23) 4 else 0,x=20))
            assertEquals(if(i<=30) A.LABEL_PERSON else A.LABEL_STATIC,labels[23])
            assertEquals(A.LABEL_PERSON,labels[46])
        }
        assertEquals(mapOf(23 to 3,46 to 2),hit(both).levels)
        live.reset(1)
        lanes[1].reset()
        assertEquals(A.LABEL_STATIC,step(4300,point(46,38,x=20))[46])
    }
}
