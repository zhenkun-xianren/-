package com.sr71.camerabench;

import com.sr71.link.CalState.*;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class CalibratorTest {
    Profile saved;
    Calibrator cal=new Calibrator(p->{saved=p;return true;});
    long now=1000;
    void cmd(Op op,int cm){cal.command(new Command(cal.state().token,op,cm),now,false);}
    static Presence.Frame frame(int x,int y){
        return new Presence.Frame(Collections.singletonList(new Box(x-32,55,x+32,y,.85)),new String[1]);
    }
    void point(int x,int y,int cm){
        cmd(Op.SNAP,cm);
        for(int i=0;i<7;i++){now+=200;cal.frame(frame(x+i%2,y+i%2),now,now+30);}
    }
    void three(){
        cal.reset(768,432,Note.OK);cmd(Op.START,0);
        point(384,320,0);point(384,270,0);point(384,240,0);
        assertEquals(3,cal.state().step);
    }
    @Test public void fiveAndConfirm(){
        three();
        point(624,270,200);point(180,272,170);
        assertEquals(Phase.REVIEW,cal.state().phase);
        assertNull(saved);
        cmd(Op.SAVE,0);assertEquals(Phase.SAVED,cal.state().phase);
        assertEquals(4,saved.depth(270),.01);assertEquals(480,saved.focal,.01);
        assertEquals(1.7,saved.transverse[3],.001);
        assertEquals(2,saved.transverse[5],.001);
    }
    @Test public void rejectAndRetake(){
        three();point(624,270,200);point(604,270,170);
        assertEquals(Note.OTHER,cal.state().note);
        cmd(Op.BACK,0);point(180,270,170);cmd(Op.BACK,0);
        assertEquals(4,cal.state().step);point(180,270,170);
        cmd(Op.CANCEL,0);assertNull(saved);assertEquals(Phase.READY,cal.state().phase);
        cmd(Op.START,0);point(384,429,0);assertEquals(Note.EDGES,cal.state().note);
        now+=200;
        cal.frame(new Presence.Frame(Arrays.asList(new Box(44,5,90,350,.9),new Box(150,60,221,390,.8)),
            new String[2]),now,now);
        assertEquals(Note.ONLYONE,cal.state().note);cal.tick(now+22000);
        assertEquals(Note.TIMEOUT,cal.state().note);assertEquals(0,cal.state().step);
    }
    @Test public void permissionCountdownAndDuplicates(){
        cal.reset(1280,720,Note.OK);
        Command req=new Command(cal.state().token,Op.START,0);
        cal.command(req,now,true);assertEquals(Phase.ASK,cal.state().phase);
        cmd(Op.SNAP,0);assertEquals(Phase.ASK,cal.state().phase);
        cal.approve(cal.state().token,true);
        cal.command(req,now,true);assertEquals(Phase.STEP,cal.state().phase);
        cmd(Op.LATER,0);cal.frame(frame(384,320),now+20,now+30);
        assertEquals(Phase.DELAY,cal.state().phase);now+=10000;
        cal.tick(now);assertEquals(Phase.TAKE,cal.state().phase);
        for(int i=0;i<10;i++)cal.frame(frame(384,320),now,now+100);
        assertEquals(1,cal.state().progress);
        cal.reset(0,0,Note.OK);cmd(Op.START,0);assertEquals(Phase.OFF,cal.state().phase);
    }
    @Test public void failurePreservesReview(){
        cal=new Calibrator(p->false);
        three();point(180,270,170);point(624,270,200);
        cmd(Op.SAVE,0);assertEquals(Phase.REVIEW,cal.state().phase);
        assertEquals(Note.WRITE,cal.state().note);assertEquals(5,cal.state().step);
    }
}
