package com.sr71.camerabench;

import java.util.List;

// Only the wide band of the desktop replay is enabled in this build.
final class Presence {
    enum Signal {
        NONE("未检出"), UNKNOWN("待确认"), MAYBE("疑似有人"), HIT("有人");
        final String text;
        Signal(String text){this.text=text;}
    }
    static final class Frame {
        final List<Box> boxes;
        final String[] reasons;
        final Signal[] status;
        Signal wide=Signal.NONE;
        int accepted;
        Frame(List<Box> b,String[] reasons){
            boxes=b; this.reasons=reasons;status=new Signal[b.size()];
        }
    }
    private final Profile p;
    private final double gap;
    private final Review review=new Review();
    private Frame last;
    private double time;
    private boolean[] priorClip;
    private double[] anchors;
    Presence(Profile profile,double fps){
        p=profile;gap=Math.min(.4,1.6/fps);
    }
    private boolean full(Box b){return b.x>1&&b.r<767&&b.y>1&&b.b<424&&b.b>p.b+1;}
    private Signal measured(Box b){
        double z=p.depth(b.b),r=z*p.scale(b.center());
        if(r<=5.100000001)return Signal.HIT;
        return z<=5.100000001&&r<=5.4?Signal.MAYBE:Signal.NONE;
    }
    static boolean compatible(Box b,Box a,double dt){
        int h=Math.min(a.h(),b.h()),w=Math.min(a.w(),b.w());
        return Math.max(a.h(),b.h())<=1.25*h &&
            Math.abs(a.center()-b.center())<=h*Math.min(.4,2*dt+.05)&&
            Math.min(a.r,b.r)-Math.max(a.x,b.x)>=.25*w&&Math.abs(a.b-b.b)<=.10*h;
    }
    int unique(List<Box> boxes,int i,boolean clipped,double dt){
        Box b=boxes.get(i);
        int found=-1;
        for(int j=0;j<last.boxes.size();j++){
            Box a=last.boxes.get(j);
            if(clipped?compatible(b,a,dt):a.iou(b)>=.60){
                if(found!=-1)return -1;
                found=j;
            }
        }
        if(found<0)return -1;
        Box a=last.boxes.get(found);
        for(int k=0;k<boxes.size();k++)if(k!=i&&
                (clipped?compatible(boxes.get(k),a,dt):boxes.get(k).iou(a)>=.60))return -1;
        return found;
    }
    Frame step(double t,int[] rgb,List<Box> boxes){
        String[] reasons=review.step(t,rgb,boxes);
        Frame row=new Frame(boxes,reasons);
        double dt=t-time;
        boolean recent=last!=null&&dt>0&&dt<=gap;
        boolean[] clips=new boolean[boxes.size()];
        double[] start=new double[boxes.size()];
        java.util.Arrays.fill(start,Double.NaN);
        for(int i=0;i<boxes.size();i++){
            Box b=boxes.get(i);
            Signal v=Signal.UNKNOWN;
            if(reasons[i]==null){
                row.accepted++;
                if(p!=null&&b.score>=.60&&b.y>1){
                    boolean side=b.x<=1||b.r>=767;
                    if(full(b)){
                        v=measured(b);start[i]=t;
                    }else{
                        // Foot clipping is evidence only, never a measured range.
                        double line=p.b+p.a/3.;
                        if(b.b>=424&&b.h()>=432*.60&&b.w()>=64){
                            if(!side&&line>0&&line<424&&b.w()>=96){clips[i]=true;v=Signal.MAYBE;}
                            else if(recent){
                                int j=unique(boxes,i,true,dt);
                                if(j>=0&&priorClip[j])v=Signal.MAYBE;
                            }
                        }
                        if(side&&p.focal>0&&b.w()>=48&&b.h()>=432*.55&&b.b>p.b+1){
                            double d=p.depth(b.b);
                            if(d<=3.100000001&&d*Math.max(p.scale(0),p.scale(768))<=5)v=Signal.MAYBE;
                        }
                    }
                }else if(p!=null&&recent&&b.score>=.45&&b.score<.60&&full(b)&&measured(b).ordinal()>=2){
                    int j=unique(boxes,i,false,dt);
                    if(j>=0&&t-anchors[j]<=.800001&&last.status[j].ordinal()>=2&&
                       Math.abs(last.boxes.get(j).b-b.b)<=8){v=Signal.MAYBE;start[i]=anchors[j];}
                }
            }
            row.status[i]=v;
            if(!"duplicate".equals(reasons[i])&&v.ordinal()>row.wide.ordinal())row.wide=v;
        }
        if(row.accepted==0&&!boxes.isEmpty())row.wide=Signal.UNKNOWN;
        last=row;time=t;anchors=start;priorClip=clips;
        return row;
    }
}
