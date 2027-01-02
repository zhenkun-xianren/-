package com.sr71.radar

import org.junit.Assert.*
import org.junit.Test

class CameraPersonWarningTest {
    private fun box(category: Int = 0, inside: Boolean = false) =
        AiDet(category,category,"test",0.9f,10f,20f,40f,80f,inside)
    private fun live() = CameraPersonWarning().apply { switches(true,true) }

    @Test fun fullImageEvenWithNoRangeOrPolygon() {
        val camera=live()
        camera.detected(camera.capture(10,0,true),listOf(box(),box(0,true),box(1,true),box(2)))
        assertEquals(2,camera.activeCount(10))
        assertEquals(DistanceLimits.WARNING,CameraPersonWarning.level(2,1))
        assertEquals(0,CameraPersonWarning.objectCount(false,listOf(box(1,true))))
        assertEquals(2,CameraPersonWarning.objectCount(true,listOf(box(0,true),box(1,true),box(2,true),box(1))))
    }

    @Test fun gatesIndependentAndOldRequestsCannotRearm() {
        for (policy in listOf(false to true,true to false,false to false)) {
            val camera=live()
            camera.detected(camera.capture(100,1,true),listOf(box()))
            val old=camera.capture(140,2,true)
            camera.switches(policy.first,policy.second)
            assertEquals(0,camera.activeCount(160))
            assertNull(camera.capture(200,3,true))
            camera.switches(true,true)
            camera.detected(old,listOf(box()))
            assertNull(camera.capture(280,3,true))
            assertEquals(0,camera.activeCount(300))
            camera.detected(camera.capture(400,4,true),listOf(box()))
            assertEquals(1,camera.activeCount(410))
        }
    }

    @Test fun noStaleRenewalAndNoAccumulation() {
        val camera=live()
        val f=camera.capture(0,11,true)
        camera.detected(f,listOf(box()))
        camera.detected(camera.capture(1000,12,true),listOf(box(1,true)))
        assertEquals(1,camera.activeCount(1300))
        camera.detected(camera.capture(2000,13,true),listOf(box(),box()))
        camera.detected(f,listOf(box()))
        assertNull(camera.capture(3000,13,true))
        assertNull(camera.capture(4000,14,false))
        assertNull(camera.capture(4100,null,true))
        assertEquals(2,camera.activeCount(4999))
        assertEquals(0,camera.activeCount(5000))
        camera.detected(camera.capture(6000,15,true),listOf(box()))
        assertEquals(0,camera.activeCount(9001))
        val stale=camera.capture(10000,16,true)
        camera.clear()
        camera.detected(stale,listOf(box()))
        assertEquals(0,camera.activeCount(10100))
    }

    @Test fun cameraNeverAddsBrakingOrSuppressesRadar() {
        val front=live()
        val rear=live()
        front.detected(front.capture(1,1,true),listOf(box()))
        rear.detected(rear.capture(1,1,true),listOf(box(1,true),box(2,true)))
        assertEquals(1,front.activeCount(100))
        assertEquals(0,rear.activeCount(100))
        assertEquals(1,CameraPersonWarning.level(0,2))
        assertEquals(0,CameraPersonWarning.level(0,0))
        for (f in listOf(false,true)) for(r in listOf(false,true)) for (radar in listOf(0,2,3)) {
            val expected=if (radar==3) 3 else if (radar==2 || f || r) 2 else 0
            assertEquals(expected,CameraPersonWarning.flash(radar,f,r))
            assertEquals(expected,maxOf(radar,CameraPersonWarning.level(if(f)1 else 0,0),
                CameraPersonWarning.level(if(r)1 else 0,0)))
        }
    }
}
