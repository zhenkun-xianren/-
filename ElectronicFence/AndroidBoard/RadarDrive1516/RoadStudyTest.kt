package com.sr71.observer

import com.sr71.radar.Sr71Analysis as A
import com.sr71.radar.Sr71Protocol as P
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToLong

class RoadStudyTest {
    private fun step(r:RoadStudy,n:Int,dist:Double,drive:Boolean=true,
                     vy:Double=-0.5,vx:Double=0.0,seq:Int=n,sid:Int=1):String {
        val b=ByteArray(8)
        P.insertSignal(b,19,13,5000+(dist*10).roundToLong())
        P.insertSignal(b,24,11,1024L)
        P.insertSignal(b,46,10,512+(vy*4).roundToLong())
        P.insertSignal(b,53,9,256+(vx*4).roundToLong())
        P.insertSignal(b,48,3,1L)
        val t=P.parseObjGeneral(b)
        val h=Hit(t,b,A.LABEL_PERSON,0.5,null)
        val s=Sample(seq,50L*n,ByteArray(8),listOf(h))
        return r.process(sid,s,drive).hits.single().trial(TRACK_CONTINUOUS)
    }
    @Test fun conflictRequiresSustainedDisagreementAndResets() {
        val r=RoadStudy(false)
        for(n in 0..6) assertEquals(A.LABEL_PERSON,step(r,n,2.0+n*0.04))
        for(n in 7..20)step(r,n,2.0+n*0.04)
        assertEquals(A.LABEL_STATIC,step(r,21,2.84))
        assertEquals(A.LABEL_PERSON,step(r,22,2.88,seq=24))
        assertEquals(A.LABEL_PERSON,step(r,23,2.92,seq=25))
        r.reset(1)
        assertEquals(A.LABEL_PERSON,step(r,24,2.96,seq=26))
    }
    @Test fun guardStrongSpeedAndInactiveVehicle() {
        for(strict in listOf(true,false)){
            val r=RoadStudy(strict)
            for(n in 0..40) assertEquals(A.LABEL_PERSON,step(r,n,2.0+n*0.03,false))
            assertEquals(A.LABEL_PERSON,step(r,41,3.2,vx=0.75))
            assertEquals(A.LABEL_PERSON,step(r,42,3.3,vy=-1.25))
        }
    }
    @Test fun commonVelocityAloneDoesNotDisproveAStationaryPerson() {
        for(strict in listOf(false,true)){
            val r=RoadStudy(strict)
            for(n in 0..20) {
                step(r,n,2.0+n*0.025,vy=0.5,sid=2)
                val result=step(r,n,4.0-n*0.025)
                if(!strict) assertEquals(A.LABEL_PERSON,result)
                // The aggressive counterfactual sacrifices this possible person.
                else if(n>12) assertEquals(A.LABEL_STATIC,result)
            }
        }
    }
    @Test fun consistentIndependentApproachSurvives() {
        val r=RoadStudy(true)
        for(n in 0..22) {
            step(r,n,4.0-n*0.025,vy=-0.5,sid=2)
            val label=step(r,n,4.0-n*0.025)
            if(n>=12)assertEquals(A.LABEL_PERSON,label)
        }
    }
    @Test fun protectContinuousEvidenceButNotRepeatedOrRecycledIds() {
        val r=RoadStudy(true)
        assertEquals(A.LABEL_PERSON,step(r,0,2.0,vy=-1.25))
        for(n in 1..18) assertEquals(A.LABEL_PERSON,step(r,n,2.0+n*0.025))
        assertEquals(A.LABEL_STATIC,step(r,19,2.475))
        assertEquals(A.LABEL_PERSON,step(r,20,2.5,vx=0.25))
        assertEquals(A.LABEL_STATIC,step(r,21,3.8))
        assertEquals(A.LABEL_PERSON,step(r,22,3.8,vx=0.25))
        assertEquals(A.LABEL_STATIC,step(r,23,3.8,seq=24))
    }
}
