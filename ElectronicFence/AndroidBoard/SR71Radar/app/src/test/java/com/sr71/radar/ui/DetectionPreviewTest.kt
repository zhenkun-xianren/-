package com.sr71.radar.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class DetectionPreviewTest {
    @Test fun independentOutputsAndCategories() {
        // Four independent output switches, two category switches and two target types.
        for (mask in 0..15) for (categories in 0..3) for (targets in 0..3) {
            val enabled = (1..4).filter { mask and (1 shl (it - 1)) != 0 }.toSet()
            val preview = DetectionPreview(enabled, categories and 1 != 0, categories and 2 != 0)
            for (id in 1..4) {
                val active = mask and (1 shl (id - 1)) != 0
                assertEquals(active && (categories and targets and 1 != 0),
                    preview.personAlarm(id, targets and 1 != 0))
                assertEquals(active && (categories and targets and 2 != 0),
                    preview.stationaryAlarm(id, targets and 2 != 0))
            }
        }
    }

    @Test fun leftOffDoesNotAffectOtherDirections() {
        val preview = DetectionPreview(setOf(1, 2, 4), detectPerson = true, detectStationary = true)
        for (id in 1..4) {
            assertEquals(id != 3, preview.personAlarm(id, true))
            assertEquals(id != 3, preview.stationaryAlarm(id, true))
        }
    }
}
