package com.sr71.mobile

import java.io.*
import org.junit.Assert.*
import org.junit.Test

class BoardLabelsTest {
    private val reader = FrameReader()
    private fun read(now: Long, hold: Int = 2, tag: Int = 3, mode: Int = 2): FrameReader.Frame {
        val b = ByteArrayOutputStream()
        DataOutputStream(b).use { out ->
            out.writeByte(mode)
            if (mode == 2) out.writeByte(hold)
            for (i in 0..7) {
                if (i != 3) { out.writeByte(0); continue }
                out.writeByte(1)
                out.writeShort(42)
                out.writeByte(1)
                out.write(ByteArray(8))
                if (mode == 2) out.writeByte(tag)
            }
        }
        return reader.read(DataInputStream(b.toByteArray().inputStream()), now)
    }

    @Test fun lateJoinUsesBoardResultAndDurationCanChangeOnSameCycle() {
        val out = ByteArrayOutputStream()
        reader.requestLabels(out)
        assertArrayEquals(byteArrayOf(0x76,0x77), out.toByteArray())
        val f = read(100)
        assertEquals(listOf(3), f.online)
        assertEquals(1, f.points.single().kind)
        assertTrue(f.points.single().held)
        assertTrue(f.asJson().contains("\"boardHold\":2"))
        assertTrue(f.asJson().contains(",1,true]"))
        assertEquals(0, read(300, 0, 0).points.single().kind)
        assertTrue(read(1300).points.isEmpty())
    }

    @Test fun noCachedTagLeaksAcrossModes() {
        assertTrue(read(50).points.single().held)
        for (mode in listOf(0,1)) {
            val frame = read(100, mode = mode)
            assertEquals(mode == 1, frame.demo)
            assertNull(frame.boardHold)
            assertFalse(frame.points.single().held)
            assertFalse(frame.asJson().contains("boardHold"))
        }
        assertEquals(2, read(200, tag = 2).points.single().kind)
    }

    @Test fun positionMotionAndContinuousStopAreDistinct() {
        val motion = read(0,hold=255,tag=4)
        assertTrue(motion.points.single().positionMotion)
        assertFalse(motion.points.single().held)
        assertEquals(1,motion.points.single().kind)
        assertTrue(motion.asJson().contains(",1,false,true]"))
        val stop = read(100,hold=255,tag=3)
        assertTrue(stop.points.single().held)
        assertFalse(stop.points.single().positionMotion)
        assertEquals(255,stop.boardHold)
    }

    @Test fun nearbyReturnIsAnExplicitDisplayOnlyTag() {
        val f=read(0,hold=255,tag=5)
        assertEquals(1,f.points.single().kind)
        assertTrue(f.points.single().returned)
        assertTrue(f.asJson().contains(",1,false,false,true]"))
    }
    @Test(expected = IllegalArgumentException::class) fun invalidTag() { read(0, tag = 6) }
    @Test(expected = IllegalArgumentException::class) fun invalidReturn() { read(0, tag = 5) }
    @Test(expected = IllegalArgumentException::class) fun invalidDuration() { read(0, hold = 4) }
    @Test(expected = IllegalArgumentException::class) fun invalidHold() { read(0, hold = 0) }
}
