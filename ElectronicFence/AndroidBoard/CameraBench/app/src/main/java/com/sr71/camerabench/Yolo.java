package com.sr71.camerabench;

import java.util.ArrayList;
import java.util.List;
import java.util.Arrays;

// 16:9, two linear resizes and top-left letterbox, like the desktop detector.
final class Yolo {
    static final int W=768,H=432,S=416,R=234;
    final int[] mid=new int[640*360],small=new int[S*R];
    final float[] chw=new float[S*S*3];
    private final Resize first=new Resize(W,H,640,360),second=new Resize(640,360,S,R);
    static final class Resize {
        final int sw,w,h;
        final int[] x,y,a,b;
        Resize(int sw,int sh,int w,int h){
            this.sw=sw;this.w=w;this.h=h;
            x=new int[w];y=new int[h];a=new int[w];b=new int[h];
            axis(sw,w,x,a);axis(sh,h,y,b);
        }
        void axis(int s,int d,int[] offsets,int[] weights){
            for(int i=0;i<d;i++){
                float p=(float)((i+.5)*s/d-.5);
                offsets[i]=(int)p;
                weights[i]=(int)Math.rint((p-offsets[i])*2048);
            }
        }
        void apply(int[] src,int[] dst){
            for(int j=0,n=0;j<h;j++)for(int i=0;i<w;i++){
                int k=y[j]*sw+x[i],c=src[k],d=src[k+1],e=src[k+sw],f=src[k+sw+1];
                int u=a[i],v=b[j],rgb=0;
                for(int s=0;s<24;s+=8){
                    int hi=(((c>>s)&255)*(2048-u)+((d>>s)&255)*u)>>4;
                    int lo=(((e>>s)&255)*(2048-u)+((f>>s)&255)*u)>>4;
                    int value=(((hi*(2048-v))>>16)+((lo*v)>>16)+2)>>2;
                    rgb|=value<<s;
                }
                dst[n++]=rgb;
            }
        }
    }
    Yolo(){Arrays.fill(chw,114f/255);}
    float[] input(int[] rgb){
        first.apply(rgb,mid);second.apply(mid,small);
        for(int i=0;i<small.length;i++){
            int c=small[i];
            chw[i]=((c>>16)&255)/255f;
            chw[S*S+i]=((c>>8)&255)/255f;
            chw[2*S*S+i]=(c&255)/255f;
        }
        return chw;
    }
    private static final class Candidate {
        final int label;
        final float score;
        final Box rect,box;
        Candidate(int id,float s,float cx,float cy,float w,float h){
            label=id;score=s;
            float left=Math.max(0,cx-w/2),top=Math.max(0,cy-h/2);
            float right=Math.min(W,cx+w/2),bottom=Math.min(H,cy+h/2);
            rect=new Box((int)left,(int)top,(int)left+(int)(right-left),(int)top+(int)(bottom-top),s);
            box=new Box((int)Math.rint(left),(int)Math.rint(top),(int)Math.rint(right),(int)Math.rint(bottom),Math.rint((double)s*10000)/10000);
        }
    }
    static List<Box> decode(float[] out,int n){
        if(n<=0||out.length!=84*n)throw new IllegalArgumentException("Unexpected YOLO output");
        ArrayList<Candidate> candidates=new ArrayList<>();
        for(int i=0;i<n;i++){
            int id=0;float score=out[4*n+i];
            for(int j=1;j<80;j++)if(out[(4+j)*n+i]>score){score=out[(4+j)*n+i];id=j;}
            if(score>=.35f&&score<=1)candidates.add(new Candidate(id,score,out[i]*W/S,
                    out[i+n]*W/S,out[i+2*n]*W/S,out[i+3*n]*W/S));
        }
        candidates.sort((u,v)->Float.compare(v.score,u.score));
        List<Box> people=new ArrayList<>(),kept=new ArrayList<>();
        for(Candidate c:candidates){
            if(c.rect.w()<=0||c.rect.h()<=0)continue;
            boolean overlap=false;
            for(Box other:kept)if(other.iou(c.rect)>.45){overlap=true;break;}
            if(overlap)continue;
            kept.add(c.rect);
            if(c.label==0)people.add(c.box);
            if(kept.size()==30)break;
        }
        return people;
    }
}
