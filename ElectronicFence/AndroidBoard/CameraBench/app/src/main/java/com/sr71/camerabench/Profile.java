package com.sr71.camerabench;

// Same fitted projection as rear-range-v2, without trusting saved coefficients.
final class Profile {
    final String camera,pose;
    final int width,height;
    final double a,b,center,focal;
    final double[][] measured;
    final double[] transverse;
    Profile(String camera,String pose,int width,int height,double[][] points,double[] line){
        require(camera.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}") &&
                pose.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}") && width>0 && height>0 &&
                Math.abs(width/(double)height-16./9)<=.015 && points.length==3);
        this.camera=camera; this.pose=pose; this.width=width; this.height=height;
        double[][] p=points.clone();
        java.util.Arrays.sort(p,(u,v)->Double.compare(u[0],v[0]));
        double mx=0,my=0,s=0,k=0;
        for(int i=0;i<3;i++){
            double d=p[i][0],y=p[i][1];
            require(d>=.5 && d<=20 && y>=1 && y<424 &&
                    (i==0||(d-p[i-1][0]>=.2 && p[i-1][1]-y>=3)));
            mx+=1/d; my+=y;
        }
        measured=new double[][]{p[0].clone(),p[1].clone(),p[2].clone()};
        transverse=line==null?null:line.clone();
        mx/=3;my/=3;
        for(double[] obs:p){
            double dx=1/obs[0]-mx;
            s+=dx*dx; k+=dx*(obs[1]-my);
        }
        a=k/s; b=my-a*mx;
        for(double[] obs:p)require(a>0&&obs[1]>b+1&&Math.abs(a/(obs[1]-b)-obs[0])<=.5);
        if(line!=null){
            require(line.length==6);
            double z=line[0],c=line[1],l=line[2],lo=line[3],r=line[4],ro=line[5];
            require(z>=.5&&z<=20&&l>1&&l<c&&c<r&&r<767&&lo>=.2&&ro>=.2&&lo<=20&&ro<=20);
            double f=z*(c-l)/lo,g=z*(r-c)/ro;
            require(Math.min(f,g)>=50 && Math.max(f,g)<=5000&&Math.max(f,g)<=1.5*Math.min(f,g));
            center=c; focal=z*(r-l)/(lo+ro);
        }else{center=0;focal=0;}
    }
    static void require(boolean ok){if(!ok)throw new IllegalArgumentException("标定数据无效");}
    double scale(double x){return focal==0?1:Math.hypot(1,(x-center)/focal);}
    double depth(int y){return a/(y-b);}
    double line5(double x){return b+a*scale(x)/5;}
    boolean fits(int w,int h){return width==w&&height==h;}
}
