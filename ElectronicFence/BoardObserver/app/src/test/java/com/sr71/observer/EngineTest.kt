package com.sr71.observer

import com.sr71.radar.protocol.Sr71Protocol as P
import org.junit.Assert.*
import org.junit.Test
import java.io.*

class EngineTest {
    private val e=Engine("can0")
    private fun frame(id:Int=1, seq:Int,now:Long,vararg rows:ByteArray) {
        e.accept(0x60A+id*16,byteArrayOf(rows.size.toByte(),(seq shr 8).toByte(),seq.toByte(),0,0,0,0,0),now)
        rows.forEach { e.accept(0x60B+id*16,it,now) }
    }
    private fun point(speed:Boolean,x:Int=0)=byteArrayOf(1,0x9d.toByte(),0x34, x.toByte(),if(speed) 0x81.toByte() else 0x80.toByte(),0x20,0,0x80.toByte())
    @Test fun knownFrameAndAge() {
        frame(1,65535,10,point(true,29))
        val t=e.shot(10).samples.getValue(1).hits.single()
        assertEquals(3.0,t.target.distLong,0.001)
        assertEquals(2.9,t.target.distLat,0.001)
        assertEquals("疑似人",t.base)
        frame(1,65535,1110)
        assertTrue(e.shot(1209).samples.containsKey(1))
        assertFalse(e.shot(1210).samples.containsKey(1))
        frame(1,0,1211)
        assertTrue(e.shot(1211).samples.getValue(1).hits.isEmpty())
    }
    @Test fun truncatedDuplicateBadAndForeignFrames() {
        val header=byteArrayOf(2,0,1,0,0,0,0,0)
        e.accept(0x61A,header,10)
        repeat(4){e.accept(0x61B,point(true),20)}
        e.accept(0x61B,point(true).also{it[0]=2},511)
        e.accept(0x61A,ByteArray(7),530)
        e.accept(0x65A,ByteArray(8),540)
        e.accept(0x61C,ByteArray(8),550)
        assertTrue(e.shot(600).samples.isEmpty())
    }
    @Test fun personStoppingAndExpiry() {
        repeat(3){frame(1,it,it*100L,point(true))}
        for(n in 3..24) {
            frame(1,n,n*100L,point(false))
            val hit=e.shot(n*100L).samples.getValue(1).hits.single()
            assertEquals("固定物",hit.base)
            assertEquals(hit.base,hit.trial(0))
            assertEquals(if(n<22)"疑似人" else "固定物",hit.trial(2))
        }
    }
    @Test fun noTransferAcrossSensorEmptyGapOrJump() {
        for(s in 1..3) repeat(3){frame(s,it,it*100L,point(true))}
        frame(4,1,300,point(false))
        frame(1,3,300,point(false,21))
        frame(2,3,300)
        frame(2,4,400,point(false))
        frame(3,4,800,point(false))
        assertEquals(4,e.shot(800).samples.size)
        e.shot(800).samples.values.forEach {assertEquals("固定物",it.hits.single().trial(5))}
    }
    @Test fun remoteModeAndBinaryFraming() {
        val gen=Engine("demo")
        repeat(240) {n->
            gen.demo(n,100L*n)
            val snap=gen.shot(100L*n)
            assertEquals(n%120<=90,snap.samples.containsKey(4))
            val input=DataInputStream(snap.packet().inputStream())
            assertEquals(1,input.readUnsignedByte())
            for(s in 0..7){
                val row=snap.samples[s]
                assertEquals(if(row==null)0 else 1,input.readUnsignedByte())
                if(row!=null){
                    val cycle=if(s==4 && n%120>=80) n-n%120+79 else n
                    assertEquals(cycle,input.readUnsignedShort())
                    assertEquals(row.hits.size,input.readUnsignedByte())
                    row.hits.forEach {assertArrayEquals(it.raw,ByteArray(8).also(input::readFully))}
                }
            }
            assertEquals(-1,input.read())
        }
        assertEquals(0,e.shot(1).packet().first().toInt())
    }
    @Test fun labelledExport() {
        frame(2,1,30,point(true))
        val out=StringWriter()
        Clip(listOf(e.shot(30)),mapOf(Tag(30,2,1) to "是人",Tag(30,2,-1) to "有人无点"),2).write(out)
        val records=out.toString().trim().lines()
        assertEquals(6,records.size)
        assertTrue(records.all {it.split(',').size==19})
        assertTrue(out.toString().contains("是人,0100010000000000,019D340081200080"))
        assertTrue(out.toString().contains("有人无点"))
    }

    @Test fun compareOnlyAnnotatedSamplesAndKeepMissingSeparate(){
        val gen=Engine("demo")
        for(i in 0..50)gen.demo(i,i*100L)
        val shot=gen.shot(5000)
        val labels=mapOf(Tag(5000,1,7) to "是人",Tag(5000,1,3) to "不是人",
            Tag(5000,4,-1) to "有人无点")
        assertEquals(ReviewScore(2,1,1,0),score(listOf(shot),labels,2))
        assertEquals(ReviewScore(2,1,1,1),score(listOf(shot),labels,0))
        val nonPerson=mapOf(Tag(5000,1,7) to "不是人")
        assertEquals(ReviewScore(1,0,0,1),score(listOf(shot),nonPerson,2))
    }
}
