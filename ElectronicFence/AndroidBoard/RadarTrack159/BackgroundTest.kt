package com.sr71.radar

import com.sr71.radar.Sr71Protocol as P
import com.sr71.radar.Sr71Analysis as A
import org.junit.Assert.*
import org.junit.Test

// Synthetic tracks only. Distances are decimetres, velocities are in quarter m/s.
class BackgroundTest {
    private val cycles=DistanceCycles()
    private val review=BoardObservation()
    private var now=5000L
    private var seq=10
    private fun point(id:Int,x:Int,y:Int,vy:Int=0):ByteArray = ByteArray(8).also {
        it[0]=id.toByte()
        P.insertSignal(it,19,13,5000L+y)
        P.insertSignal(it,24,11,1024L+x)
        P.insertSignal(it,46,10,512L+vy)
        P.insertSignal(it,53,9,256)
        P.insertSignal(it,56,8,156)
    }
    private fun step(dt:Int,vararg points:ByteArray):Map<Int,String>{
        now+=dt
        val h=ByteArray(8)
        h[0]=points.size.toByte()
        P.insertSignal(h,16,16,(seq++).toLong())
        cycles.start(P.parseObjStatus(h),now)
        review.accept(1,"OBJ_STATUS",h,cycles.sample)
        for (p in points) {
            cycles.add(P.parseObjGeneral(p),now)
            review.accept(1,"OBJ_GENERAL",p,cycles.sample)
        }
        val frame=cycles.sample!!.frame
        val original=frame.labels.toMap()
        val result=review.labels(1,frame).mapValues { it.value.first }
        assertEquals(original,frame.labels)
        assertEquals(points.size,result.size)
        return result
    }
    @Test fun diagonalWobbleCannotLatchOrSeedReturn() {
        for (i in 0..3) assertEquals(A.LABEL_STATIC,step(100,point(21,12-i,55-i))[21])
        repeat(6){assertEquals(A.LABEL_STATIC,step(40,point(21,9,52))[21])}
        assertTrue(step(60).isEmpty())
        assertEquals(A.LABEL_STATIC,step(120,point(18,9,53))[18])
    }
    @Test fun rapidChainOfShortJumpsLosesOldStop() {
        repeat(4){assertEquals(A.LABEL_PERSON,step(100,point(16,0,71-it,-4))[16])}
        for (i in 1..5) step(40,point(16,i*3,68))
        repeat(15){assertEquals(A.LABEL_STATIC,step(40,point(16,15,68))[16])}
        step(80)
        assertEquals(A.LABEL_STATIC,step(120,point(19,15,68))[19])
    }
    @Test fun sustainedSlowWalkCanStopAndReturn() {
        for(i in 0..6)step(140,point(5,12,34+i))
        repeat(8){assertEquals(A.LABEL_PERSON,step(40,point(5,12,40))[5])}
        assertTrue(step(40).isEmpty())
        assertEquals(A.LABEL_PERSON,step(1500,point(25,12,41))[25])
    }
    @Test fun stationaryJitterNearTwoWalkersDoesNotSuppressThem() {
        for (i in 0..8) {
            val shown=step(100,point(21,-10,57-i,-4),point(10,10,42+i,4),point(14,0,45+i%2))
            assertEquals(A.LABEL_PERSON,shown[21])
            assertEquals(A.LABEL_PERSON,shown[10])
            assertEquals(A.LABEL_STATIC,shown[14])
        }
    }

    @Test fun shortDopplerBurstCannotLatchOrTransferAtHighRefresh() {
        for (n in 1..5) {
            val id = 10 + n
            repeat(n) { i ->
                // Keep the current-frame classification even before there is a history.
                assertEquals(A.LABEL_PERSON,step(40,point(id,-5,61-i/2,-4))[id])
            }
            val y=61-(n-1)/2
            repeat(75) {
                assertEquals(A.LABEL_STATIC,step(40,point(id,-5+it%2,y))[id])
            }
            assertTrue(step(40).isEmpty())
            val next = 90 + n
            assertEquals(A.LABEL_STATIC,step(1200,point(next,-5,y-1))[next])
            assertTrue(review.returnedIds(1, cycles.sample!!.frame).isEmpty())
            assertTrue(step(40).isEmpty())
        }
    }

    @Test fun shortBurstDoesNotTransferDirectlyOnLoss() {
        repeat(3){step(40,point(33,7,55,-4))}
        step(40)
        assertEquals(A.LABEL_STATIC,step(500,point(40,7,55))[40])
        assertTrue(review.returnedIds(1, cycles.sample!!.frame).isEmpty())
    }

    @Test fun motionFlagAloneAndAlternatingSpeedDoNotEarnRetention() {
        repeat(24) { i ->
            val flag=point(22,-15,24).also { it[6]=(it[6].toInt() or 1).toByte() }
            step(40,flag,point(23,16,77,if(i%2==0)4 else -4))
        }
        repeat(20){
            val labels=step(40,point(22,-15,24),point(23,16,77))
            assertEquals(A.LABEL_STATIC,labels[22])
            assertEquals(A.LABEL_STATIC,labels[23])
        }
    }

    @Test fun separatedPulsesDoNotAccumulate() {
        repeat(10) {
            repeat(3){step(40,point(41,-2,26,4))}
            assertEquals(A.LABEL_STATIC,step(40,point(41,-2,26))[41])
        }
    }

    @Test fun realWalkAtHighRefreshRetainsStopAndUniqueReturn() {
        for (n in 0..15) step(40,point(12,2,52-(n*2/5),-4))
        repeat(250){assertEquals(A.LABEL_PERSON,step(40,point(12,2,46))[12])}
        assertTrue(step(40).isEmpty())
        assertEquals(A.LABEL_PERSON,step(5500,point(19,3,46))[19])
        assertEquals(setOf(19),review.returnedIds(1, cycles.sample!!.frame))
    }


    @Test fun shortPulseOnReturnedTrackDoesNotBuyEightMoreSeconds() {
        for (i in 0..6) step(100,point(7,4,66-i,-4))
        assertEquals(A.LABEL_PERSON,step(5600,point(15,4,60))[15])
        repeat(3){step(40,point(15,4,60,-4))}
        step(40,point(15,4,60))
        step(40)
        assertEquals(A.LABEL_STATIC,step(2500,point(27,4,60))[27])
    }

    @Test fun clientGetsStaticTagAfterNoiseAndReturn() {
        repeat(3){step(40,point(16,3,60,-4))}
        step(40,point(16,3,60))
        fun mobileTag():Int {
            val bytes=java.io.ByteArrayOutputStream()
            review.write(java.io.DataOutputStream(bytes),now,true)
            val input=java.io.DataInputStream(bytes.toByteArray().inputStream())
            assertEquals(2,input.readUnsignedByte())
            input.readUnsignedByte()
            assertEquals(0,input.readUnsignedByte())
            assertEquals(1,input.readUnsignedByte())
            input.readUnsignedShort()
            assertEquals(1,input.readUnsignedByte())
            input.readFully(ByteArray(8))
            return input.readUnsignedByte()
        }
        assertEquals(0,mobileTag())
        step(40)
        step(1200,point(17,3,60))
        assertEquals(0,mobileTag())
    }

    @Test fun establishedBackgroundNeedsPositionChangeEvenAfterSustainedVelocity() {
        repeat(30){step(40,point(27,-3,70+it%2))}
        repeat(15){assertEquals(A.LABEL_PERSON,step(40,point(27,-3,70+it%2,-4))[27])}
        repeat(50){assertEquals(A.LABEL_STATIC,step(40,point(27,-3,70))[27])}
        step(40)
        assertEquals(A.LABEL_STATIC,step(500,point(26,-3,70))[26])
    }

    @Test fun verifiedWalkCanStartAtAStationaryLocation() {
        repeat(30){step(40,point(14,-5,44))}
        repeat(11){i->step(100,point(14,-5,44+i,4))}
        repeat(30){assertEquals(A.LABEL_PERSON,step(40,point(14,-5,54))[14])}
        step(40)
        assertEquals(A.LABEL_PERSON,step(2000,point(15,-5,54))[15])
    }
}
