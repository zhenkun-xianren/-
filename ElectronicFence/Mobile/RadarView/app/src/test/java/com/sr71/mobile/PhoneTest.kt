package com.sr71.mobile

import com.sr71.radar.Sr71Protocol
import org.junit.Test
import org.junit.Assert.*
import java.io.*
import java.net.Socket

class PhoneTest {
    private fun sample(seq: Int, vararg p: String, sensor: Int = 1, demo: Boolean = false): DataInputStream {
        val b = ByteArrayOutputStream()
        DataOutputStream(b).use { o ->
            o.writeByte(if (demo) 1 else 0)
            for (i in 0..7) {
                if (i != sensor) { o.writeByte(0); continue }
                o.writeByte(1); o.writeShort(seq); o.writeByte(p.size)
                p.forEach { hex -> hex.split(" ").forEach { o.writeByte(it.toInt(16)) } }
            }
        }
        return DataInputStream(b.toByteArray().inputStream())
    }

    private val example = "02 9D 34 1D 47 A0 00 80"
    @Test fun documentedCoordinates() {
        val frame = FrameReader().read(sample(14, example), 2000)
        val t = frame.points.single()
        assertEquals(3.0, t.y, 0.001)
        assertEquals(2.9, t.x, 0.001)
        assertEquals(2, t.kind)
        assertFalse(frame.demo)
    }
    @Test fun noTargetsAndNoConnectionAreDifferent() {
        val r=FrameReader()
        r.read(sample(12,example),500)
        val f=r.read(sample(13),600)
        assertEquals(listOf(1),f.online)
        assertTrue(f.points.isEmpty())
        val off=r.read(sample(14,sensor=-1),700)
        assertTrue(off.online.isEmpty())
    }
    @Test fun duplicateCycleExpiresAndCounterWraps() {
        val r=FrameReader()
        r.read(sample(65535,example),100)
        assertTrue(r.read(sample(65535,example),1500).online.isEmpty())
        assertEquals(1,r.read(sample(0,example),1600).points.size)
    }
    @Test fun movingAndStationary() {
        val r=FrameReader()
        assertEquals(1,r.read(sample(1,"01 9D 34 1D 81 20 00 80"),10).points.single().kind)
        assertEquals(0,r.read(sample(2,"01 9D 34 1D 80 20 00 80"),110).points.single().kind)
    }
    @Test fun matchingCountersCannotMixRealAndSimulatedTargets() {
        val r = FrameReader()
        assertEquals(1, r.read(sample(24, example, demo=true), 100).points.size)
        val empty = r.read(sample(24), 200)
        assertFalse(empty.demo)
        assertEquals(listOf(1), empty.online)
        assertTrue(empty.points.isEmpty())
        val live = r.read(sample(25, example), 300)
        assertEquals(1, live.points.size)
        assertTrue(r.read(sample(25, demo=true), 400).points.isEmpty())
    }
    @Test fun malformedPacketRejected() {
        try { FrameReader().read(DataInputStream(byteArrayOf(0, 1, 0).inputStream()),0); fail() }
        catch (_: EOFException) { }
    }
    @Test fun desktopIntegration() {
        val port = System.getenv("RADAR_TEST_PORT")?.toIntOrNull()
        org.junit.Assume.assumeNotNull(port)
        val reader = FrameReader()
        Socket("127.0.0.1",port!!).use {
            it.soTimeout=3000
            val stream=DataInputStream(it.getInputStream())
            assertTrue(reader.login(stream,it.getOutputStream(),"12345678"))
            val f=reader.read(stream,5000)
            assertTrue(f.demo)
            assertEquals(listOf(1,2,3,4),f.online)
            val t=f.points.single{p->p.id==7}
            assertEquals(1,t.kind)
            assertEquals(-1.4,t.x,0.001)
            assertEquals(5.0,t.y,0.001)
            assertTrue(reader.read(stream,5100).points.isEmpty())
            assertTrue(reader.read(stream,5200).online.isEmpty())
        }
    }
}
