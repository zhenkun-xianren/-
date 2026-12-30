package com.sr71.radar.control

import com.sr71.radar.protocol.Sr71Protocol as P

/** Synthetic object cycles for the offline test harness. Never sent to a CAN socket. */
internal object RadarFixture {
    fun header(count: Int, sequence: Int) = ByteArray(8).also {
        it[0] = count.toByte()
        it[1] = (sequence ushr 8).toByte()
        it[2] = sequence.toByte()
    }

    fun point(dm: Int, person: Boolean, lateralDm: Int = 0, id: Int = if (person) 1 else 2) =
        ByteArray(8).also {
            it[0] = id.toByte()
            P.insertSignal(it, 19, 13, 5000L + dm)
            P.insertSignal(it, 24, 11, 1024L + lateralDm)
            P.insertSignal(it, 46, 10, if (person) 508L else 512L)
            P.insertSignal(it, 53, 9, 256L)
            P.insertSignal(it, 48, 3, if (person) 1L else 0L)
            P.insertSignal(it, 56, 8, 128L)
        }

    fun feed(cycles: RadarCycles, sid: Int, now: Long, sequence: Int, vararg targets: ByteArray) {
        cycles.receive(P.msgId(P.MSG_OBJ_STATUS, sid), header(targets.size, sequence), now)
        targets.forEach { cycles.receive(P.msgId(P.MSG_OBJ_GENERAL, sid), it, now) }
    }
}
