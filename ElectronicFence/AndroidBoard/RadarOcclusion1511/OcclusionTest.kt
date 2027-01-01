package com.sr71.radar

import com.sr71.radar.Sr71Analysis as A
import com.sr71.radar.Sr71Protocol as P
import org.junit.Assert.*
import org.junit.Test

/** Fictional geometry. Each test runs the board's complete-cycle path, including display labels. */
class OcclusionTest {
    private var cycles=DistanceCycles()
    private val review=BoardObservation()
    private val timer=PersonWarningWindow()
    private val limits=DistanceLimits(20,70)
    private val people=TargetSelection(true,false)
    private var now=500L
    private var seq=1
    private var lane=3
    private var request=0

    private fun point(id:Int,x:Int=0,y:Int=55,vx:Int=0,vy:Int=0,rcs:Int=13) = ByteArray(8).also {
        it[0]=id.toByte()
        P.insertSignal(it,19,13,5000L+y)
        P.insertSignal(it,24,11,1024L+x)
        P.insertSignal(it,46,10,512L+vy)
        P.insertSignal(it,53,9,256L+vx)
        P.insertSignal(it,56,8,128L+2*rcs)
    }

    private fun step(vararg points:ByteArray, dt:Long=40):Map<Int,String> {
        now+=dt
        val h=ByteArray(8)
        h[0]=points.size.toByte()
        P.insertSignal(h,16,16,(seq++).toLong())
        cycles.start(P.parseObjStatus(h),now)
        review.accept(lane,"OBJ_STATUS",h,cycles.sample)
        for (p in points) {
            cycles.add(P.parseObjGeneral(p),now)
            review.accept(lane,"OBJ_GENERAL",p,cycles.sample)
        }
        val sample=cycles.sample!!
        val f=sample.frame
        val base=f.labels.toMap()
        val shown=review.labels(lane,f)
        timer.observe(sample,shown,limits,people)
        request=timer.apply(now,true,people,limits.evaluate(f,people,true,shown)).level
        assertEquals(base,f.labels)
        assertEquals(points.size,shown.size)
        return shown.mapValues { it.value.first }
    }

    private fun background(id:Int=11, n:Int=60, rcs:Int=13) {
        repeat(n) { assertEquals(A.LABEL_STATIC,step(point(id,x=it%2,rcs=rcs))[id]) }
    }
    private fun walk(id:Int=44, y:Int=51, rcs:Int=6) {
        for (i in 0..20) {
            val m=step(point(id,-8+i*2/5,y,vx=4,rcs=rcs))
            if(i>=12) assertEquals(A.LABEL_PERSON,m[id])
        }
    }

    @Test fun sameNumberMustNotKeepTheWalkerWhenOldEchoComesBack() {
        background()
        walk(11)
        repeat(200) { assertEquals(A.LABEL_STATIC,step(point(11))[11]) }
        assertEquals(0,request)
    }
    @Test fun knownReflectorCannotInheritAcrossNumberChangeOrAnotherShortHole() {
        background()
        walk()
        repeat(4){assertTrue(step().isEmpty())}
        assertEquals(A.LABEL_STATIC,step(point(78))[78])
        assertTrue(review.returnedIds(lane,cycles.sample!!.frame).isEmpty())
        step()
        assertEquals(A.LABEL_STATIC,step(point(79),dt=1000)[79])
        assertEquals(0,review.snapshot(now).samples[lane]!!.hits.count { it.returned })
    }
    @Test fun sameEchoStrengthIsNotRequiredOfTheWalkerAndDoesNotHideMotion() {
        background(rcs=-8)
        walk(38,rcs=-8)
        assertEquals(A.LABEL_STATIC,step(point(67,rcs=-8))[67])
        for (i in 1..12) {
            assertEquals(A.LABEL_PERSON,step(point(68,x=i/3,vx=4,rcs=-8))[68])
        }
    }
    @Test fun lastWalkingSampleStartsOneFiveSecondWindowAndStaticCannotRenewIt() {
        background()
        walk()
        val end=now
        repeat(124) {
            assertEquals(A.LABEL_STATIC,step(point(33))[33])
            assertEquals(2,request)
        }
        step(point(33))
        assertEquals(5000L,now-end)
        assertEquals(0,request)
    }
    @Test fun stillPersonInFrontOfWallKeepsTheLabel() {
        background()
        walk()
        repeat(300) { assertEquals(A.LABEL_PERSON,step(point(44,y=51,rcs=6))[44]) }
        step()
        assertEquals(A.LABEL_PERSON,step(point(41,y=51,rcs=6),dt=5700)[41])
    }
    @Test fun stopOnAnUnmappedSpotIsNotLearnedAsBackground() {
        walk()
        repeat(400) { assertEquals(A.LABEL_PERSON,step(point(44,y=51,rcs=6))[44]) }
        step()
        assertEquals(A.LABEL_PERSON,step(point(19,y=51,rcs=6),dt=3000)[19])
    }
    @Test fun doNotRejectAStationaryPersonBasedOnPositionAlone() {
        background()
        walk()
        assertEquals(A.LABEL_PERSON,step(point(8,rcs=4))[8])
    }
    @Test fun preserveReturnWhenStationaryEvidenceWasTooShort() {
        background(n=8)
        walk()
        assertEquals(A.LABEL_PERSON,step(point(29))[29])
    }
    @Test fun noTransferOfBackgroundBetweenDirectionsOrAfterReset() {
        background()
        lane=4
        cycles=DistanceCycles()
        walk()
        assertEquals(A.LABEL_PERSON,step(point(29))[29])
        lane=3
        review.reset(3)
        cycles=DistanceCycles()
        walk()
        assertEquals(A.LABEL_PERSON,step(point(29))[29])
    }
    @Test fun preservePersonWhenTheOriginalPointWasBesideRatherThanBehind() {
        background()
        for (i in 0..20) step(point(77,x=-4,y=47+i*2/5,vy=4))
        assertEquals(A.LABEL_PERSON,step(point(31))[31])
    }
    @Test fun refuseStaleBackgroundAfterLongSilence() {
        background()
        step(dt=12000)
        walk()
        assertEquals(A.LABEL_PERSON,step(point(29))[29])
    }
    @Test fun genuineMovementThroughRememberedLocationIsNotMasked() {
        background()
        walk()
        val shown=step(point(61,y=55,vy=4))
        assertEquals(A.LABEL_PERSON,shown[61])
        assertEquals(2,request)
    }
    @Test fun simultaneousReflectorAndRealWalkerRemainSeparate() {
        background()
        for(i in 0..20) {
            val shown=step(point(41,-8+i*2/5,51,vx=4),point(11))
            assertEquals(A.LABEL_PERSON,shown[41])
            assertEquals(A.LABEL_STATIC,shown[11])
        }
        repeat(80) {
            val shown=step(point(41,y=51),point(11))
            assertEquals(A.LABEL_PERSON,shown[41])
            assertEquals(A.LABEL_STATIC,shown[11])
        }
    }
}
