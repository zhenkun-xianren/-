package com.sr71.camerabench;
import static org.junit.Assert.*;
import static com.sr71.camerabench.Presence.Signal.*;
import java.util.*;
import org.junit.Test;

public class PresenceTest {
    final int[] rgb=new int[768*432];
    Profile p=new Profile("cam","test",768,432,new double[][]{{3,320},{4,270},{5,240}},new double[]{4,384,144,2,624,2});
    Box middle=new Box(340,60,428,270,.87),far=new Box(150,88,215,220,.84);
    Box weak=new Box(340,60,428,270,.50);
    Box clipped=new Box(300,102,450,430,.83);
    @Test public void scopedCalibration(){
        assertTrue(p.fits(768,432));assertFalse(p.fits(1920,1080));
        assertEquals(5,p.depth(240),.001);assertTrue(p.line5(700)>p.line5(384));
        assertThrows(IllegalArgumentException.class,()->new Profile("cam","test",768,432,
                new double[][]{{3,320},{3,270},{5,240}},null));
        assertEquals(UNKNOWN,new Presence(null,5).step(0,rgb,Arrays.asList(middle)).wide);
    }
    @Test public void crossingAndNoCarry(){
        Presence s=new Presence(p,5);
        assertEquals(HIT,s.step(0,rgb,Arrays.asList(far,middle)).wide);
        assertEquals(HIT,s.step(.2,rgb,Arrays.asList(middle,far)).wide);
        assertEquals(MAYBE,s.step(.4,rgb,Arrays.asList(far,clipped)).wide);
        assertEquals(NONE,s.step(.6,rgb,Collections.emptyList()).wide);
        assertEquals(NONE,s.step(.8,rgb,Arrays.asList(far)).wide);
    }
    @Test public void evidenceAndGaps(){
        Presence s=new Presence(p,5);
        assertEquals(HIT,s.step(0,rgb,Arrays.asList(middle)).wide);
        assertEquals(MAYBE,s.step(.2,rgb,Arrays.asList(weak)).wide);
        assertEquals(UNKNOWN,s.step(1.2,rgb,Arrays.asList(weak)).wide);
        assertEquals(UNKNOWN,s.step(.1,rgb,Arrays.asList(weak)).wide);
    }
    @Test public void projectionDoesNotTrigger(){
        Box side=new Box(0,100,98,412,.41);
        Presence.Frame r=new Presence(p,5).step(0,rgb,Arrays.asList(side));
        assertEquals("partial",r.reasons[0]);assertEquals(UNKNOWN,r.wide);assertEquals(0,r.accepted);
    }
    @Test public void inputAndSuppression(){
        Arrays.fill(rgb,0xFF442211);float[] a=new Yolo().input(rgb);
        assertEquals(68f/255,a[0],1e-6);assertEquals(114f/255,a[416*234],1e-6);
        float[] z=new float[84*2];
        for(int j=0;j<2;j++){z[j]=100;z[2+j]=130;z[4+j]=40;z[6+j]=65;z[8+j]=.91f;}
        assertEquals(1,Yolo.decode(z,2).size());
        z[10]=.99f;assertEquals(0,Yolo.decode(z,2).size());
    }
}
