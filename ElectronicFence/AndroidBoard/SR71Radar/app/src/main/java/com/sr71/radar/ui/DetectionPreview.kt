package com.sr71.radar.ui

/** Only drives the UI preview. No link to device outputs or the live alarm pipeline. */
internal data class DetectionPreview(
    val enabledRadarIds: Set<Int>,
    val detectPerson: Boolean,
    val detectStationary: Boolean,
) {
    fun personAlarm(sensorId: Int, present: Boolean): Boolean =
        sensorId in enabledRadarIds && detectPerson && present

    fun stationaryAlarm(sensorId: Int, present: Boolean): Boolean =
        sensorId in enabledRadarIds && detectStationary && present
}
