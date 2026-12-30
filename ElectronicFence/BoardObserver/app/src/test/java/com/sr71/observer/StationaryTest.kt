package com.sr71.observer

import com.sr71.radar.protocol.Sr71Protocol as P
import java.io.StringWriter
import org.junit.Assert.*
import org.junit.Test

class StationaryTest {
    @Test fun onlyLiveAndParkedDemoSourcesAreAvailable() {
        listOf("can0","can1","demo").forEach { assertEquals(it,Engine(it).source) }
        listOf("forward","reverse","turn").forEach {
            assertTrue(runCatching { Engine(it) }.exceptionOrNull() is IllegalArgumentException)
        }
    }

    @Test fun correlatedTracksCannotOverridePerSensorLabels() {
        val e=Engine("can0")
        // Even coherent motion on four channels must not enable vehicle compensation.
        for(n in 0..24) {
            val now=n*100L
            for(s in 1..4) {
                val vx=when(s){3->-1;4->1;else->0}
                val vy=when(s){1->-1;2->1;else->0}
                e.accept(0x60A+s*16,byteArrayOf(3,0,n.toByte(),0,0,0,0,0),now)
                for(id in 1..3) {
                    val data=ByteArray(8)
                    data[0]=id.toByte()
                    P.insertSignal(data,19,13,5070L+vy*n)
                    P.insertSignal(data,24,11,1024L+(id-2)*20+vx*n)
                    P.insertSignal(data,46,10,512L+4*vy)
                    P.insertSignal(data,53,9,256L+4*vx)
                    P.insertSignal(data,48,3,1L)
                    e.accept(0x60B+s*16,data,now)
                }
            }
            val f=e.shot(now)
            assertEquals(4,f.samples.size)
            f.samples.values.forEach { sample ->
                assertEquals(3,sample.hits.size)
                sample.hits.forEach { hit ->
                    assertEquals("疑似人",hit.base)
                    assertEquals(hit.base,hit.trial(2))
                }
            }
        }
    }

    @Test fun exportPreservesColumnsWithoutVehicleEstimates() {
        val engine=Engine("demo")
        for(n in 0..50)engine.demo(n,100L*n)
        val out=StringWriter()
        Clip(listOf(engine.shot(5000)),emptyMap(),2).write(out)
        val rows=out.toString().trim().lines().drop(1).map{it.split(',')}
        assertTrue(rows.any{it[26].isNotEmpty()})
        for(row in rows) {
            assertEquals(28,row.size)
            assertEquals("停车模式",row[19])
            for(i in 20..25)assertEquals("",row[i])
            assertEquals("",row[27])
        }
    }
}
