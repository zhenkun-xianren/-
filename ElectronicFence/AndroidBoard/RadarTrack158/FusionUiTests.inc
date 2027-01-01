    @Test fun rigidGroupUsesPhoneVehicleTagWithoutChangingAlarmInputs() {
        val board=read(a,"observations") as BoardObservation
        val phone=com.sr71.mobile122.FrameReader()
        fun phoneKinds():List<Int>{
            val output=java.io.ByteArrayOutputStream()
            val now=android.os.SystemClock.elapsedRealtime()
            board.write(java.io.DataOutputStream(output),now,true)
            val input=java.io.DataInputStream(java.io.ByteArrayInputStream(output.toByteArray()))
            val data=phone.read(input,now)
            assertEquals(3,data.points.size)
            assertTrue(data.points.none{it.held||it.positionMotion||it.returned})
            return data.points.map{it.kind}
        }
        repeat(6) { n->
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(100))
            val h=ByteArray(8)
            h[0]=3
            Sr71Protocol.insertSignal(h,16,16,(seq++).toLong())
            send(1,Sr71Protocol.MSG_OBJ_STATUS,h)
            for(i in 1..3) {
                val data=ByteArray(8)
                data[0]=i.toByte()
                Sr71Protocol.insertSignal(data,19,13,5027L-n)
                Sr71Protocol.insertSignal(data,24,11,1024L+(i-2)*9)
                Sr71Protocol.insertSignal(data,46,10,508)
                Sr71Protocol.insertSignal(data,53,9,256)
                Sr71Protocol.insertSignal(data,56,8,150)
                send(1,Sr71Protocol.MSG_OBJ_GENERAL,data)
            }
            checkLevel(3,1)
        }
        assertTrue(radar.heldIds.isEmpty())
        assertTrue(radar.labels.size==3 && radar.labels.values.all { it.first==Sr71Analysis.LABEL_CAR })
        assertEquals(listOf(2,2,2),phoneKinds())
        val source=(read(sensors.first(),"cycles") as DistanceCycles).sample!!.frame
        assertTrue(source.labels.values.all{ it.first==Sr71Analysis.LABEL_PERSON })
        nodes(root).filterIsInstance<ToggleButton>().single{it.text.toString().startsWith("检测人")}.performClick()
        checkLevel(0,2)
        assertEquals(listOf(2,2,2),phoneKinds())
        board.hold=0
        checkLevel(0,2)
        assertEquals(listOf(1,1,1),phoneKinds())
    }
}
