package com.sr71.radar

/** Alarm candidates only. Original targets and labels stay visible to the operator. */
internal data class TargetSelection(val people: Boolean = true, val objects: Boolean = true) {
    val description: String get() = when {
        people && objects -> "人和物"
        people -> "仅疑似人"
        objects -> "仅物体"
        else -> "雷达联动全关"
    }

    fun candidates(frame: RadarFrame, receiving: Boolean): List<Sr71Protocol.RadarTarget> {
        if (!receiving || (!people && !objects)) return emptyList()
        if (people && objects) return frame.targets
        return frame.targets.filter { target ->
            // The SR71 tracker assigns one label per target before publishing the frame.
            if (frame.labels.getValue(target.objId).first == Sr71Analysis.LABEL_PERSON) people else objects
        }
    }
}

/** A single write publishes positions and classifications from the same radar cycle. */
internal class RadarFrame(
    val targets: List<Sr71Protocol.RadarTarget>,
    val labels: Map<Int, Pair<String, Double>>
) {
    companion object { val EMPTY = RadarFrame(emptyList(), emptyMap()) }
}
