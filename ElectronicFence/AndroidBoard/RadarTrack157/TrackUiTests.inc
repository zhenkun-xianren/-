private fun advance(ms:Long=100L) =
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(ms))

    @Test fun oldRectangleEchoHiddenButCustomManualAndDistanceBandsRemain() {
        assertFalse(MainActivity::class.java.declaredMethods.any { it.name=="applyDefaultRegion" })
        val frame=ByteArray(8)
        Sr71Protocol.insertSignal(frame,0,6,5)
        Sr71Protocol.insertSignal(frame,19,13,2505)
        Sr71Protocol.insertSignal(frame,24,11,1033)
        Sr71Protocol.insertSignal(frame,43,13,2530)
        Sr71Protocol.insertSignal(frame,48,11,1013)
        send(1,Sr71Protocol.MSG_REGION_STATE,frame)
        feed(1,22,0)
        checkLevel(3,1)
        assertNotNull(read(sensors[0],"regionState"))
        assertNull(radar.regionState)
        assertEquals(DistanceLimits(),radar.bands)
        put(sensors[0],"manualRegionZero",true)
        refresh()
        assertNotNull(radar.regionState)
        put(sensors[0],"manualRegionZero",false)
        Sr71Protocol.insertSignal(frame,43,13,2535)
        send(1,Sr71Protocol.MSG_REGION_STATE,frame)
        refresh()
        assertEquals(7.0,radar.regionState!!.p2Long,0.01)
    }

    @Test fun originalOutputAndNewPhoneAgreeWithRespectiveSources() {
        val buttons=nodes(root).filterIsInstance<ToggleButton>()
        val item=buttons.single{it.text.toString().startsWith("检测物")}
        item.performClick()
        for(dm in 29 downTo 24) { advance();feed(1,dm,0) }
        checkLevel(0,2)
        assertTrue(7 in radar.motionIds)
        assertEquals("疑似人",radar.labels.getValue(7).first)
        click("debug-open")
        click("debug-mobile")
        val panel=control("debug-panel") as RadarDebugPanel
        val link=read(panel,"link") as RadarDebugLink
        try {
            for(i in 1..200) { if(link.phase==DebugPhase.WAITING)break;Thread.sleep(10) }
            assertEquals(DebugPhase.WAITING,link.phase)
            java.net.Socket(link.address,link.localPort).use { socket ->
                socket.soTimeout=2500
                val input=java.io.DataInputStream(socket.getInputStream())
                val phone=com.sr71.mobile122.FrameReader()
                assertTrue(phone.login(input,socket.getOutputStream(),link.code))
                phone.requestLabels(socket.getOutputStream())
                fun next(match:(com.sr71.mobile122.FrameReader.Frame)->Boolean) {
                    repeat(10) {
                        val frame=phone.read(input,android.os.SystemClock.elapsedRealtime())
                        if(frame.boardHold==255 && match(frame))return
                    }
                    error("Missing phone state")
                }
                next { it.points.singleOrNull()?.positionMotion==true }
                click("debug-back")
                click("debug-menu-fold")
                repeat(110) { advance();feed(1,24,0) }
                checkLevel(0,2)
                next { it.points.singleOrNull()?.held==true }
                assertTrue(7 in radar.heldIds)
                assertTrue(radar.motionIds.isEmpty() && radar.returnedIds.isEmpty())
                save(root,"stop157")
                advance()
                feed(1,null)
                checkLevel(0,2)
                next { it.online==listOf(1) && it.points.isEmpty() }
                assertTrue(radar.targets.isEmpty())
                advance(5900)
                feed(1,25,0)
                checkLevel(0,2)
                next { it.points.singleOrNull()?.returned==true }
                assertEquals(setOf(7),radar.returnedIds)
                save(root,"return157")
                item.performClick()
                checkLevel(3,1)
                assertEquals("固定物",(read(sensors[0],"cycles") as DistanceCycles)
                    .sample!!.frame.labels.getValue(7).first)
                click("debug-open")
                click("debug-observe")
                save(root,"compare157")
            }
        } finally {panel.stopSharing()}
    }
}
