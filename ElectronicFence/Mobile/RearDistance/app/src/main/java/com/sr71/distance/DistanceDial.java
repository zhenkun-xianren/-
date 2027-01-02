package com.sr71.distance;

import android.content.Context;
import android.graphics.*;
import android.view.View;

// One scale for live and replay. No interpolation or retention of stale readings.
final class DistanceDial extends View {
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface medium=Typeface.create("sans-serif-medium",Typeface.NORMAL);
    private final Typeface number=Typeface.create("sans-serif",Typeface.BOLD);
    private final RectF bounds=new RectF(-157,-157,157,157);
    private Shader glow;
    private int dm;
    private String display="—",unit="";
    private int tint=DistanceActivity.MINT;
    DistanceDial(Context context){
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }
    void set(int decimeters,String text,String suffix,int color){
        if(glow==null || color!=tint || (dm>0)!=(decimeters>0)){
            glow=new RadialGradient(0,-20,151,new int[]{0x00244248,0x08244248,
                (color&0xffffff)|(decimeters>0?0x12000000:0x07000000),0x00000000},
                new float[]{0,.48f,.78f,1},Shader.TileMode.CLAMP);
        }
        dm=decimeters;display=text;unit=suffix;tint=color;
        setContentDescription("最近可测距离 "+display+" "+unit);
        invalidate();
    }
    private void label(Canvas c,String text,float size,int color,float x,float y,Typeface font){
        pen.setStyle(Paint.Style.FILL);pen.setTypeface(font);pen.setColor(color);
        pen.setTextSize(size);pen.setTextAlign(Paint.Align.CENTER);
        c.drawText(text,x,y-(pen.ascent()+pen.descent())*.5f,pen);
    }
    private void arc(Canvas c,RectF r,float degrees,int color,float stroke){
        pen.setStyle(Paint.Style.STROKE);pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setColor(color);pen.setStrokeWidth(stroke);
        c.drawArc(r,145,degrees,false,pen);
    }
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);
        float sz=Math.min(getWidth()/360f,getHeight()/310f);
        c.save();c.translate(getWidth()/2f,getHeight()/2f+21*sz);c.scale(sz,sz);
        pen.setStyle(Paint.Style.FILL);
        pen.setShader(glow);
        c.drawCircle(0,-20,151,pen);pen.setShader(null);
        arc(c,bounds,250,0xff213942,6);
        if(dm>0){
            arc(c,bounds,250*dm/60f,(tint&0xffffff)|0x21000000,15);
            arc(c,bounds,250*dm/60f,tint,6);
        }
        for(int i=0;i<=60;i++){
            double angle=Math.toRadians(145+250*i/60f);
            float x=(float)Math.cos(angle),y=(float)Math.sin(angle);
            boolean major=i%10==0, lit=dm>0&&i<=dm;
            float inner=major?131:i%5==0?135:139;
            pen.setStrokeWidth(major?2:1);pen.setColor(lit?tint:major?0xff849ea8:0xff3c555e);
            c.drawLine(x*inner,y*inner,x*144,y*144,pen);
            if(major)label(c,Integer.toString(i/10),13,lit?tint:0xff8da6af,x*115,y*115,medium);
            if(dm>0&&dm==i){
                pen.setStyle(Paint.Style.FILL);pen.setColor(0xff081319);c.drawCircle(x*157,y*157,10,pen);
                pen.setColor(tint);c.drawCircle(x*157,y*157,7.5f,pen);
                pen.setColor(0xfff7ffff);c.drawCircle(x*157,y*157,3.5f,pen);
            }
        }
        label(c,"最近可测距离",14,0xffabc1c9,0,-62,medium);
        boolean numeric=dm>0;
        float size=numeric?87:display.equals("—")?68:display.length()>4?28:34;
        label(c,display,size,numeric?0xfff1fbff:0xffbad1d9,0,0,number);
        label(c,unit,16,tint,0,61,medium);
        c.restore();
    }
}
