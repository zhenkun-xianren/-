package com.sr71.radar

import com.sr71.observer.Engine
import com.sr71.observer.DriveExample
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToInt

class DriveVisionTest {
    // Approximate the low-pass filtering of a downscaled video frame.
    private val world=java.util.Random(52).let { r ->
        val high=IntArray(256*202){r.nextInt(255)}
        IntArray(256*200) { i -> (high[i]+high[i+1]+high[i+256]+high[i+257])/4 }
    }
    private fun scene(z:Double, pan:Int=0)=IntArray(176*104){
        val x=((it%176-88-pan)/z).roundToInt()+128
        val y=((it/176-52)/z).roundToInt()+100
        world[y*256+x]
    }
    private fun zoom(step:Double,rear:Boolean=false,shift:Int=0):Int {
        val vision=DriveVision(rear)
        var status=0
        for (n in 0..4) {
            status=vision.observe(scene(1+step*n,shift*n),1000L*n)
            if(n<2)assertEquals(0,status)
        }
        return status
    }
    @Test fun frontExpansionAndContraction(){
        assertEquals(Travel.FORWARD,zoom(0.05))
        assertEquals(Travel.REVERSE,zoom(-0.04))
    }
    @Test fun rearInvertsSign(){
        assertEquals(Travel.REVERSE,zoom(0.05,true))
        assertEquals(Travel.FORWARD,zoom(-0.04,true))
    }
    @Test fun stillAndPan(){
        assertEquals(Travel.STILL,zoom(0.0))
        assertEquals(Travel.UNKNOWN,zoom(0.0,shift=3))
        assertEquals(Travel.FORWARD,zoom(0.05,shift=2))
    }
    @Test fun coverageTextureAndGap(){
        val v=DriveVision(false)
        for(n in 0..3)assertEquals(0,v.observe(IntArray(176*104){100},1000L*n))
        for(n in 4..7)assertEquals(0,v.observe(scene(1.0).also{a->
            for(i in a.indices)if(i%176<105)a[i]=-1
        },1000L*n))
        for(n in 8..10)v.observe(scene(1.0),1000L*n)
        assertEquals(0,v.observe(scene(1.0),15000))
    }
    @Test fun noConflictGuess(){
        assertEquals(4,Travel.combine(1,2,1))
        assertEquals(4,Travel.combine(0,3,2))
        assertEquals(0,Travel.combine(0,0,0))
        assertEquals(2,Travel.combine(0,2,2))
    }
    @Test fun radarSigns(){
        for(d in DriveExample.values()){
            val r=DriveRadar()
            val e=Engine("demo")
            val result=(0..41).map { n->
                d.render(e,n,n*100L)
                r.observe(e.shot(n*100L))
            }
            val sign=if(d==DriveExample.REVERSE)2 else 1
            assertTrue("$d $result",result.count{it==sign}>=20)
            assertTrue("$d $result",result.all{it==0 || it==sign})
            if(d==DriveExample.TURN_RIGHT)assertEquals(2,r.turn)
            if(d==DriveExample.TURN_LEFT)assertEquals(1,r.turn)
        }
    }
    @Test fun sparseBackgroundRequiresIndependentViewsAndFreshScans(){
        for(d in listOf(DriveExample.FORWARD,DriveExample.REVERSE)) {
            val r=DriveRadar();val one=DriveRadar()
            val engine=Engine("demo")
            val sign=if(d==DriveExample.FORWARD)1 else 2
            var count=0
            for(i in 0..40){
                val now=100L*i
                d.render(engine,i,now)
                val shot=engine.shot(now)
                assertEquals(0,one.observe(shot.copy(samples=shot.samples.filterKeys{it==1})))
                val current=r.observe(shot.copy(samples=shot.samples.filterKeys{it<=2}))
                if(current==sign)count++ else assertEquals(0,current)
            }
            assertTrue(count>20)
            assertEquals(0,r.observe(engine.shot(4000).copy(time=5000)))
        }
    }
    @Test fun oldClientsAndClosedSessions(){
        val feed=CameraFeed()
        feed.session(true)
        assertNull(feed.snapshot(10).drive)
        feed.session(true,true)
        feed.preview(true)
        assertEquals(1,feed.snapshot(20).drive!!.subscribed)
        assertFalse(feed.snapshot(20).allowed)
        feed.session(false)
        assertNull(feed.snapshot(30).drive)
    }
}
