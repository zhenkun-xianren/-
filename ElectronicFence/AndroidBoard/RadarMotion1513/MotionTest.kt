package com.sr71.observer

import com.sr71.radar.Sr71Protocol as P
import org.junit.Test
import org.junit.Assert.*
import java.io.StringWriter
import kotlin.math.abs

class MotionTest {
    private fun example(d:DriveExample, count:Int=42):List<Shot> {
        val engine=Engine("demo")
        val estimator=MotionEstimator()
        return (0 until count).map { i ->
            val t=100L*i
            d.render(engine,i,t)
            val source=engine.shot(t)
            val labels=source.samples.mapValues { (_,v)->v.hits.map { it.trial(255) } }
            val raw=source.packet()
            val projected=estimator.compare(source)
            assertNull(source.motion)
            assertSame(source.samples,projected.samples)
            assertArrayEquals(raw,projected.packet())
            assertEquals(labels,projected.samples.mapValues { (_,v)->v.hits.map { it.trial(255) } })
            projected
        }
    }
    private fun verify(d:DriveExample) {
        val shots=example(d)
        val settled=shots.drop(10)
        val live=settled.mapNotNull { it.motion?.takeIf { m->m.active } }
        val counts=settled.groupingBy { it.motion?.status }.eachCount()
        println("Scenario "+d+" / "+counts)
        assertTrue(counts.toString(),live.size>=26)
        for(m in live) {
            assertEquals(d.caption,m.status)
            assertEquals(d.yaw,m.yaw!!,0.045)
            assertTrue(m.offsets.size>=3)
            if(d.yaw==0.0) for(b in m.offsets.values) assertEquals(-d.speed,b.f,0.13)
        }
        val people=live.flatMap { m -> m.estimates.values.mapNotNull { it[6] } }
        val fixed=live.flatMap { m -> m.estimates.values.flatMap { it.filterKeys { id -> id!=6 }.values } }
        println("Moving "+people.groupingBy { it.label }.eachCount()+" / static "+fixed.groupingBy { it.label }.eachCount())
        assertTrue(people.size>=75)
        assertTrue(fixed.size>=300)
        assertTrue(people.none { it.label=="随背景" })
        assertTrue(people.count { it.label=="疑似人" }>=people.size*0.80)
        assertTrue(fixed.none { it.label.startsWith("疑似人") })
        assertTrue(fixed.count { it.label=="随背景" }>=fixed.size*0.94)
        val snapshot=live.first()
        assertNotNull(snapshot.offsets[1])
        if(d.yaw!=0.0) assertTrue((snapshot.offsets.getValue(1)-snapshot.offsets.getValue(2)).norm>0.20)
    }
    @Test fun forward()=verify(DriveExample.FORWARD)
    @Test fun reverse()=verify(DriveExample.REVERSE)
    @Test fun left()=verify(DriveExample.TURN_LEFT)
    @Test fun right()=verify(DriveExample.TURN_RIGHT)

    // Feed quantised rows through real header assembly. No calls to control logic.
    private fun tick(e:Engine, m:MotionEstimator, n:Int, lanes:IntRange=1..4,
                     rows:(Int)->List<ByteArray>):Shot {
        val at=n*100L
        for(s in lanes) {
            val items=rows(s)
            val h=ByteArray(8)
            h[0]=items.size.toByte()
            P.insertSignal(h,16,16,n.toLong())
            e.accept(P.msgId(P.MSG_OBJ_STATUS,s),h,at)
            for(p in items)e.accept(P.msgId(P.MSG_OBJ_GENERAL,s),p,at)
        }
        return m.compare(e.shot(at))
    }
    @Test fun twoRadarsCannotActivateEvenIfTheirTracksAgree() {
        val e=Engine("can0")
        val m=MotionEstimator()
        for(n in 0..28) {
            val shot=tick(e,m,n,1..2){DriveExample.FORWARD.targets(it,n*0.1-1.4)}
            assertFalse(shot.motion!!.active)
        }
    }
    @Test fun opposingTurnsAndWrongMountCannotBecomeTranslation() {
        for(wrong in listOf(false,true)) {
            val e=Engine("can0")
            val m=MotionEstimator()
            for(n in 0..24) {
                val shot=tick(e,m,n) { sid ->
                    val t=n*0.1-1.2
                    if(wrong) DriveExample.FORWARD.targets(sid,t,reverseMount=sid==4)
                    else (if(sid<=2) DriveExample.TURN_LEFT else DriveExample.TURN_RIGHT).targets(sid,t)
                }
                assertFalse(shot.motion!!.active)
            }
        }
    }
    @Test fun stationaryAndSparseBackgroundDoNotProduceMotion() {
        for(sparse in listOf(false,true)) {
            val e=Engine("can1")
            val m=MotionEstimator()
            for(n in 0..25) {
                val shot=tick(e,m,n) { sid ->
                    if(sparse) DriveExample.FORWARD.targets(sid,n*0.1).take(2)
                    else DriveExample.FORWARD.targets(sid,0.0).onEach {
                        P.insertSignal(it,46,10,512)
                        P.insertSignal(it,53,9,256)
                        P.insertSignal(it,48,3,0)
                    }
                }
                assertFalse(shot.motion!!.active)
            }
        }
    }
    @Test fun duplicateDisplayCannotRenewEvidenceAndLongPauseResets() {
        val e=Engine("can0")
        val m=MotionEstimator()
        var shot=e.shot(0)
        for(i in 0..15)shot=tick(e,m,i){DriveExample.FORWARD.targets(it,i*0.1-1.0)}
        assertTrue(shot.motion!!.active)
        val old=e.shot(1500)
        assertEquals(shot.motion,m.compare(old.copy(time=1501)).motion)
        assertFalse(m.compare(old.copy(time=1701)).motion!!.active)
        assertFalse(tick(e,m,30){DriveExample.FORWARD.targets(it,2.0)}.motion!!.active)
        assertFalse(m.compare(old.copy(source="demo")).motion!!.active)
    }
    @Test fun staleOrUngroundedLaneHasNoPrediction() {
        val e=Engine("can0")
        val m=MotionEstimator()
        var shot=e.shot(0)
        for(n in 0..24) {
            shot=tick(e,m,n,if(n>12) 1..3 else 1..4){DriveExample.FORWARD.targets(it,n*0.1-1)}
        }
        assertTrue(shot.motion!!.active)
        assertEquals(3,shot.motion!!.offsets.size)
        assertNull(shot.motion!!.result(4,1))
    }
    @Test fun csvContainsEvidenceAndNeverOverwritesTheTrial() {
        val shots=example(DriveExample.TURN_RIGHT)
        val w=StringWriter()
        Clip(shots,emptyMap(),255).write(w)
        val rows=w.toString().lineSequence().drop(1).filter{it.isNotBlank()}.map{it.split(',')}.toList()
        assertTrue(rows.all{it.size==28})
        assertTrue(rows.any{it[19]=="右转" && it[25]=="随背景" && it[13]=="疑似人" &&
            abs(it[27].toDouble()-0.19)<0.045 && it[24].isNotEmpty()})
        assertTrue(rows.any{it[19]=="右转" && it[25]=="疑似人" && it[5]=="6"})
    }
    @Test fun blockedDemoNeverWritesToARealEngine() {
        val e=Engine("can0")
        assertTrue(runCatching { DriveExample.FORWARD.render(e,0,0) }.isFailure)
        assertTrue(e.shot(0).samples.isEmpty())
    }

    @Test fun oneRichDirectionRequiresTwoIndependentChecksForStraightMotion() {
        for(d in DriveExample.values()) {
            val e=Engine("can0")
            val m=MotionEstimator()
            for(n in 0..22) {
                val result=tick(e,m,n) { sid ->
                    val rows=d.targets(sid,n*0.1-1.1)
                    when(sid) { 1->emptyList(); 2->rows; else -> rows.take(1) }
                }.motion!!
                if(d.yaw!=0.0) assertFalse(result.active)
                else if(n>=12) {
                    assertEquals(d.caption,result.status)
                    assertEquals(3,result.offsets.size)
                    for(s in 3..4)assertEquals("随背景",result.result(s,1)?.label)
                    assertEquals("疑似人",result.result(2,6)?.label)
                }
            }
        }
    }
    @Test fun singleEchoMovingTheOtherWayMustVetoSparseTranslation() {
        val e=Engine("can1")
        val m=MotionEstimator()
        for(n in 0..20) {
            val shot=tick(e,m,n) { sid ->
                val rows=DriveExample.FORWARD.targets(sid,n*0.1-1.0)
                when(sid){1->emptyList();2->rows;3->rows.take(1);else->rows.takeLast(1)}
            }
            assertFalse(shot.motion!!.active)
        }
    }

    @Test fun trialWalkTimesOutAfterThreeSecondsInMovingFrame() {
        val e=Engine("can0")
        val m=MotionEstimator()
        val labels=mutableListOf<String?>()
        for(n in 0..54) {
            val frame=tick(e,m,n) { sid ->
                val time=(n-14)*0.1
                DriveExample.FORWARD.targets(sid,time,walk=n<14)
            }
            labels.add(frame.motion!!.result(1,6)?.label)
        }
        assertEquals("疑似人",labels[12])
        val stopped=labels.indexOf("人·停留")
        assertTrue(labels.toString(),stopped in 14..21)
        assertEquals("人·停留",labels[stopped+30])
        assertEquals("随背景",labels[stopped+31])
    }
}
