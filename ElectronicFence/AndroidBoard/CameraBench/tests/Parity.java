package com.sr71.camerabench;

import java.io.*;
import java.util.*;

public class Parity {
    static String result(Presence.Frame f){
        StringBuilder s=new StringBuilder(f.wide.name().toLowerCase(Locale.ROOT));
        for(int i=0;i<f.boxes.size();i++){
            Box b=f.boxes.get(i);
            s.append(" ").append(b.x).append(",").append(b.y).append(",").append(b.r)
             .append(",").append(b.b).append(",").append(b.score).append(",")
             .append(f.reasons[i]==null?"-":f.reasons[i]).append(",")
             .append(f.status[i].name().toLowerCase(Locale.ROOT));
        }
        return s.toString();
    }
    public static void main(String[] args)throws Exception{
        DataInputStream in=new DataInputStream(new BufferedInputStream(System.in));
        DataOutputStream out=new DataOutputStream(new BufferedOutputStream(System.out));
        double[][] pts=new double[3][2];
        for(double[] pt:pts){pt[0]=in.readDouble();pt[1]=in.readDouble();}
        double[] line=in.readBoolean()?new double[6]:null;
        if(line!=null)for(int i=0;i<6;i++)line[i]=in.readDouble();
        Profile profile=new Profile("replay","test",768,432,pts,line);
        Yolo yolo=new Yolo();
        byte[] bytes=new byte[768*432*3];
        int[] rgb=new int[768*432];
        int clips=in.readInt();
        for(int i=0;i<clips;i++){
            double fps=in.readDouble();Profile active=in.readBoolean()?profile:null;
            Presence reference=new Presence(active,fps),full=new Presence(active,fps);
            int frames=in.readInt();
            for(int j=0;j<frames;j++){
                double time=in.readDouble();int count=in.readInt();List<Box> boxes=new ArrayList<>();
                for(int k=0;k<count;k++)boxes.add(new Box(in.readInt(),in.readInt(),in.readInt(),in.readInt(),in.readDouble()));
                in.readFully(bytes);
                for(int k=0,q=0;k<rgb.length;k++,q+=3)
                    rgb[k]=((bytes[q+2]&255)<<16)|((bytes[q+1]&255)<<8)|(bytes[q]&255);
                yolo.input(rgb);
                for(int k=0,q=0;k<yolo.small.length;k++,q+=3){
                    int c=yolo.small[k];bytes[q]=(byte)(c>>16);bytes[q+1]=(byte)(c>>8);bytes[q+2]=(byte)c;
                }
                out.write(bytes,0,yolo.small.length*3);out.flush();
                int n=in.readInt();
                float[] z=new float[84*n];
                for(int k=0;k<z.length;k++)z[k]=in.readFloat();
                List<Box> predicted=n==0?new ArrayList<>():Yolo.decode(z,n);
                Presence.Frame actual=full.step(time,rgb,predicted);
                var sample=DistanceReading.measure(active,actual,false,(long)(time*1000));
                out.writeBytes(result(reference.step(time,rgb,boxes))+"|"+result(actual)+"|"+
                    sample.state+" "+sample.dm+" "+(sample.partial?1:0)+"\n");
                out.flush();
            }
        }
    }
}
