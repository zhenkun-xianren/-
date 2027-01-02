package com.sr71.camerabench;

final class Box {
    final int x,y,r,b;
    final double score;
    Box(int left,int top,int right,int bottom,double confidence){
        x=left; y=top; r=right; b=bottom; score=confidence;
    }
    int w(){return r-x;}
    int h(){return b-y;}
    int area(){return w()*h();}
    int intersection(Box a){
        return Math.max(0,Math.min(r,a.r)-Math.max(x,a.x))*Math.max(0,Math.min(b,a.b)-Math.max(y,a.y));
    }
    double iou(Box a){
        int i=intersection(a);
        return (double)i/Math.max(1,area()+a.area()-i);
    }
    double center(){return (x+r)*.5;}
}
