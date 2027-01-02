package com.sr71.link;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import java.util.function.Consumer;
import com.sr71.link.CalState.*;

// Only constructed in Java with session callbacks, never inflated from XML.
@android.annotation.SuppressLint("ViewConstructor")
public final class CalibrationPanel extends ScrollView {
    private static final int INK=0xff0a141d, CARD=0xff132532, SOFT=0xff233e4b, MINT=0xff64edcd,
        WHITE=0xffedf7fa, MUTED=0xffa9beca, AMBER=0xffffcf72;
    private static final int F=-1,W=-2;
    private final LinearLayout body;
    private final boolean phone;
    private final Consumer<Command> dispatch;
    private final Runnable close;
    private CalState shown;
    private int cm=200;
    private TextView offset;
    public CalibrationPanel(Context c,boolean phone,Consumer<Command> send,Runnable close){
        super(c);this.phone=phone;dispatch=send;this.close=close;
        setFillViewport(true);
        setBackground(rect(CARD,16));
        body=new LinearLayout(c);body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18),dp(16),dp(18),dp(12));addView(body,new LayoutParams(F,W));
        offline();
    }
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private GradientDrawable rect(int fill,int r){
        GradientDrawable d=new GradientDrawable();d.setColor(fill);d.setCornerRadius(dp(r));return d;
    }
    private void add(LinearLayout row,View v,int w,int h,int gap,float weight){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(w,h,weight);
        if(row==body)p.topMargin=dp(gap);else p.leftMargin=dp(gap);
        row.addView(v,p);
    }
    private TextView label(String text,int size,int color,boolean bold){
        TextView v=new TextView(getContext());v.setText(text);v.setTextSize(size);
        v.setTextColor(color);v.setLineSpacing(dp(2),1);v.setIncludeFontPadding(false);
        if(bold)v.setTypeface(Typeface.DEFAULT_BOLD);return v;
    }
    private void line(String s,int size,int color,boolean bold){
        add(body,label(s,size,color,bold),F,W,body.getChildCount()==0?0:10,0);
    }
    private TextView action(String name,boolean strong,Runnable r){
        TextView b=label(name,15,strong?INK:WHITE,true);
        b.setGravity(Gravity.CENTER);b.setBackground(rect(strong?MINT:SOFT,10));
        b.setOnClickListener(v->r.run());b.setFocusable(true);return b;
    }
    private void button(String name,boolean strong,Runnable r){
        add(body,action(name,strong,r),F,dp(46),10,0);
    }
    private void send(Op op){
        if(shown!=null)dispatch.accept(new Command(shown.token,op,cm));
    }
    private void confirm(Op op,String title,String text,String ok){
        if(shown==null)return;
        Command cmd=new Command(shown.token,op,cm);
        new AlertDialog.Builder(getContext()).setTitle(title).setMessage(text)
            .setPositiveButton(ok,(d,i)->{if(shown!=null&&cmd.token.equals(shown.token))dispatch.accept(cmd);})
            .setNegativeButton("返回",null).show();
    }
    private void adjust(int delta){
        cm=Math.max(50,Math.min(300,cm+delta));
        offset.setText(String.format(java.util.Locale.ROOT,"%.2f 米",cm/100.));
    }
    private void offsets(){
        line("实际横移距离",13,MUTED,false);
        LinearLayout row=new LinearLayout(getContext());add(body,row,F,dp(46),5,0);
        offset=label("",18,WHITE,true);offset.setGravity(Gravity.CENTER);
        TextView less=action("−",false,()->adjust(-5)),more=action("＋",false,()->adjust(5));
        less.setContentDescription("减少 5 厘米");more.setContentDescription("增加 5 厘米");
        add(row,less,dp(50),F,0,0);add(row,offset,0,F,0,1);add(row,more,dp(50),F,0,0);
        adjust(0);
    }
    private static String help(Note n){
        switch(n){
            case ONLYONE:return "画面中请只保留一名校准人员";
            case EDGES:return "头脚或身体出画，请检查机位";
            case WEAK:return "识别不稳定，请站稳并保持全身可见";
            case MOVE:return "请保持静止，正在重新取样";
            case POSITION:return "请核对站位和地面标记，再采一次";
            case ORDER:return "距离顺序不对，请沿中线往后移动";
            case OTHER:return "请回到 4 米中点，再移到另一侧";
            case SIDES:return "两侧偏移不一致，请重新量取两个侧点";
            case FIT:return "中线三点偏差较大，请重新测量并采集";
            case TIMEOUT:return "本点采集超时，先前各点仍保留";
            case NOFRAME:return "等待新的实时画面";
            case WRITE:return "写入未确认，请重试或检查板端存储";
            case ADJUST:return "横移量需在 0.50 至 3 米之间";
            case REJECT:return "本次请求已取消";
            default:return "";
        }
    }
    private void exit(){button(phone?"返回距离显示":"完成",false,close);}
    public void offline(){
        shown=null;body.removeAllViews();
        line("现场校准",21,WHITE,true);
        line("等待安卓板响应。请确认开启了距离共享，且板端版本为 0.3.0 或以上。",15,MUTED,false);exit();
    }
    public void display(CalState s){
        if(shown!=null&&shown.fields().equals(s.fields()))return;
        if(shown==null||shown.step!=s.step)cm=200;
        boolean changed=shown==null||shown.phase!=s.phase||shown.step!=s.step;
        shown=s;body.removeAllViews();
        if(changed)scrollTo(0,0);
        line("现场校准"+(s.editing()?"    "+Math.min(5,s.step+1)+" / 5":""),19,WHITE,true);
        if(s.phase==Phase.OFF){
            line("请在安卓板连接实时后摄。录像回放不能写入现场标定。",15,MUTED,false);exit();return;
        }
        if(s.phase==Phase.ASK){
            line("等待板端确认",21,MINT,true);
            line("请先在安卓板上同意本次校准。",15,MUTED,false);exit();return;
        }
        if(s.phase==Phase.READY||s.phase==Phase.SAVED){
            if(s.phase==Phase.SAVED||s.note==Note.OLD||s.note==Note.RESTORED){
                line(s.phase==Phase.SAVED?"已保存到安卓板":s.note==Note.RESTORED?"已恢复上一份":"已加载本机标定",20,MINT,true);
                line("断电后保留。同一后摄、同一分辨率会自动加载。镜头调整后请重新校准。",14,MUTED,false);
            }
            if(s.note==Note.REJECT)line(help(s.note),14,AMBER,false);
            line("固定镜头后，在平地从镜头正下方量出正后方 3、4、5 米三个点，再从 4 米点向两侧量出各自偏移。",15,WHITE,false);
            line("车辆停机并独立驻车后再操作。画面中只留一人，保持全身和双脚可见。",14,AMBER,false);
            button(phone?"请求校准":"开始校准",true,()->send(Op.START));exit();return;
        }
        LinearLayout steps=new LinearLayout(getContext());add(body,steps,F,dp(6),14,0);
        for(int i=0;i<5;i++){
            View mark=new View(getContext());mark.setBackground(rect(i<s.step?MINT:i==s.step?AMBER:SOFT,3));
            add(steps,mark,0,F,i==0?0:5,1);
        }
        if(s.phase==Phase.REVIEW){
            line("五点已采集",22,MINT,true);
            line("正中    3 米  /  4 米  /  5 米",15,WHITE,true);
            line("第一侧    "+s.first+" 厘米\n另一侧    "+s.second+" 厘米",15,WHITE,false);
            line("中线拟合最大偏差约 "+s.error+" 厘米。实际误差还需换位置复测。",14,MUTED,false);
            if(s.note==Note.WRITE)line(help(s.note),14,AMBER,false);
            button("保存并应用",true,()->confirm(Op.SAVE,"保存到安卓板？","将替换本机位标定，保留上一份。保存后请在其他已知位置复测。","确认保存"));
            button("重采上一点",false,()->send(Op.BACK));
        }else{
            line(s.step<3?"正中 · "+(s.step+3)+" 米":s.step==3?"4 米线 · 第一侧":"4 米线 · 另一侧",22,MINT,true);
            line(s.step<3?"从后摄正下方沿正后方中线量到脚下，站稳后采集。":
                s.step==3?"从 4 米正中点横移到任意一侧。按实际横移量设置。":"回到 4 米正中点，向相反一侧横移。按该侧实际距离设置。",15,WHITE,false);
            if(s.phase==Phase.STEP&&s.step>=3)offsets();
            if(s.note!=Note.OK&&s.phase!=Phase.DELAY)line(help(s.note),14,AMBER,false);
            if(s.phase==Phase.STEP){
                button("采集当前点",true,()->send(Op.SNAP));
                button("10 秒后采集",false,()->send(Op.LATER));
                if(s.step>0)button("重采上一点",false,()->send(Op.BACK));
            }else{
                line(s.phase==Phase.DELAY?s.progress+" 秒后开始":"稳定画面    "+s.progress+" / 7",20,MINT,true);
                button("停止本次采集",false,()->send(Op.BACK));
            }
        }
        button("取消校准",false,()->confirm(Op.CANCEL,"取消本轮校准？","放弃本轮采样，保留已保存的标定。","放弃本轮"));
    }
}
