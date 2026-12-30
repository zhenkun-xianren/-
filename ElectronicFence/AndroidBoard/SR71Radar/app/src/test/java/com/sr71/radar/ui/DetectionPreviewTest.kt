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

    @Test fun outputDescriptionFollowsBothTogglesAndDoesNotForgetOtherChannels() {
        val both = DetectionPreview(setOf(1, 2, 3, 4), detectPerson = true, detectStationary = true)
        val leftOff = both.copy(enabledRadarIds = both.enabledRadarIds - 3)
        assertEquals("左雷达 关，检测人 关，检测静止物品 关", leftOff.describeOutput(3, "左雷达"))
        assertEquals("右雷达 开，检测人 开，检测静止物品 开", leftOff.describeOutput(4, "右雷达"))
        val leftBack = leftOff.copy(enabledRadarIds = leftOff.enabledRadarIds + 3)
        assertEquals("左雷达 开，检测人 开，检测静止物品 开", leftBack.describeOutput(3, "左雷达"))
        assertEquals("前雷达 开，检测人 关，检测静止物品 开",
            both.copy(detectPerson = false).describeOutput(1, "前雷达"))
        assertEquals("后雷达 开，检测人 开，检测静止物品 关",
            both.copy(detectStationary = false).describeOutput(2, "后雷达"))
        assertEquals("未知雷达 关，检测人 关，检测静止物品 关", both.describeOutput(9, "未知雷达"))
    }

    @Test fun leftOffDoesNotAffectOtherDirections() {
        val preview = DetectionPreview(setOf(1, 2, 4), detectPerson = true, detectStationary = true)
        for (id in 1..4) {
            assertEquals(id != 3, preview.personAlarm(id, true))
            assertEquals(id != 3, preview.stationaryAlarm(id, true))
        }
    }
}
