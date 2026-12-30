package com.sr71.observer

/* 1.1.1 仅停车观测。保留原行车算法和测试源码，整个区块不参与编译。
import org.junit.Assert.*
import org.junit.Test
import java.io.StringWriter
import kotlin.math.abs

class ForkliftTest {
    private fun runTo(mode:String,n:Int):Shot {
        val e=Engine(mode)
        for(i in 0..n)e.demo(i,100L*i)
        return e.shot(100L*n)
    }
    private fun Shot.target(sensor:Int,id:Int)=samples.getValue(sensor).hits.single{it.id==id}
    @Test fun independentAxes(){
        assertEquals(XY(-1.0,0.0),XY(-1.0,0.0).truck(1))
        assertEquals(XY(-1.0,0.0).norm,XY(1.0,0.0).truck(2).norm,0.0)
        assertEquals(-1.0,XY(0.0,-1.0).truck(3).f,0.001)
        assertEquals(-1.0,XY(0.0,1.0).truck(4).f,0.001)
        assertEquals(-1.0,XY(1.0,0.0).truck(3).r,0.001)
        assertEquals(1.0,XY(1.0,0.0).truck(4).r,0.001)
    }
    @Test fun straightAndReverse(){
        for(mode in listOf("forward","reverse")){
            val shot=runTo(mode,25)
            assertTrue(shot.reference.toString(),shot.reference.active)
            assertEquals(4,shot.reference.sensors)
            assertEquals(12,shot.reference.supporting)
            assertEquals(if(mode=="forward")-0.75 else 0.75,shot.reference.flow!!.f,0.09)
            for(sid in 1..4){
                val x=shot.target(sid,3)
                assertEquals("疑似人",x.base)
                assertEquals(BACKGROUND,x.trial(2))
            }
            val person=shot.target(if(mode=="forward")1 else 2,7)
            assertEquals("固定物",person.base)
            assertEquals("疑似人",person.trial(2))
            assertEquals("疑似人",shot.target(3,9).trial(2))
            assertEquals(1,shot.packet()[0].toInt())
        }
    }
    @Test fun parkedPersonAndTimeout(){
        val stop=runTo("forward",47).target(1,7)
        assertEquals(BACKGROUND,stop.trial(0))
        assertEquals("疑似人",stop.trial(2))
        assertEquals(PAUSED,runTo("forward",59).target(1,7).trial(2))
        assertEquals("疑似人",runTo("forward",74).target(1,7).trial(2))
    }
    @Test fun rotationAndSparseReturnsRejectTranslation() {
        for(mode in listOf("turn","demo")){
            val e=Engine(mode)
            for(i in 0..79){
                e.demo(i,100L*i)
                val shot=e.shot(i*100L)
                assertFalse("unexpected compensation "+i,shot.reference.active)
                if(mode=="demo") assertTrue(shot.samples.values.all { s->s.hits.all{it.prediction==null} })
                if(mode=="turn" && i in 32..79) {
                    assertTrue("turn rate at "+i+": "+shot.reference.reason,shot.reference.turning)
                    assertTrue(shot.samples.values.all { s->s.hits.all{it.trial(2)==UNCERTAIN} })
                }
            }
        }
    }
    private fun feed(e:Engine,f:Shot,ids:List<Int>,now:Long) {
        for(s in ids){
            val input=f.samples.getValue(s)
            e.accept(0x60A+s*16,input.header,now)
            input.hits.forEach { e.accept(0x60B+s*16,it.raw,now) }
        }
    }
    @Test fun referenceRequiresThreeIndependentViewsAndFreshCycles() {
        for(mask in 0..15){
            val ids=(1..4).filter{mask and (1 shl (it-1))!=0}
            val real=Engine("can0")
            val demo=Engine("forward")
            for(n in 0..25){
                val now=n*100L
                demo.demo(n,now)
                feed(real,demo.shot(now),ids,now)
            }
            val shot=real.shot(2500)
            assertFalse(shot.demo)
            assertEquals(ids.size>=3,shot.reference.active)
            assertFalse(real.shot(2701).reference.active)
            assertTrue(real.shot(2701).samples.values.all{r->r.hits.all{it.prediction==null}})
            assertTrue(real.shot(3700).samples.isEmpty())
        }
    }
    @Test fun packetIsUnchangedAndSampleIsImmutable() {
        val e=Engine("forward")
        for(i in 0..28)e.demo(i,100L*i)
        val f=e.shot(2800)
        val plain=f.copy(samples=f.samples.mapValues{(_,s)->s.copy(hits=s.hits.map{it.copy(prediction=null)})})
        assertArrayEquals(f.packet(),plain.packet())
        val before=f.packet()
        repeat(100){e.shot(2810)}
        for(i in 29..79)e.demo(i,100L*i)
        assertArrayEquals(before,f.packet())
        val out=StringWriter()
        Clip(listOf(f),emptyMap(),2).write(out)
        assertTrue(out.toString().contains("背景补偿"))
        assertTrue(out.toString().contains("随背景"))
        assertTrue(out.toString().trim().lines().all{it.split(',').size==28})
    }
    @Test fun noPositiveCreditForStationaryPerson() {
        val f=runTo("forward",22)
        assertEquals(ReviewScore(1,0,0,1,1),score(listOf(f),mapOf(Tag(2200,1,3) to "是人"),2))
    }

    @Test fun outsideSectorMustStopSupportingATurn(){
        val e=Engine("can0")
        val input=Engine("turn")
        for(i in 0..55) {
            val now=i*100L
            input.demo(i,now)
            val f=input.shot(now)
            // The third reference is outside the field of view on three sensors.
            for(s in 1..4){
                val sample=f.samples.getValue(s)
                e.accept(0x60A+s*16,sample.header,now)
                for(hit in sample.hits) {
                    val raw=hit.raw.copyOf()
                    if(i>=45 && s!=4 && hit.id==21){
                        com.sr71.radar.protocol.Sr71Protocol.insertSignal(raw,19,13,5005)
                        com.sr71.radar.protocol.Sr71Protocol.insertSignal(raw,24,11,950)
                    }
                    e.accept(0x60B+s*16,raw,now)
                }
            }
            if(i==40)assertTrue(e.shot(now).reference.turning)
            if(i>=45) {
                assertFalse(e.shot(now).reference.turning)
                assertFalse(e.shot(now).reference.active)
            }
        }
    }
    @Test fun duplicateOrStaleFramesCannotVote(){
        val gen=Engine("forward")
        val e=Engine("can0")
        repeat(18){
            gen.demo(it,it*100L)
            feed(e,gen.shot(it*100L),listOf(1,2,3,4),it*100L)
        }
        val f=gen.shot(1700)
        assertTrue(e.shot(1700).reference.active)
        for (i in 18..36){
            feed(e,f,listOf(1,2,3,4),100L*i)
            if(i>=20) assertFalse(e.shot(i*100L).reference.active)
        }
        assertTrue(e.shot(3600).samples.isEmpty())
    }
    @Test fun conflictingVelocityCannotCreateABackground(){
        val gen=Engine("forward")
        val e=Engine("can0")
        for(n in 0..29){
            val now=n*100L
            gen.demo(n,now)
            for((id,sample) in gen.shot(now).samples){
                e.accept(0x60a+16*id,sample.header,now)
                for(hit in sample.hits){
                    val bytes=hit.raw.copyOf()
                    com.sr71.radar.protocol.Sr71Protocol.insertSignal(bytes,46,10,552)
                    e.accept(0x60b+16*id,bytes,now)
                }
            }
            assertFalse(e.shot(now).reference.active)
        }
    }
}
*/
