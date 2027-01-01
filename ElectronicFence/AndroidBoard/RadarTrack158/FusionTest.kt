package com.sr71.radar

import com.sr71.radar.Sr71Analysis as A
import com.sr71.radar.Sr71Protocol as P
import org.junit.Assert.*
import org.junit.Test
import java.io.*

class FusionTest {
    private val cycles=DistanceCycles()
    private val live=BoardObservation()
    private var clock=2000L
    private var seq=0
    // Synthetic targets only. x/y in decimetres, speeds in quarter m/s.
    private fun point(i:Int,x:Int,y:Int,vy:Int=0,rcs:Int=12,vx:Int=0):ByteArray =
        ByteArray(8).also {
            it[0]=i.toByte()
            P.insertSignal(it,19,13,5000L+y)
            P.insertSignal(it,24,11,1024L+x)
            P.insertSignal(it,46,10,512L+vy)
            P.insertSignal(it,53,9,256L+vx)
            P.insertSignal(it,56,8,128L+2*rcs)
        }

    private fun send(vararg points:ByteArray, dt:Long=100):Map<Int,String> {
        clock+=dt
        val h=ByteArray(8)
        h[0]=points.size.toByte()
        P.insertSignal(h,16,16,(seq++).toLong())
        cycles.start(P.parseObjStatus(h),clock)
        live.accept(4,"OBJ_STATUS",h,cycles.sample)
        for (p in points) {
            val raw=p.copyOf()
            cycles.add(P.parseObjGeneral(p),clock)
            live.accept(4,"OBJ_GENERAL",p,cycles.sample)
            assertArrayEquals(raw,p)
        }
        val frame=cycles.sample!!.frame
        val copy=frame.labels.toMap()
        val display=live.labels(4,frame).mapValues { it.value.first }
        assertEquals(copy,frame.labels)
        assertEquals(points.size,display.size)
        return display
    }

    private fun phoneTags(tracking:Boolean=true):List<Int> {
        val bytes=ByteArrayOutputStream()
        live.write(DataOutputStream(bytes),clock,tracking)
        val input=DataInputStream(ByteArrayInputStream(bytes.toByteArray()))
        assertEquals(2,input.readUnsignedByte())
        input.readUnsignedByte()
        val tags=mutableListOf<Int>()
        repeat(8) {
            if(input.readUnsignedByte()==1) {
                input.readUnsignedShort()
                repeat(input.readUnsignedByte()) {
                    input.readFully(ByteArray(8))
                    tags.add(input.readUnsignedByte())
                }
            }
        }
        assertEquals(-1,input.read())
        return tags
    }

    @Test fun splitReflectionCannotSeedPersonOrReturn() {
        for(i in 0..6) {
            val p=point(31,12-i,43-i/2)
            val labels=if(i<3) send(point(20,12,43),p,dt=80) else send(p,dt=80)
            assertEquals(A.LABEL_STATIC,labels.getValue(31))
        }
        repeat(8) { assertEquals(A.LABEL_STATIC,send(point(31,6,40)).getValue(31)) }
        send()
        assertEquals(A.LABEL_STATIC,send(point(12,6,40),dt=2500).getValue(12))
        assertEquals(listOf(0),phoneTags())
    }

    @Test fun sameRcsDoesNotExcludePersonWalkingPastWall() {
        repeat(6) {
            val state=send(point(20,1,45),point(2,0,48-it,-4))
            assertEquals(A.LABEL_STATIC,state[20])
            assertEquals(A.LABEL_PERSON,state[2])
        }
        repeat(20) {
            val labels=send(point(20,1,45),point(2,0,43))
            assertEquals(A.LABEL_STATIC,labels[20])
            assertEquals(A.LABEL_PERSON,labels[2])
        }
    }

    @Test fun changingRcsWithoutDisplacementDoesNotCreatePeople() {
        repeat(60) {
            assertEquals(A.LABEL_STATIC,send(point(4,5,80,rcs=6+it%15))[4])
        }
    }

    @Test fun isolatedTransverseMovementUsesEchoVariation() {
        for (n in 0..7) {
            val pair=send(point(1,n,40),point(2,n,80,rcs=5+n%4))
            assertEquals(A.LABEL_STATIC,pair[1])
            if(n==7) assertEquals(A.LABEL_PERSON,pair[2])
        }
        for (n in 8..12) send(point(1,n,40))
        assertEquals(A.LABEL_PERSON,send(point(1,13,40))[1])
    }

    @Test fun unchangedReturnCannotRenewItself() {
        repeat(5) { send(point(2,1,32-it,-4)) }
        assertEquals(A.LABEL_PERSON,send(point(3,1,28),dt=4000)[3])
        repeat(12){ send(point(3,1,28)) }
        assertEquals(A.LABEL_STATIC,send(point(4,1,28),dt=4000)[4])
        assertEquals(listOf(0),phoneTags())
    }

    @Test fun lowSpeedRigidGroupLeavesOriginalCandidatesAndUsesVehicleWireTag() {
        repeat(7) { n->
            val view=send(*(1..3).map { point(it,(it-2)*8,38-n,-4,6+it) }.toTypedArray())
            val f=cycles.sample!!.frame
            assertEquals(3,TargetSelection(true,false).candidates(f,true).size)
            assertEquals(0,TargetSelection(false,true).candidates(f,true).size)
            if(n>=3) {
                assertTrue(view.values.all {it==A.LABEL_CAR})
                assertEquals(listOf(2,2,2),phoneTags())
                assertEquals(listOf(2,2,2),phoneTags(false))
            }
        }
        live.hold=0
        assertEquals(listOf(1,1,1),phoneTags())
        live.hold=255
        repeat(4) { assertTrue(send(point(1,-8,32),point(2,0,32),point(3,8,32))
            .values.none{ it==A.LABEL_PERSON }) }
    }

    @Test fun narrowOrDivergingTracksAreNotAVehicle() {
        repeat(7) { n->
            val view=send(point(1,-4,40-n,-4),point(2,0,40-n,-4),point(3,4,40-n,-4),
                point(10,12,40+n,4))
            assertTrue(view.values.all{it==A.LABEL_PERSON})
        }
    }

    @Test fun noisyRcsAndSingleSlowPointCannotProveVehicle() {
        repeat(9) { n->
            val view=send(point(1,-8,60-n,-4),point(2,0,60-n,-4,rcs=4+(n%2)*6),
                point(3,8,60-n,-4),point(4,40,50-n,-4))
            assertTrue(view.values.all {it==A.LABEL_PERSON})
        }
    }

    @Test fun briefLossKeepsOnlySameTrackEchoEvidenceAndDoesNotRenewForever() {
        repeat(5){ send(point(1,0,35-it,-4)) }
        fun returnWithChanges(id:Int,expected:String) {
            assertEquals(expected, send(point(id,0,31),dt=5600)[id])
            send(point(id,1,31))
            send(point(id,2,31))
            assertTrue(send().isEmpty())
            send(point(id,1,31,rcs=14))
            send(point(id,1,31,rcs=14))
            send(point(id,1,31))
        }
        returnWithChanges(3,A.LABEL_PERSON)
        returnWithChanges(5,A.LABEL_PERSON)
        returnWithChanges(7,A.LABEL_PERSON)
        returnWithChanges(8,A.LABEL_STATIC)
    }

    @Test fun stoppedPersonNotRenewedByRcsChangeAlone() {
        repeat(4){send(point(1,0,32-it,-4))}
        assertEquals(A.LABEL_PERSON,send(point(2,0,29),dt=4900)[2])
        repeat(10){send(point(2,0,29,rcs=12+it%3))}
        assertEquals(A.LABEL_STATIC,send(point(3,0,29),dt=3000)[3])
    }
}
