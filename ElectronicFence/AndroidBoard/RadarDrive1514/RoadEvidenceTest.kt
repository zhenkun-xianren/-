package com.sr71.observer
import com.sr71.radar.*
import org.junit.Assert.*
import org.junit.Test

class RoadEvidenceTest {
    private val only=TargetSelection(true,false)
    private val modes=listOf(TargetSelection(),TargetSelection(false,true),TargetSelection(false,false))
    private class Rig {
        val board=BoardObservation()
        val cycles=Array(5){DistanceCycles()}
        fun submit(sid:Int,n:Int,at:Long,rows:List<ByteArray>):RadarFrame {
            val p=Sr71Protocol
            val hdr=ByteArray(8)
            hdr[0]=rows.size.toByte()
            p.insertSignal(hdr,16,16,n.toLong())
            val c=cycles[sid]
            c.start(p.parseObjStatus(hdr),at)
            board.accept(sid,"OBJ_STATUS",hdr,c.sample)
            for(row in rows) {
                c.add(p.parseObjGeneral(row),at)
                board.accept(sid,"OBJ_GENERAL",row,c.sample)
            }
            return c.sample!!.frame
        }
    }
    @Test fun separateControlsAndIndependentWalk() {
        for(d in DriveExample.values()) {
            val rig=Rig()
            var changed=0
            for(n in 0..40) for(sid in 1..4) {
                val frame=rig.submit(sid,n,n*50L,d.targets(sid,(n-20)*0.05))
                val old=rig.board.labels(sid,frame)
                val new=rig.board.labels(sid,frame,only)
                for(mode in modes) assertEquals(old,rig.board.labels(sid,frame,mode))
                assertEquals(old.keys,new.keys)
                if(old[6]?.first==Sr71Analysis.LABEL_PERSON)
                    assertEquals("walker $d $sid $n",old[6],new[6])
                changed+=new.count { (k,v) -> v!=old[k] }
                assertTrue(DistanceLimits().evaluate(frame,only,true,new).level<=DistanceLimits.WARNING)
                rig.board.hold=0
                assertSame(frame.labels,rig.board.labels(sid,frame,only))
                rig.board.hold=TRACK_CONTINUOUS
            }
            assertTrue("no background matches $d",changed>0)
        }
    }
    @Test fun oneOrTwoMovingViewsDoNotTrigger() {
        val rig=Rig()
        for(n in 0..36) for(sid in 1..4) {
            val frame=rig.submit(sid,n,n*50L,if(sid<3) DriveExample.FORWARD.targets(sid,n*0.05) else emptyList())
            assertEquals(rig.board.labels(sid,frame),rig.board.labels(sid,frame,only))
        }
    }

    @Test fun sparseArcsDoNotNeedThreeLandmarksPerRadar() {
        for(d in listOf(DriveExample.FORWARD,DriveExample.TURN_LEFT,DriveExample.TURN_RIGHT)) {
            val rig=Rig()
            var changed=0
            for(n in 0..48) for(sid in 1..4) {
                val packets=d.targets(sid,(n-24)*0.04).filter {
                    val id=it[0].toInt()
                    id==(if(sid%2==0) 2 else 1) || sid==1 && id==6
                }
                val f=rig.submit(sid,n,100+n*40L,packets)
                val old=rig.board.labels(sid,f)
                rig.board.selection=only
                val updated=rig.board.labels(sid,f)
                assertEquals(old[6],updated[6])
                changed+=updated.count { (id,label) -> label!=old[id] }
                val phone=java.io.ByteArrayOutputStream()
                rig.board.write(java.io.DataOutputStream(phone),100+n*40L,true)
                val input=java.io.DataInputStream(phone.toByteArray().inputStream())
                assertEquals(2,input.readUnsignedByte())
                assertEquals(TRACK_CONTINUOUS,input.readUnsignedByte())
                for(k in 0..7) if(input.readUnsignedByte()!=0) {
                    input.readUnsignedShort()
                    repeat(input.readUnsignedByte()) {
                        val raw=ByteArray(8)
                        input.readFully(raw)
                        val tag=input.readUnsignedByte()
                        if(k==sid) {
                            val id=raw[0].toInt() and 255
                            assertArrayEquals(packets.single { it[0]==raw[0] },raw)
                            assertEquals(updated.getValue(id).first==Sr71Analysis.LABEL_PERSON,
                                tag in listOf(1,3,4,5))
                        }
                    }
                }
                assertEquals(0,input.available())
                rig.board.selection=TargetSelection()
                assertEquals(old,rig.board.labels(sid,f))
            }
            assertTrue("sparse "+d,changed>0)
        }
    }

    @Test fun transverseLegWithZeroDopplerIsNotAnOldAnchor() {
        for(d in listOf(DriveExample.FORWARD, DriveExample.TURN_RIGHT)) {
            val rig=Rig()
            var walking=0
            for(n in 0..72) for(sid in 1..4) {
                val scene=d.targets(sid,(n-36)*0.05,false).toMutableList()
                if(n>=20 && sid==1) scene.add(ByteArray(8).also { row ->
                    row[0]=95
                    Sr71Protocol.insertSignal(row,19,13,5040L)
                    Sr71Protocol.insertSignal(row,24,11,1010L+(n-20)/2)
                    Sr71Protocol.insertSignal(row,46,10,512L)
                    Sr71Protocol.insertSignal(row,53,9,256L)
                    Sr71Protocol.insertSignal(row,56,8,172L)
                })
                val f=rig.submit(sid,n,n*50L,scene)
                val before=rig.board.labels(sid,f)
                val after=rig.board.labels(sid,f,only)
                if(before[95]?.first==Sr71Analysis.LABEL_PERSON) {
                    walking++
                    assertEquals("transverse $d at $n",before[95],after[95])
                }
            }
            assertTrue(walking>15)
        }
    }

    @Test fun resetOrMissingLanesCannotRenewDriving() {
        for(reset in listOf(true,false)) {
            val rig=Rig()
            for(n in 0..26) for(sid in 1..4)
                rig.submit(sid,n,n*40L,DriveExample.FORWARD.targets(sid,n*0.04))
            if(reset) for(sid in 2..4) rig.board.reset(sid)
            for(n in 27..37) {
                val now=n*40L+if(reset)0L else 350L
                val f=rig.submit(1,n,now,DriveExample.FORWARD.targets(1,n*0.04))
                assertEquals(rig.board.labels(1,f),rig.board.labels(1,f,only))
            }
        }
    }
}
