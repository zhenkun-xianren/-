package com.sr71.radar.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PpiProtocolTest {
    private fun hex(text: String): ByteArray = text.split(' ').map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun alarmMaskMatchesPlcMapping() {
        assertEquals(2, PpiProtocol.maskForAlarm(0))
        assertEquals(3, PpiProtocol.maskForAlarm(1))
        assertEquals(1, PpiProtocol.maskForAlarm(2))
        for (wanted in 1..3) for (confirmed in -1..3) for (periodic in listOf(true, false)) {
            val bits = PpiProtocol.bitsForWrite(wanted, confirmed, periodic, true)
            assertTrue(bits.all { it == 0 || it == 1 })
            if (periodic || confirmed < 0) assertEquals(setOf(0, 1), bits.toSet())
            else assertEquals((wanted xor confirmed).countOneBits(), bits.size)
            assertFalse(PpiProtocol.bitsForWrite(wanted, confirmed, periodic, false).contains(1))
        }
        assertEquals(listOf(1, 0), PpiProtocol.bitsForWrite(1, 2, false, true))
    }

    @Test
    fun writeM00MatchesKnownPpiFrames() {
        val on = hex("68 20 20 68 02 00 7C 32 01 00 00 00 00 00 0E 00 05 05 01 12 0A 10 01 00 01 00 00 83 00 00 00 00 03 00 01 01 80 16")
        val off = hex("68 20 20 68 02 00 7C 32 01 00 00 00 00 00 0E 00 05 05 01 12 0A 10 01 00 01 00 00 83 00 00 00 00 03 00 01 00 7F 16")
        assertArrayEquals(on, PpiProtocol.buildWriteBitFrame(2, 0, 0, true))
        assertArrayEquals(off, PpiProtocol.buildWriteBitFrame(2, 0, 0, false))
    }

    @Test
    fun frameEncoderRetainsOriginalBitAddressAndChecksum() {
        for (bit in 0 until 4) {
            for (value in booleanArrayOf(false, true)) {
                val f = PpiProtocol.buildWriteBitFrame(2, 0, bit, value)
                assertEquals(38, f.size)
                assertEquals(bit.toByte(), f[30])
                assertEquals((if (value) 1 else 0).toByte(), f[35])
                assertEquals(PpiProtocol.checksum(f), f[36])
                assertEquals(0x16.toByte(), f[37])
            }
        }
        assertEquals(0x81.toByte(), PpiProtocol.buildWriteBitFrame(2, 0, 1, true)[36])
        assertEquals(0x83.toByte(), PpiProtocol.buildWriteBitFrame(2, 0, 3, true)[36])
    }

    @Test
    fun validatesFinalPlcResponse() {
        val success = hex("68 12 12 68 00 02 08 32 03 00 00 00 00 00 02 00 01 00 00 05 01 FF 47 16")
        val failure = hex("68 0F 0F 68 00 02 08 32 02 00 00 00 00 00 00 00 00 85 00 C3 16")
        assertTrue(PpiProtocol.isWriteSuccess(success))
        assertFalse(PpiProtocol.isWriteSuccess(failure))
        val corrupted = success.copyOf()
        corrupted[21] = 0x00
        assertFalse(PpiProtocol.isWriteSuccess(corrupted))
    }
}
