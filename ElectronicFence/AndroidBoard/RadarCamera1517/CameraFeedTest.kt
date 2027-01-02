package com.sr71.radar

import com.sr71.diagnostics.SourceWire
import java.io.*
import org.junit.Assert.*
import org.junit.Test

class CameraFeedTest {
    @Test fun separateSourcesAndConsent() {
        val feed=CameraFeed()
        feed.session(true)
        feed.status(1000,true,3,5,2)
        val latest=feed.snapshot(1020)
        assertEquals(5,latest.radarAlarm)
        assertEquals(2,latest.cameraAlarm)
        assertFalse(latest.allowed)
        assertEquals(-1,latest.front.people)
        feed.allow(true)
        assertTrue(feed.snapshot(1050).allowed)
        feed.allow(false)
        assertFalse(feed.snapshot(1050).allowed)
        assertEquals(0,feed.snapshot(2500).cameraAlarm)
        assertEquals(0,feed.snapshot(2500).radarAlarm)
    }
    @Test fun boundedImagesAndLiveOnly() {
        val x=SourceWire.View(1,200,ByteArray(700){it.toByte()})
        val state=SourceWire.State(true,3,8,1,true,x,SourceWire.View())
        val nonce=ByteArray(16){it.toByte()}
        val pin=java.util.UUID.randomUUID().toString()
        val bytes=ByteArrayOutputStream()
        val data=DataOutputStream(bytes)
        SourceWire(pin,nonce).write(data,state)
        data.writeByte(2)
        val src=DataInputStream(ByteArrayInputStream(bytes.toByteArray()))
        assertEquals(SourceWire.PREFIX,src.readUnsignedByte())
        val received=SourceWire(pin,nonce).read(src)
        assertEquals(8,received.radarAlarm)
        assertArrayEquals(x.image,received.front.image)
        assertEquals(2,src.readUnsignedByte())
        assertTrue(runCatching {state.copy(allowed=false)}.isFailure)
        assertTrue(runCatching {x.copy(image=ByteArray(SourceWire.MAX_IMAGE+1))}.isFailure)
    }
}
