package com.sr71.radar.control

import com.sr71.radar.control.RadarFixture.feed
import com.sr71.radar.control.RadarFixture.header
import com.sr71.radar.control.RadarFixture.point
import com.sr71.radar.protocol.Sr71Protocol as P
import org.junit.Assert.*
import org.junit.Test

class RadarDistancePolicyTest {
    private val cycles = RadarCycles().apply { select(setOf(1, 2, 3, 4)) }
    private fun result(ids: Set<Int> = setOf(1), people: Boolean = true, stationary: Boolean = true,
                       now: Long = 100) =
        RadarDistancePolicy.evaluate(cycles.snapshot(), ids, people, stationary, now)

    @Test fun exactThresholdsAreInclusiveForBothTypesOnEveryChannel() {
        for (sid in 1..4) for (person in listOf(true, false)) {
            cycles.reset()
            val expected = listOf(51 to RadarAlert.CLEAR, 50 to RadarAlert.FIRST, 31 to RadarAlert.FIRST,
                30 to RadarAlert.SECOND, 29 to RadarAlert.SECOND, 0 to RadarAlert.SECOND)
            for ((i, pair) in expected.withIndex()) {
                feed(cycles, sid, 100, i, point(pair.first, person))
                val d = result(setOf(sid), person, !person)
                assertEquals("sid=$sid person=$person dm=${pair.first}", pair.second, d.alert)
                assertEquals(sid, d.direction)
                assertEquals(if (pair.first <= 30) 0 else 24, d.simulatedVolts)
                assertEquals(pair.first <= 50, d.alert!!.alarmRequested)
                assertEquals(pair.first <= 30, d.alert.brakeRequested)
            }
        }
    }

    @Test fun radialDistanceUsesBothAxesBeforeFormatting() {
        assertEquals(RadarAlert.FIRST, RadarAlert.forPoint(3.001, 0.0))
        assertEquals(RadarAlert.CLEAR, RadarAlert.forPoint(5.001, 0.0))
        feed(cycles, 1, 100, 1, point(18, true, -24))
        assertEquals(RadarAlert.SECOND, result().alert)
        feed(cycles, 1, 100, 2, point(30, true, 1))
        assertEquals(RadarAlert.FIRST, result().alert)
        feed(cycles, 1, 100, 3, point(30, true, 40))
        assertEquals(RadarAlert.FIRST, result().alert)
        feed(cycles, 1, 100, 4, point(30, true, 41))
        assertEquals(RadarAlert.CLEAR, result().alert)
    }

    @Test fun nearestEnabledMatchingTargetWinsAcrossChannels() {
        feed(cycles, 1, 100, 1, point(48, true), point(35, false))
        feed(cycles, 3, 100, 1, point(20, false))
        val ids = setOf(1, 3)
        assertEquals(3, result(ids).direction)
        assertEquals(RadarAlert.SECOND, result(ids).alert)
        assertEquals(RadarAlert.FIRST, result(ids, stationary = false).alert)
        assertEquals(4.8, result(ids, stationary = false).closest!!.range, 1e-8)
        assertEquals(3.5, result(people = false).closest!!.range, 1e-8)
        assertEquals(RadarAlert.FIRST, result().alert)
        assertNull(result(ids, false, false).alert)
        assertNull(result(emptySet()).simulatedVolts)
        cycles.select(setOf(1))
        feed(cycles, 3, 100, 2, point(10, true))
        cycles.select(ids)
        assertEquals(setOf(3), result(ids).missing)
        assertEquals(RadarAlert.FIRST, result(ids).alert)
        assertNull(result(ids).simulatedVolts)
    }

    @Test fun silenceDoesNotActLikeAnEmptyCycle() {
        assertNull(result().alert)
        feed(cycles, 1, 100, 1, point(20, true))
        val last = 100 + RadarDistancePolicy.MAX_AGE_MS
        assertEquals(RadarAlert.SECOND, result(now = last - 1).alert)
        assertNull(result(now = last).alert)
        assertNull(result(now = last).simulatedVolts)
        assertNull(result(now = 99).alert)
        feed(cycles, 1, last, 2)
        assertEquals(RadarAlert.CLEAR, result(now = last).alert)
        assertNull(result(now = last).closest)
    }

    @Test fun malformedPartialAndDuplicateCyclesCannotClearOrRefreshAHit() {
        val status = P.msgId(P.MSG_OBJ_STATUS, 1)
        val general = P.msgId(P.MSG_OBJ_GENERAL, 1)
        cycles.receive(general, point(20, true), 1)
        cycles.receive(status, ByteArray(7), 2)
        assertTrue(cycles.snapshot().isEmpty())
        feed(cycles, 1, 20, 65535, point(20, true))
        feed(cycles, 1, 30, 65535)
        feed(cycles, 1, 40, 65534)
        cycles.receive(status, header(2, 0), 50)
        repeat(2) { cycles.receive(general, point(60, true), 55) }
        cycles.receive(general, point(70, false), 551)
        assertEquals(20L, cycles.snapshot()[1]!!.updated)
        assertEquals(RadarAlert.SECOND, result(now = 552).alert)
        feed(cycles, 1, 600, 0)
        assertEquals(RadarAlert.CLEAR, result(now = 600).alert)
    }

    @Test fun missingChannelAndValidHitStayVisibleTogether() {
        feed(cycles, 1, 100, 1, point(30, true))
        val d = result(setOf(1, 2, 3))
        assertEquals(setOf(2, 3), d.missing)
        assertEquals(RadarAlert.SECOND, d.alert)
        assertEquals(0, d.simulatedVolts)
        feed(cycles, 1, 100, 2, point(70, true))
        assertNull(result(setOf(1, 2)).alert)
    }
}
