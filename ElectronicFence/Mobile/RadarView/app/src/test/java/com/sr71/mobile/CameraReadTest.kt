package com.sr71.mobile

import com.sr71.diagnostics.SourceWire
import org.junit.Test
import org.junit.Assert.*
import java.io.*

class CameraReadTest {
    private val nonce=ByteArray(16){(it*5).toByte()}
    private val pin=java.util.UUID.randomUUID().toString()
    private fun stream(body:DataOutputStream.()->Unit) =
        DataInputStream(ByteArrayInputStream(ByteArrayOutputStream().also {
            DataOutputStream(it).apply { write(nonce);writeByte(0x71);body() }
        }.toByteArray()))
    private fun start(src:DataInputStream) = FrameReader().apply {
        assertTrue(login(src,ByteArrayOutputStream(),pin))
    }
    private fun DataOutputStream.labelled() {
        writeByte(2);writeByte(255);write(ByteArray(8))
    }
    @Test fun pairedSnapshotsWithNoRadarAndOldLabelFrame() {
        val src=stream {
            val protocol=SourceWire(pin,nonce)
            val status=SourceWire.State(true,3,2,1,true, SourceWire.View(1,100,byteArrayOf(1,2,3)),SourceWire.View())
            protocol.write(this,status)
            labelled()
            protocol.write(this,status.copy(front=SourceWire.View(0,150)))
            labelled()
            labelled()
        }
        val r=start(src)
        val first=r.read(src,100)
        assertFalse(first.demo)
        assertTrue(first.online.isEmpty())
        assertTrue(first.asJson().contains("[true,3,2,1,true,[1,100,\"AQID\"]"))
        assertEquals(0,r.read(src,200).sources!!.front.image.size)
        assertNull(r.read(src,300).sources)
        assertEquals(0,src.available())
    }
    @Test fun noDiagnosticsForUnauthenticatedOrSimulatedData() {
        val state=SourceWire.State(true,3,0,0,false,SourceWire.View(),SourceWire.View())
        val src=stream { SourceWire(pin,nonce).write(this,state); writeByte(1);write(ByteArray(8)) }
        assertTrue(runCatching {start(src).read(src,0)}.isFailure)
        val bad=stream { writeByte(3);writeInt(Int.MAX_VALUE) }
        assertTrue(runCatching {start(bad).read(bad,0)}.isFailure)
        assertTrue(runCatching { FrameReader().read(DataInputStream(ByteArrayInputStream(byteArrayOf(3))),0) }.isFailure)
    }
}
