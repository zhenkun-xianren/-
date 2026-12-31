package com.sr71.radar

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.*
import org.junit.Test

class DebugFramesTest {
    private val feed = DebugFrames()
    private fun snapshot(ms:Long) = ByteArrayOutputStream().also { feed.write(DataOutputStream(it),ms) }.toByteArray()
    private fun header(n:Int,seq:Int) = ByteArray(8).also {
        it[0]=n.toByte()
        Sr71Protocol.insertSignal(it,16,16,seq.toLong())
    }
    private fun point(id:Int) = byteArrayOf(id.toByte(),2,3,4,5,6,7,8)
    @Test fun liveModeUsesOnlyBoardChannelsAndValidCycles() {
        for (s in listOf(0,5,6,7)) feed.receive(s,true,header(0,0),0)
        feed.receive(1,true,ByteArray(7),0)
        feed.receive(1,false,point(1),0)
        assertArrayEquals(ByteArray(9),snapshot(0))
        feed.receive(1,true,header(0,0x1234),20)
        assertArrayEquals(byteArrayOf(0,0,1,0x12,0x34,0,0,0,0,0,0,0),snapshot(20))
        feed.reset(1)
        assertArrayEquals(ByteArray(9),snapshot(30))
    }
    @Test fun noPartialOrMixedMeasurementsAndNoMutableBufferReuse() {
        feed.receive(4,true,header(2,10),10)
        feed.receive(4,false,point(1),11)
        feed.receive(4,false,point(1),12)
        assertArrayEquals(ByteArray(9),snapshot(13))
        feed.receive(4,true,header(1,9),14)
        feed.receive(4,false,point(2),15)
        assertArrayEquals(ByteArray(9),snapshot(16))
        feed.receive(4,true,header(1,11),20)
        val buf=point(91)
        feed.receive(4,false,buf,23)
        buf.fill(0)
        assertArrayEquals(point(91),snapshot(24).copyOfRange(9,17))
        feed.receive(4,true,header(0,11),300)
        assertEquals(20,snapshot(1222).size)
        assertArrayEquals(ByteArray(9),snapshot(1223))
    }
    @Test fun timeoutAndSequenceWrap() {
        feed.receive(2,true,header(1,65535),1)
        feed.receive(2,false,point(3),502)
        assertArrayEquals(ByteArray(9),snapshot(502))
        feed.receive(2,true,header(0,0),510)
        assertEquals(12,snapshot(510).size)
        feed.receive(2,true,header(0,65535),520)
        assertEquals(0,snapshot(521)[5].toInt())
    }
}
