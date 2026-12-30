package com.sr71.radar.ui

/** Read-only UI state. These selections do not write to the alarm or braking outputs. */
internal data class DetectionPreview(
    val enabledRadarIds: Set<Int>,
    val detectPerson: Boolean,
    val detectStationary: Boolean,
) {
    private fun personEnabled(sensorId: Int) = sensorId in enabledRadarIds && detectPerson
    private fun stationaryEnabled(sensorId: Int) = sensorId in enabledRadarIds && detectStationary

    fun personAlarm(sensorId: Int, present: Boolean): Boolean = personEnabled(sensorId) && present

    fun stationaryAlarm(sensorId: Int, present: Boolean): Boolean = stationaryEnabled(sensorId) && present

    /** Announce the effective selection for this radar, independently of the displayed channel. */
    fun describeOutput(sensorId: Int, name: String): String {
        fun state(on: Boolean) = if (on) "开" else "关"
        return "$name ${state(sensorId in enabledRadarIds)}，检测人 ${state(personEnabled(sensorId))}，" +
            "检测静止物品 ${state(stationaryEnabled(sensorId))}"
    }
}
