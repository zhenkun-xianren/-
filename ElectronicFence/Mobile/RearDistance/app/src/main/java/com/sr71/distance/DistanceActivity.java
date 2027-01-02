package com.sr71.distance;

import android.app.*;
import com.sr71.link.CalState;
import com.sr71.link.CalibrationPanel;
import android.os.*;
import android.view.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.text.*;
import android.widget.*;
import android.content.res.Configuration;
import com.sr71.link.DistanceWire;
import com.sr71.link.DistanceWire.Sample;
import java.net.*;
import java.io.*;

public final class DistanceActivity extends Activity {
    static final int MINT=0xff64edcd, GOLD=0xffffc979, DIM=0xff9bb3bd,
            INK=0xff081319, WHITE=0xfff2f8fa, PANEL=0xff12272f, LINE=0xff29414a;
    static final int F=-1,W=-2;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private DistanceDial dial;
    private TextView badge,source,hint,action,secondary;
    private String code="", manual="";
    private DistanceClient client;
    private long last=-1, began;
    private Sample sample;
    private boolean resumed;
    private Dialog sheet,guideDialog;
    private CalibrationPanel guide;
    private long lastGuide;
    private TextView calibrate;
    private CalState guideState;
    private int dp(int x){return Math.round(x*getResources().getDisplayMetrics().density);}
    private GradientDrawable bg(int color,int radius){
        GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(radius));return g;
    }
    private TextView text(String label,int sp,int color,boolean bold){
        TextView t=new TextView(this);t.setTextSize(sp);t.setGravity(Gravity.CENTER);
        t.setTextColor(color);t.setText(label);t.setIncludeFontPadding(false);
        if(bold)t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        return t;
    }
    private TextView button(String s,View.OnClickListener click){
        TextView t=text(s,17,INK,true);t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setBackground(bg(MINT,16));t.setOnClickListener(click);t.setFocusable(true);
        return t;
    }
    private LinearLayout column(){
        LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER_HORIZONTAL);return l;
    }
    private void add(LinearLayout root,View v,int w,int h,int top,float weight){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(w,h,weight);
        lp.topMargin=dp(top);root.addView(v,lp);
    }
    private void gap(LinearLayout root,float w){add(root,new View(this),F,0,0,w);}
    private void layout(){
        Configuration conf=getResources().getConfiguration();
        boolean compact=conf.screenHeightDp<690;
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);
        scroll.setBackgroundColor(INK);scroll.setVerticalScrollBarEnabled(false);
        FrameLayout frame=new FrameLayout(this);scroll.addView(frame,new ScrollView.LayoutParams(F,W));
        LinearLayout root=column();root.setPadding(dp(22),dp(17),dp(22),dp(8));
        frame.addView(root,new FrameLayout.LayoutParams(Math.min(dp(520),getResources().getDisplayMetrics().widthPixels),F,Gravity.CENTER_HORIZONTAL));
        LinearLayout bar=new LinearLayout(this);bar.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark=new ImageView(this);mark.setImageResource(R.drawable.mark);
        mark.setBackground(bg(PANEL,12));mark.setClipToOutline(true);add(bar,mark,dp(36),dp(36),0,0);
        TextView title=text("后摄距离",21,WHITE,true);title.setGravity(Gravity.CENTER_VERTICAL);
        title.setTypeface(Typeface.DEFAULT_BOLD);title.setPadding(dp(11),0,0,0);
        add(bar,title,0,F,0,1);
        badge=text("",13,DIM,true);badge.setPadding(dp(12),0,dp(12),0);
        add(bar,badge,W,dp(32),0,0);add(root,bar,F,dp(44),0,0);
        gap(root,.8f);
        source=text("",15,MINT,true);source.setLetterSpacing(.06f);
        add(root,source,W,W,compact?14:20,0);
        dial=new DistanceDial(this);
        int size=Math.max(230,Math.min(Math.min(402,conf.screenWidthDp-36),conf.screenHeightDp-304));
        add(root,dial,F,dp(Math.round(size*.88f)),compact?5:13,0);
        hint=text("",15,WHITE,false);hint.setLineSpacing(dp(4),1);hint.setMinLines(2);
        hint.setPadding(dp(4),0,dp(4),0);add(root,hint,F,W,3,0);
        gap(root,1.2f);
        TextView ref=text("后摄正下方至脚下的地面估距",13,DIM,false);
        add(root,ref,F,W,14,0);
        action=button("连接安卓板",v->pair());
        LinearLayout controls=new LinearLayout(this);
        add(controls,action,0,F,0,1);
        calibrate=button("现场校准",v->openGuide());
        calibrate.setBackground(bg(PANEL,16));calibrate.setTextColor(MINT);
        add(controls,calibrate,0,F,0,1);
        ((LinearLayout.LayoutParams)calibrate.getLayoutParams()).leftMargin=dp(10);
        add(root,controls,F,dp(54),18,0);
        secondary=text("仅供调试，不参与报警或制动",13,DIM,false);
        secondary.setOnClickListener(v->{if(!code.isEmpty())disconnect();});
        add(root,secondary,F,dp(48),1,0);
        setContentView(scroll);
    }
    private void header(String title,String feed,int accent){
        badge.setText(getString(R.string.status_badge,title)); badge.setTextColor(accent);
        badge.setBackground(bg((accent&0xffffff)|0x18000000,18));
        source.setText(feed);source.setTextColor(accent);
    }
    private void waiting(boolean lost){
        boolean set=!code.isEmpty();
        calibrate.setVisibility(set?View.VISIBLE:View.GONE);
        calibrate.setEnabled(false);calibrate.setAlpha(.46f);
        header(!set?"未连接":lost?"正在重连":"连接中","后摄识别",set?GOLD:DIM);
        dial.set(0,"—","米",DIM);
        hint.setText(!set?"在安卓板开启「距离共享」\n输入板上显示的 8 位连接码":
            lost?"未收到新数据，已清除距离\n请检查热点、连接码和板端共享":"正在等待安卓板\n请保持手机热点开启");
        action.setText(set?"连接设置":"连接安卓板");
        secondary.setText(set?"断开连接":"仅供调试，不参与报警或制动");
        secondary.setTextColor(set?WHITE:DIM);
        secondary.setClickable(set);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    void render(Sample s){
        boolean replay=s.feed.equals("REPLAY");
        calibrate.setVisibility(View.VISIBLE);calibrate.setEnabled(true);calibrate.setAlpha(1f);
        int color=replay?GOLD:MINT;
        header("已连接",replay?"录像回放 · 非实时":s.feed.equals("LIVE")?"后摄实测":"安卓板已连接",color);
        String label="—",unit="米",note;
        switch(s.state){
            case "VALUE":
                label=(s.dm/10)+"."+(s.dm%10);
                note=s.partial?"另有目标距离待确认":"显示最近可测人员的距离";
                break;
            case "FAR":
                label="6 米外";unit="";
                note=s.partial?"另有目标距离待确认":"超出精细估距范围";break;
            case "CAL":label="待标定";unit="";note="请在安卓板载入匹配的机位标定";break;
            case "NONE":label="未检出";unit="";note="本帧未检出人员，不代表现场无人";break;
            case "UNCERTAIN":label="待确认";unit="";note="当前目标无法可靠估距";break;
            case "STALE":note="画面或识别中断，等待新结果";break;
            default:note=s.feed.equals("IDLE")?"请在安卓板连接后摄或选择录像":"等待新的识别结果";
        }
        if(guideState!=null&&guideState.editing())note="现场校准中，正在等待五点采样完成";
        dial.set(s.dm,label,unit,color);hint.setText(note);
        action.setText("连接设置");secondary.setClickable(true);
        secondary.setTextColor(WHITE);secondary.setText("断开连接");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    private final Runnable check=new Runnable(){
        public void run(){
            if(!resumed || code.isEmpty())return;
            long now=SystemClock.elapsedRealtime();
            expire(now);
            if(guide!=null&&lastGuide>0&&now-lastGuide>=2000){
                lastGuide=0;guideState=null;guide.offline();
            }
            ui.postDelayed(this,100);
        }
    };
    void accept(Sample s,long now){
        if(!s.fresh(now))return;
        last=now;sample=s;render(s);
    }
    void expire(long now){
        if(last>=0 && now-last>=DistanceWire.TTL || last<0 && now-began>=3800){
            if(last!=-2){waiting(true);last=-2;sample=null;}
        }else if(sample!=null && !sample.fresh(now)){
            render(Sample.empty(sample.feed,"STALE",now));sample=null;
        }
    }
    void openGuide(){
        if(guideDialog!=null)return;
        Dialog d=new Dialog(this,android.R.style.Theme_Material_Dialog_NoActionBar);
        guideDialog=d;
        guide=new CalibrationPanel(this,true,cmd->{
            if(client!=null && lastGuide>0 && SystemClock.elapsedRealtime()-lastGuide<2000)client.send(cmd);
        },d::dismiss);
        d.setContentView(guide);d.getWindow().setBackgroundDrawable(bg(PANEL,16));
        d.setOnDismissListener(v->{
            if(client!=null)client.watch(null);
            guide=null;guideState=null;guideDialog=null;lastGuide=0;
        });
        d.show();d.getWindow().setLayout(Math.min(dp(410),getResources().getDisplayMetrics().widthPixels-dp(28)),W);
        DistanceClient session=client;
        if(session!=null)session.watch(status->{
            long at=SystemClock.elapsedRealtime();
            ui.post(()->{
                if(client==session&&guideDialog==d&&SystemClock.elapsedRealtime()-at<1000){
                    guideState=status;lastGuide=at;guide.display(status);
                }
            });
        });
    }
    private void halt(){
        if(guideDialog!=null)guideDialog.dismiss();
        ui.removeCallbacks(check);
        if(client!=null){client.close();client=null;}
        sample=null;last=-1;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    private void disconnect(){halt();code="";manual="";waiting(false);}
    private void connect(){
        halt();waiting(false);
        if(!resumed||code.isEmpty())return;
        began=SystemClock.elapsedRealtime();ui.post(check);
        DistanceClient current=new DistanceClient(code,manual.isEmpty()?null:DistanceWire.address(manual),SystemClock::elapsedRealtime);
        client=current;
        new Thread(()->{
            try{
                current.listen(s->ui.post(()->{
                    if(current==client && resumed)accept(s,SystemClock.elapsedRealtime());
                }));
            }catch(IOException|RuntimeException error){
                ui.post(()->{
                    if(current!=client||!resumed)return;
                    waiting(true);
                    ui.postDelayed(()->{if(current==client && resumed)connect();},1500);
                });
            }
        },"RearDistanceClient").start();
    }
    private EditText entry(String h,int type,int max){
        EditText e=new EditText(this);e.setSingleLine();e.setHint(h);e.setTextColor(WHITE);
        e.setHintTextColor(0xff8ca1a9);e.setInputType(type);e.setTextSize(19);e.setGravity(Gravity.CENTER);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        e.setSaveEnabled(false);e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        GradientDrawable border=bg(INK,12);border.setStroke(dp(1),LINE);e.setBackground(border);
        return e;
    }
    void pair(){
        Dialog d=new Dialog(this,android.R.style.Theme_Material_Dialog_NoActionBar);
        sheet=d;ScrollView scroll=new ScrollView(this);
        LinearLayout box=column();box.setPadding(dp(21),dp(23),dp(21),dp(8));
        scroll.addView(box,new ScrollView.LayoutParams(F,W));
        add(box,text("连接安卓板",21,WHITE,true),F,W,0,0);
        TextView tips=text("安卓板连接本机热点，打开「后摄识别试验」\n点「距离共享」获取 8 位连接码",14,DIM,false);
        tips.setLineSpacing(dp(4),1);add(box,tips,F,W,13,0);
        add(box,text("8 位连接码",13,WHITE,true),W,W,15,0);
        EditText pin=entry("8 位连接码",InputType.TYPE_CLASS_NUMBER,8);
        pin.setTextSize(22);pin.setLetterSpacing(.11f);pin.setText(code);
        add(box,pin,F,dp(56),8,0);
        TextView more=text("找不到设备？手动填写板端地址",14,MINT,false);
        add(box,more,F,dp(45),1,0);
        EditText host=entry("安卓板 Wi-Fi 地址",InputType.TYPE_CLASS_PHONE,15);
        host.setKeyListener(android.text.method.DigitsKeyListener.getInstance("0123456789."));
        host.setText(manual);host.setVisibility(manual.isEmpty()?View.GONE:View.VISIBLE);
        if(!manual.isEmpty())more.setText("改用热点自动连接");
        add(box,host,F,dp(49),0,0);
        more.setOnClickListener(v->{
            boolean open=host.getVisibility()!=View.VISIBLE;
            host.setVisibility(open?View.VISIBLE:View.GONE);
            more.setText(open?"改用热点自动连接":"找不到设备？手动填写板端地址");
        });
        add(box,button("连接",v->{
            String value=pin.getText().toString(),address=host.getVisibility()==View.VISIBLE?host.getText().toString().trim():"";
            if(!value.matches("[0-9]{8}")){pin.setError("请输入 8 位数字");return;}
            if(host.getVisibility()==View.VISIBLE&&DistanceWire.address(address)==null){host.setError("请填写局域网 IPv4 地址");return;}
            code=value;manual=address;d.dismiss();connect();
        }),F,dp(50),12,0);
        TextView cancel=text("取消",15,DIM,true);cancel.setOnClickListener(v->d.dismiss());add(box,cancel,F,dp(46),2,0);
        d.setContentView(scroll);d.setOnDismissListener(x->sheet=null);
        Window w=d.getWindow();
        w.setBackgroundDrawable(bg(PANEL,22));
        w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        d.show();w.setLayout(Math.min(dp(410),getResources().getDisplayMetrics().widthPixels-dp(32)),W);
    }
    @Override public Object onRetainNonConfigurationInstance(){
        return new String[]{code,manual};
    }
    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        Object state=getLastNonConfigurationInstance();
        if(state instanceof String[]){String[] previous=(String[])state;code=previous[0];manual=previous[1];}
        layout();waiting(false);
    }
    @Override protected void onStart(){super.onStart();resumed=true;if(!code.isEmpty())connect();}
    @Override protected void onStop(){resumed=false;halt();waiting(false);super.onStop();}
    @Override protected void onDestroy(){if(sheet!=null)sheet.dismiss();halt();super.onDestroy();}
}
