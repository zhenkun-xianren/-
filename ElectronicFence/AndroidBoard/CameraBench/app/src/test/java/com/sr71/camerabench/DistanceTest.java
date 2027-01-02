package com.sr71.camerabench;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;
import com.sr71.link.DistanceWire;
import com.sr71.link.DistanceWire.Sample;

public class DistanceTest {
    final Profile p=new Profile("cam","test",768,432,new double[][]{{3,320},{4,270},{5,240}},
            new double[]{4,384,144,2,624,2});
    final Box center=new Box(340,60,428,270,.87);
    final Box offset=new Box(100,60,188,270,.92);
    final Box crop=new Box(300,102,450,430,.83);
    Sample frame(Profile profile,Box... targets){
        Presence.Frame f=new Presence(profile,5).step(1,new int[768*432],Arrays.asList(targets));
        return DistanceReading.measure(profile,f,true,120);
    }
    @Test public void stableClosest(){
        assertEquals(40,frame(p,center).dm);
        assertEquals(45,frame(p,offset).dm);
        assertEquals(40,frame(p,center,offset).dm);
        assertEquals(40,frame(p,offset,center).dm);
        assertTrue(frame(p,center,crop).partial);
        assertEquals(40,frame(p,center,crop).dm);
        assertEquals("NONE",frame(p).state);
    }
    @Test public void neverGuess(){
        assertEquals("CAL",frame(null,center).state);
        assertEquals("CAL",frame(new Profile("cam","t",768,432,new double[][]{{3,320},{4,270},{5,240}},null),center).state);
        assertEquals("UNCERTAIN",frame(p,crop).state);
        assertEquals("UNCERTAIN",frame(p,new Box(0,50,100,250,.9)).state);
        assertEquals("UNCERTAIN",frame(p,new Box(20,20,160,380,.9),center).state);
        assertEquals("UNCERTAIN",frame(p,new Box(200,20,290,270,.42)).state);
        assertEquals("FAR",frame(p,new Box(340,60,428,200,.9)).state);
        assertEquals(0,frame(p,crop).dm);
    }
    @Test public void noReplayOrOldRange(){
        DistanceWire a=new DistanceWire(DistanceWire.pin()),other=new DistanceWire(DistanceWire.pin());
        String nonce=DistanceWire.nonce();
        Sample m=frame(p,center);
        String req=a.request(nonce),response=a.answer(req,m,400);
        assertNull(other.answer(req,m,600));
        assertNull(a.decode(response,DistanceWire.nonce(),420,450));
        assertNull(a.decode(response.replace(" 40 "," 41 "),nonce,420,450));
        assertEquals(40,a.decode(response,nonce,420,450).dm);
        assertEquals("STALE",a.decode(a.answer(req,m,2300),nonce,2300,2350).state);
        assertNull(a.decode(response,nonce,420,2420));
        assertEquals("STALE",a.decode(response,nonce,400,2200).state);
        assertEquals("WAIT",a.decode(a.answer(req,Sample.empty("IDLE","WAIT",5),4000),nonce,0,4).state);
    }
}
