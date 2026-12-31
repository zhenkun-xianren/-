package com.sr71.radar

import org.junit.Assert.*
import org.junit.Test

class TargetSelectionTest {
    private fun target(id: Int, speed: Double, dyn: Int = 0) =
        Sr71Protocol.RadarTarget(id, 3.0, 0.0, speed, 0.0, dyn, 4.0, 3.0, 0.0, speed)

    private val targets = listOf(target(1, 0.8), target(2, 0.0), target(3, 3.5), target(4, 0.0, 3))
    private val frame = RadarFrame(targets, Sr71Analysis.TargetTracker().update(targets))
    private fun ids(selection: TargetSelection, input: RadarFrame = frame, receiving: Boolean = true) =
        selection.candidates(input, receiving).map { it.objId }

    @Test fun bothOnPreservesOriginalTargets() {
        assertSame(targets, TargetSelection().candidates(frame, true))
        assertTrue(ids(TargetSelection(), RadarFrame.EMPTY).isEmpty())
    }

    @Test fun onlyPeopleUsesTheOriginalPersonTag() {
        assertEquals(listOf(1, 4), ids(TargetSelection(objects = false)))
    }

    @Test fun onlyObjectsIncludesBothStaticAndVehicle() {
        assertEquals(listOf(2, 3), ids(TargetSelection(people = false)))
    }

    @Test fun selectionDoesNotMutateRawDisplayOrChangeClassifications() {
        val original = frame.labels.toMap()
        assertTrue(ids(TargetSelection(false, false)).isEmpty())
        assertEquals(listOf(1, 2, 3, 4), frame.targets.map { it.objId })
        assertEquals(original, frame.labels)
    }

    @Test fun disabledAndOfflineChannelsCannotParticipate() {
        for (human in listOf(true, false)) for (obj in listOf(true, false)) {
            assertTrue(ids(TargetSelection(human, obj), receiving = false).isEmpty())
        }
    }

    @Test fun interleavedFramesDoNotReuseThePreviousLabelOrAnotherRadarsLabel() {
        val trackers = List(4) { Sr71Analysis.TargetTracker() }
        for ((i, tracker) in trackers.withIndex()) {
            val slow = listOf(target(9, 0.6))
            val fast = listOf(target(9, 2.5))
            tracker.update(if (i % 2 == 0) slow else fast)
            val next = if (i % 2 == 0) fast else slow
            val fresh = RadarFrame(next, tracker.classifyCurrent(next))
            assertEquals(i % 2 != 0, ids(TargetSelection(objects = false), fresh).isNotEmpty())
            assertEquals(i % 2 == 0, ids(TargetSelection(people = false), fresh).isNotEmpty())
        }
    }

    @Test fun boundarySpeedsKeepTheOriginalRules() {
        val points = listOf(target(1, 0.299), target(2, 0.3), target(3, 1.999), target(4, 2.0))
        val tracker = Sr71Analysis.TargetTracker()
        val result = tracker.update(points)
        assertEquals(result, tracker.classifyCurrent(points))
        assertEquals(listOf(2, 3), ids(TargetSelection(objects = false), RadarFrame(points, result)))
        assertEquals(listOf(1, 4), ids(TargetSelection(people = false), RadarFrame(points, result)))
    }
}
