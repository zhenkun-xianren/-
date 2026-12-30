package com.sr71.radar.communication

import java.io.*
import org.junit.Assert.*
import org.junit.Test

class MirrorTest {
    private val m = MirrorFrames()
    private fun read(t: Long): List<Int> {
        val buf = ByteArrayOutputStream()
        m.write(DataOutputStream(buf),t)
        return buf.toByteArray().map { it.toInt() and 255 }
    }
    @Test fun onlyCompleteCyclesAndUniqueIds() {
        m.receive(1,true,byteArrayOf(2,0,1,0,0,0,0,0),0)
        repeat(2) { m.receive(1,false,ByteArray(8),10) }
        assertEquals(0,read(20)[2])
        m.receive(1,false,byteArrayOf(1,0,0,0,0,0,0,0),30)
        assertEquals(listOf(0,0,1,0,1,2),read(30).take(6))
        assertEquals(0,read(1500)[2])
    }
    @Test fun zeroClearsEvenWhileHeartbeatsContinue() {
        m.receive(2,true,byteArrayOf(1,0,1,0,0,0,0,0),0)
        m.receive(2,false,ByteArray(8),5)
        assertEquals(1,read(10)[6])
        m.receive(2,true,byteArrayOf(0,0,2,0,0,0,0,0),40)
        assertEquals(listOf(1,0,2,0),read(40).drop(3).take(4))
        assertEquals(List(9){0},read(1500))
    }
    @Test fun delayedPartialCycleDoesNotReturnStaleTargets() {
        m.receive(1,true,byteArrayOf(1,0,1,0,0,0,0,0),20)
        m.receive(1,false,ByteArray(8),700)
        assertEquals(List(9){0},read(710))
    }
    @Test fun repeatedCounterDoesNotReviveAnOfflineRadar() {
        val header = byteArrayOf(0,0,8,0,0,0,0,0)
        m.receive(1,true,header,100)
        m.receive(1,true,header,1600)
        assertEquals(List(9){0},read(1600))
    }
}
