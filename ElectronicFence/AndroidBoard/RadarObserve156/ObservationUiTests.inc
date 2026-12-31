private val view get() = read(a,"observations") as BoardObservation
    private fun advance() = org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(100))
    private fun stopped() {
        repeat(3){ advance();feed(1,20,4) }
        advance()
        feed(1,20,0)
        refresh()
        assertEquals(Sr71Analysis.LABEL_PERSON,radar.labels.getValue(7).first)
        assertEquals(setOf(7),radar.heldIds)
        assertEquals(Sr71Analysis.LABEL_STATIC,
            (read(sensors[0],"cycles") as DistanceCycles).sample!!.frame.labels.getValue(7).first)
    }
    @Test fun projectedPersonRemainsAnObjectForBrakeAndWarning() {
        stopped()
        val buttons=nodes(root).filterIsInstance<ToggleButton>()
        val person=buttons.single { it.text.toString().startsWith("检测人") }
        val item=buttons.single { it.text.toString().startsWith("检测物") }
        checkLevel(3,1)
        item.performClick()
        checkLevel(0,2)
        assertTrue(7 in radar.heldIds)
        save(root,"held")
        person.performClick()
        item.performClick()
        checkLevel(3,1)
        assertTrue(7 in radar.heldIds)
        advance();feed(1,30,0)
        advance();feed(1,35,0)
        checkLevel(2,3)
        assertTrue(7 in radar.heldIds)
        view.hold=0
        checkLevel(2,3)
        assertEquals(Sr71Analysis.LABEL_STATIC,radar.labels.getValue(7).first)
        feed(1,null)
        checkLevel(0,2)
        assertTrue(radar.labels.isEmpty())
    }

    @Test fun noTransferToAnAdjacentRadarOrAcrossOutage() {
        stopped()
        feed(2,20,0)
        val now=android.os.SystemClock.elapsedRealtime()
        val snapshot=view.snapshot(now)
        assertEquals(Sr71Analysis.LABEL_PERSON,snapshot.samples.getValue(1).hits.single().trial(2))
        assertEquals(Sr71Analysis.LABEL_STATIC,snapshot.samples.getValue(2).hits.single().trial(2))
        assertTrue(view.snapshot(now+1200).samples.isEmpty())
        val switches=read(a,"switchButtons") as Map<*,*>
        val front=switches[sensors[0]] as View
        front.performClick()
        refresh()
        assertTrue(radar.heldIds.isEmpty())
        assertFalse(view.snapshot(now).samples.containsKey(1))
        front.performClick()
        advance()
        feed(1,20,0)
        checkLevel(3,1)
        assertEquals(Sr71Analysis.LABEL_STATIC,radar.labels.getValue(7).first)
    }

    @Test fun boardToActualPhoneReaderWhenJoiningLate() {
        stopped()
        feed(2,41,0)
        feed(3,44,12)
        feed(4,null)
        click("debug-open")
        click("debug-mobile")
        val panel=control("debug-panel") as RadarDebugPanel
        val link=read(panel,"link") as RadarDebugLink
        try {
            for (i in 1..200) { if(link.phase==DebugPhase.WAITING) break;Thread.sleep(10) }
            assertEquals(DebugPhase.WAITING,link.phase)
            java.net.Socket(link.address,link.localPort).use { socket ->
                socket.soTimeout=2200
                val input=java.io.DataInputStream(socket.getInputStream())
                val phone=com.sr71.mobile121.FrameReader()
                assertTrue(phone.login(input,socket.getOutputStream(),link.code))
                phone.requestLabels(socket.getOutputStream())
                fun next(hold:Int):com.sr71.mobile121.FrameReader.Frame {
                    repeat(6) {
                        val f=phone.read(input,android.os.SystemClock.elapsedRealtime())
                        if(f.boardHold==hold)return f
                    }
                    error("Missing labelled frame")
                }
                val first=next(2)
                assertFalse(first.demo)
                assertEquals(listOf(1,2,3,4),first.online)
                assertEquals(listOf(1,0,2),first.points.map {it.kind})
                assertEquals(listOf(true,false,false),first.points.map {it.held})
                assertEquals(2.0,first.points.first().y,0.00001)
                assertEquals(0.0,first.points.first().speed,0.00001)
                assertEquals(7,first.points.first().id)
                view.hold=0
                assertEquals(0,next(0).points.first().kind)
                checkLevel(3,1)
                view.hold=3
                assertTrue(next(3).points.first().held)
            }
        } finally { panel.stopSharing() }
    }

    @Test fun comparisonAndReplayCannotChangeLiveOutput() {
        stopped()
        click("debug-open")
        val observe=control("debug-observe")
        val fold=control("debug-menu-fold")
        for ((w,h) in listOf(800 to 600,1024 to 600,1280 to 720,1280 to 800)) {
            layout(root,w,h)
            assertTrue(observe.isShown && fold.isShown)
            assertTrue(observe.right < fold.left && observe.width > 140 && fold.width > 80)
        }
        click("debug-observe")
        val pane=control("debug-review") as com.sr71.observer.ReviewPane
        val monitor=pane.getChildAt(0) as com.sr71.observer.Monitor
        checkLevel(3,1)
        save(root,"comparison")
        assertTrue(pane.isShown)
        fun tap(x:Float,y:Float){
            for(action in listOf(0,1)) {
                val e=android.view.MotionEvent.obtain(0,0,action,x,y,0)
                monitor.onTouchEvent(e)
                e.recycle()
            }
        }
        tap(1150f,367f)
        assertEquals(3,view.hold)
        tap(880f,767f)
        assertTrue(monitor.inReview)
        tap(956f,367f)
        assertEquals(0,monitor.hold)
        assertEquals(3,view.hold)
        pane.back()
        assertFalse(monitor.inReview)
        assertEquals(3,monitor.hold)
        pane.javaClass.getDeclaredMethod("switch",Boolean::class.javaPrimitiveType,Int::class.javaPrimitiveType)
            .apply{isAccessible=true}.invoke(pane,true,1)
        save(root,"demo")
        tap(956f,367f)
        assertEquals(0,monitor.hold)
        assertEquals(3,view.hold)
        val snap=view.snapshot(android.os.SystemClock.elapsedRealtime())
        assertFalse(snap.demo)
        assertEquals(7,snap.samples.getValue(1).hits.single().id)
        checkLevel(3,1)
        pane.back()
        assertFalse(pane.isShown)
        assertTrue(7 in radar.heldIds)
    }
}
