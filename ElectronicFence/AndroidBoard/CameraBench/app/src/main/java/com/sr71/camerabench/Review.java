package com.sr71.camerabench;

import java.util.ArrayDeque;
import java.util.List;

// Port of the person-review-v1 frame checks, using the original RGB image.
final class Review {
    static final class Seen {
        final double time;
        final List<Box> boxes;
        Seen(double t,List<Box> b){time=t;boxes=b;}
    }
    final ArrayDeque<Seen> history=new ArrayDeque<>();
    final double[] patch=new double[24*36],tmp=new double[24*36];
    static int gray(int v){return (9798*((v>>16)&255)+19235*((v>>8)&255)+3735*(v&255)+16384)>>15;}
    static int reflect(int v,int end){return v<0?-v:v>=end?end*2-v-2:v;}
    static final double[] kernel={18./256,63./256,94./256,63./256,18./256};
    double texture(int[] rgb,int x,int y,int r,int b){
        double sx=(r-x)/24.,sy=(b-y)/36.;
        for(int j=0;j<36;j++)for(int i=0;i<24;i++){
            double x0=x+i*sx,x1=Math.min(r,x+(i+1)*sx),y0=y+j*sy,y1=Math.min(b,y+(j+1)*sy),sum=0;
            for(int py=(int)y0;py<y1;py++)for(int px=(int)x0;px<x1;px++)
                sum+=gray(rgb[py*768+px])*(Math.min(px+1,x1)-Math.max(px,x0))*(Math.min(py+1,y1)-Math.max(py,y0));
            patch[j*24+i]=Math.rint(sum/(sx*sy));
        }
        for(int j=0;j<36;j++)for(int i=0;i<24;i++){
            double v=0;
            for(int k=-2;k<=2;k++)v+=kernel[k+2]*patch[j*24+reflect(i+k,24)];
            tmp[j*24+i]=v;
        }
        double diff=0;
        for(int j=0;j<36;j++)for(int i=0;i<24;i++){
            double v=0;
            for(int k=-2;k<=2;k++)v+=kernel[k+2]*tmp[reflect(j+k,36)*24+i];
            diff+=Math.abs(patch[j*24+i]-Math.round(v));
        }
        return diff/patch.length;
    }
    static double bright(int[] rgb,int x,int y,int r,int b,int threshold){
        int count=0;
        for(int j=y;j<b;j++)for(int i=x;i<r;i++)if(gray(rgb[j*768+i])>threshold)count++;
        return (double)count/((r-x)*(b-y));
    }
    static boolean companion(Box a,Box p){
        double dx=Math.abs(a.center()-p.center());
        return p.score>=.50&&p.h()>=1.05*a.h()&&dx>=.5*Math.max(a.w(),p.w())&&dx<=p.h()&&
            Math.abs(a.b-p.b)<=.3*p.h()&&p.y<a.y&&a.iou(p)<=.5;
    }
    String reason(int[] rgb,Box a,List<Box> boxes){
        int w=a.w(),h=a.h();
        if(a.score>=.75||w<12||h<28)return null;
        boolean supported=false,stable=false,overlaps=false,peer=false;
        for(Seen s:history)for(Box p:s.boxes){
            if(a.iou(p)>.5){supported=true;if(p.score>=.55)stable=true;}
            peer|=companion(a,p);
        }
        for(Box p:boxes)if(p!=a){
            peer|=companion(a,p);
            if(p.score>=.7&&p.score>=a.score+.2){
                if(a.score<.55&&!supported&&a.intersection(p)>=.75*w*h&&w<=.6*p.w()&&
                   Math.abs(a.b-p.b)<=.1*p.h()&&a.y>p.y+.1*p.h())return "duplicate";
                overlaps|=a.intersection(p)>.25*w*h;
            }
        }
        boolean side=a.x<=1||a.r>=767;
        boolean partial=side&&!supported&&a.score<.5&&w>=Math.max(.30*h,48)&&h>=144&&boxes.size()==1;
        boolean glare=a.score<.55&&overlaps&&!stable;
        if(!partial&&!glare&&(side||!peer))return null;
        int x=a.x+w/4,y=a.y+(int)(.08*h),r=a.r-w/4,b=a.y+(int)(.53*h);
        double l=0,c=0,white=0,n=(r-x)*(b-y);
        for(int j=y;j<b;j++)for(int i=x;i<r;i++){
            int color=rgb[768*j+i],red=(color>>16)&255,g=(color>>8)&255,blue=color&255,v=gray(color);
            l+=v;c+=Math.max(red,Math.max(g,blue))-Math.min(red,Math.min(g,blue));
            if(v>230)white++;
        }
        l/=n;c/=n;
        double cut=bright(rgb,a.x,a.y,a.r,a.b,235);
        if(glare&&white/n>.45&&cut>.25)return "glare";
        if(partial&&l<90&&c<8&&texture(rgb,x,y,r,b)<4)return "partial";
        if(side||!peer||l>160||bright(rgb,Math.max(0,a.x-w/2),Math.max(0,a.y-h/5),
                  Math.min(768,a.r+w/2),a.y+h/2,220)<.10)return null;
        double texture=texture(rgb,x,y,r,b);
        if(texture<=4.25 && ((a.b<424&&h>=432*.27&&c<10&&cut>.025)||
              (a.b>=424&&a.score<.55&&w>=.65*h&&texture<3&&c<18&&cut>.04)))return "projection";
        return null;
    }
    String[] step(double t,int[] rgb,List<Box> boxes){
        if(boxes.isEmpty()||(!history.isEmpty()&&t<=history.getLast().time))history.clear();
        while(!history.isEmpty()&&t-history.getFirst().time>.32)history.removeFirst();
        String[] reasons=new String[boxes.size()];
        for(int i=0;i<reasons.length;i++)reasons[i]=reason(rgb,boxes.get(i),boxes);
        if(!boxes.isEmpty())history.addLast(new Seen(t,boxes));
        return reasons;
    }
}
