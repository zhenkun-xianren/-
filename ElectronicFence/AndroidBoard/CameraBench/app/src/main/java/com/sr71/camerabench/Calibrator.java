package com.sr71.camerabench;

import com.sr71.link.CalState;
import com.sr71.link.CalState.*;
import com.sr71.link.DistanceWire;
import java.util.Arrays;

// All mutations occur on the board UI thread. A revision is valid for one command only.
final class Calibrator {
    interface Save { boolean commit(Profile p); }
    private final Save save;
    private final int[] xs=new int[5],ys=new int[5],x=new int[7],y=new int[7];
    private int width,height,step,n,first,second,cm,error;
    private long after,until,last=-1;
    private String token;
    private Note note=Note.OK;
    private Phase phase=Phase.OFF;
    private Profile draft;
    private int progress;
    private volatile CalState status;
    Calibrator(Save save){this.save=save;change(Phase.OFF,Note.OK);}
    CalState state(){return status;}
    private void publish(){
        status=new CalState(token,phase,note,step,progress,first,second,error);
    }
    private void change(Phase target,Note why){
        token=DistanceWire.nonce().substring(0,16);
        phase=target;note=why;progress=0;n=0;last=-1;publish();
    }
    private void clear(){draft=null;step=first=second=error=0;}
    void reset(int w,int h,Note why){
        clear();width=w;height=h;change(w>0&&h>0?Phase.READY:Phase.OFF,why);
    }
    void approve(String revision,boolean yes){
        if(phase!=Phase.ASK||!token.equals(revision))return;
        clear();change(yes?Phase.STEP:Phase.READY,yes?Note.OK:Note.REJECT);
    }
    void command(Command c,long now,boolean phone){
        if(!token.equals(c.token)||phase==Phase.OFF)return;
        if(c.op==Op.START && (phase==Phase.READY||phase==Phase.SAVED)){
            clear();change(phone?Phase.ASK:Phase.STEP,Note.OK);return;
        }
        if(!status.editing())return;
        if(c.op==Op.CANCEL){reset(width,height,Note.OK);return;}
        if(c.op==Op.SAVE && phase==Phase.REVIEW && draft!=null){
            if(save.commit(draft))change(Phase.SAVED,Note.OK);
            else change(Phase.REVIEW,Note.WRITE);
            return;
        }
        if(c.op==Op.BACK){
            if((phase==Phase.STEP||phase==Phase.REVIEW)&&step>0)step--;
            draft=null;error=0;
            if(step<4)first=0;
            second=0;change(Phase.STEP,Note.OK);return;
        }
        if((c.op!=Op.SNAP&&c.op!=Op.LATER)||phase!=Phase.STEP)return;
        if(step>=3&&(c.cm<50||c.cm>300||c.cm%5!=0)){change(Phase.STEP,Note.ADJUST);return;}
        cm=c.cm;after=now+(c.op==Op.LATER?10000:0);until=after+20000;
        change(c.op==Op.LATER?Phase.DELAY:Phase.TAKE,Note.NOFRAME);
        tick(now);
    }
    void tick(long now){
        if(phase!=Phase.DELAY && phase!=Phase.TAKE)return;
        if(now>=until){change(Phase.STEP,Note.TIMEOUT);return;}
        if(phase==Phase.DELAY){
            if(now>=after)change(Phase.TAKE,Note.NOFRAME);
            else {progress=(int)((after-now+999)/1000);publish();}
        }
        if(phase==Phase.TAKE && last>=0 && now-last>=2000)reject(Note.NOFRAME);
    }
    private void reject(Note why){last=-1;progress=n=0;note=why;publish();}
    void frame(Presence.Frame f,long time,long now){
        tick(now);
        if(phase!=Phase.TAKE||time<after||time<=last||time>now)return;
        if(now-time>=2000){reject(Note.NOFRAME);return;}
        int index=-1;
        for(int i=0;i<f.boxes.size();i++){
            if("duplicate".equals(f.reasons[i]))continue;
            if(index>=0){reject(Note.ONLYONE);return;}
            index=i;
        }
        if(index<0){reject(Note.ONLYONE);return;}
        Box b=f.boxes.get(index);
        if(f.reasons[index]!=null||b.score<.60){reject(Note.WEAK);return;}
        if(b.x<=1||b.r>=767||b.y<=1||b.b>=424){reject(Note.EDGES);return;}
        int u=(int)Math.round(b.center()),v=b.b;
        if(step<3 && (Math.abs(u-384)>112 || step>0 && Math.abs(u-xs[0])>50)){reject(Note.POSITION);return;}
        if(step>0&&step<3&&ys[step-1]-v<6){reject(Note.ORDER);return;}
        if(step>=3 && (Math.abs(u-xs[1])<38||Math.abs(v-ys[1])>40)){reject(Note.POSITION);return;}
        if(step==4&&(u-xs[1])*(xs[3]-xs[1])>=0){reject(Note.OTHER);return;}
        if(n>0 && (time-last>=2000||Math.abs(u-x[0])>14||Math.abs(v-y[0])>6)){reject(Note.MOVE);return;}
        x[n]=u;y[n]=v;last=time;progress=++n;note=Note.OK;
        if(n<7){publish();return;}
        Arrays.sort(x);Arrays.sort(y);
        xs[step]=x[3];ys[step]=y[3];
        if(step==3)first=cm;
        if(step==4)second=cm;
        if(step==2){
            try{fit(null);}catch(IllegalArgumentException bad){
                clear();change(Phase.STEP,Note.FIT);return;
            }
        }
        if(step==4){
            boolean left=xs[3]<xs[1];
            double[] transverse={4,xs[1],Math.min(xs[3],xs[4]),(left?first:second)/100.,
                Math.max(xs[3],xs[4]),(left?second:first)/100.};
            try{draft=fit(transverse);}
            catch(IllegalArgumentException bad){
                first=second=0;step=3;change(Phase.STEP,Note.SIDES);return;
            }
        }
        step++;change(step==5?Phase.REVIEW:Phase.STEP,Note.OK);
    }
    private Profile fit(double[] line){
        double[][] points={{3,ys[0]},{4,ys[1]},{5,ys[2]}};
        Profile p=new Profile("rear","field-"+System.currentTimeMillis(),width,height,points,line);
        double residual=0;
        for(int i=0;i<3;i++)residual=Math.max(residual,Math.abs(p.depth(ys[i])-(i+3)));
        Profile.require(residual<=.25);
        error=(int)Math.ceil(residual*100);
        return p;
    }
}
