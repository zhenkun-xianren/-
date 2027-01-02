package com.sr71.camerabench;

import android.content.Context;
import android.graphics.*;
import android.view.View;

// Hold the exact analyzed frame together with its boxes. Never draw stale
// coordinates over a newer decoded video frame.
final class Preview extends View {
    private final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final RectF size=new RectF(0,0,768,432);
    private final Path guide=new Path();
    private final DashPathEffect dashed=new DashPathEffect(new float[]{9,5},0);
    private Bitmap image;
    private Presence.Frame frame;
    private Profile profile;
    Preview(Context ctx){super(ctx);}
    void show(Bitmap bitmap,Presence.Frame result,Profile p){
        image=bitmap;frame=result;profile=p;invalidate();
    }
    void clear(){show(null,null,null);}
    protected void onDraw(Canvas canvas){
        super.onDraw(canvas);
        if(image==null)return;
        canvas.save();canvas.scale(getWidth()/768f,getHeight()/432f);
        ink.setStyle(Paint.Style.FILL);ink.setColor(Color.WHITE);
        canvas.drawBitmap(image,null,size,ink);
        if(profile!=null){
            guide.rewind();
            for(int x=0;x<=768;x+=8){
                float y=(float)profile.line5(x);
                if(x==0)guide.moveTo(x,y);else guide.lineTo(x,y);
            }
            ink.setStyle(Paint.Style.STROKE);ink.setColor(0xffffcc63);ink.setStrokeWidth(1.8f);
            ink.setPathEffect(dashed);canvas.drawPath(guide,ink);
            ink.setPathEffect(null);
            float y=(float)profile.line5(42);
            if(y>30&&y<432)tag(canvas,10,y-24,"5 m",0xffffcc63);
        }
        for(int i=0;i<frame.boxes.size();i++){
            Box b=frame.boxes.get(i); boolean pending=frame.reasons[i]!=null;
            Presence.Signal flag=frame.status[i];
            int color=pending?0xffb6a6d9:flag==Presence.Signal.HIT?0xffffc04c:
                flag==Presence.Signal.MAYBE?0xffffd98a:0xff62ebcb;
            String word=pending?"待复核":flag==Presence.Signal.HIT?"人 · 5 m 内":
                flag==Presence.Signal.MAYBE?"疑似在范围内":"人";
            ink.setStyle(Paint.Style.STROKE);ink.setStrokeWidth(4);ink.setColor(0xaa0a1620);
            canvas.drawRect(b.x,b.y,b.r,b.b,ink);
            ink.setStrokeWidth(2.5f);ink.setColor(color);
            canvas.drawRect(b.x,b.y,b.r,b.b,ink);
            tag(canvas,b.x,Math.max(1,b.y-24),word,color);
        }
        canvas.restore();
    }
    private void tag(Canvas canvas,float x,float y,String text,int color){
        ink.setStyle(Paint.Style.FILL);ink.setColor(color);ink.setTextSize(14);
        ink.setTypeface(Typeface.DEFAULT_BOLD);
        float width=ink.measureText(text)+15;
        x=Math.min(x,767-width);
        canvas.drawRoundRect(x,y,x+width,y+23,4,4,ink);
        ink.setColor(0xff0a1822);canvas.drawText(text,x+7,y+17,ink);
    }
}
