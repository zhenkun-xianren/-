package com.sr71.bootorientation;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public final class MainActivity extends Activity {
    private static final int NAVY=0xff15334a, TEAL=0xff007a68, GREY=0xff4d6679;
    private SharedPreferences prefs;
    private int selected;
    private TextView status, feedback, last;
    private Button permission, save, disable;
    private final Button[] choices=new Button[4];

    private int dp(int units) { return Math.round(units*getResources().getDisplayMetrics().density); }

    private GradientDrawable box(int color) {
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(10));
        return bg;
    }

    private TextView label(LinearLayout parent,String text,int sp,int color,int top) {
        TextView view=new TextView(this);
        view.setText(text);
        view.setTextColor(color);
        view.setTextSize(sp);
        view.setPadding(0,dp(top),0,dp(3));
        parent.addView(view);
        return view;
    }

    private Button action(LinearLayout parent,String text,boolean primary,View.OnClickListener listener) {
        Button button=new Button(this);
        button.setText(text);
        button.setTextSize(16);
        button.setAllCaps(false);
        button.setTextColor(primary?Color.WHITE:NAVY);
        button.setBackground(box(primary?TEAL:0xffe9f0f4));
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(52));
        lp.topMargin=dp(12);
        parent.addView(button,lp);
        return button;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs=BootReceiver.config(this);
        int target=prefs.getInt(BootReceiver.TARGET,-1);
        selected=RotationPolicy.valid(target)?target:angle();
        getWindow().setStatusBarColor(NAVY);
        getWindow().setNavigationBarColor(NAVY);
        ScrollView scroll=new ScrollView(this);
        scroll.setBackgroundColor(0xffeff4f7);
        scroll.setFillViewport(true);
        LinearLayout outer=new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setGravity(Gravity.CENTER);
        outer.setPadding(dp(16),dp(16),dp(16),dp(16));
        scroll.addView(outer);
        LinearLayout body=new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(26),dp(22),dp(26),dp(22));
        body.setBackground(box(Color.WHITE));
        outer.addView(body,new LinearLayout.LayoutParams(Math.min(dp(620),getResources().getDisplayMetrics().widthPixels-dp(32)),-2));
        label(body,"SR71   /   屏幕设置",14,TEAL,0).setTypeface(Typeface.DEFAULT_BOLD);
        label(body,"开机方向",26,NAVY,6).setTypeface(Typeface.DEFAULT_BOLD);
        status=label(body,"",17,TEAL,8);
        label(body,"选择整屏角度。保存会立即旋转桌面和应用，并在开机后恢复该角度。",15,GREY,10);
        LinearLayout row=new LinearLayout(this);
        body.addView(row,new LinearLayout.LayoutParams(-1,-2));
        for(int i=0;i<4;i++) {
            final int q=i;
            choices[i]=action(row,(90*q)+"°",false,v->{ selected=q; feedback.setText(""); refresh(); });
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(52),1);
            lp.setMargins(0,dp(14),dp(i==3?0:8),0);
            choices[i].setLayoutParams(lp);
        }
        permission=action(body,"允许修改系统设置",true,v->{
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:"+getPackageName())));
            } catch (RuntimeException ex) { feedback.setText("请在系统设置中为「开机方向」允许修改系统设置。"); }
        });
        save=action(body,"保存并应用",true,v->applyChoice());
        disable=action(body,"停止开机调整",false,v->{
            boolean ok=prefs.edit().remove(BootReceiver.TARGET).commit();
            feedback.setText(ok?"已停用开机调整，当前方向不变。":"停用失败，请重试。");
            refresh();
        });
        action(body,"返回",false,v->finish());
        feedback=label(body,"",15,NAVY,8);
        last=label(body,"",13,GREY,2);
        setContentView(scroll);
    }

    @SuppressWarnings("deprecation") private int angle() { return getWindowManager().getDefaultDisplay().getRotation(); }

    private void applyChoice() {
        if(!Settings.System.canWrite(this)) { refresh(); return; }
        RotationPolicy.Result result=BootReceiver.apply(this,selected);
        Log.i(BootReceiver.TAG,"manual target="+(selected*90)+" result="+result);
        boolean applied=result==RotationPolicy.Result.APPLIED || result==RotationPolicy.Result.UNCHANGED;
        boolean saved=applied && prefs.edit().putInt(BootReceiver.TARGET,selected).commit();
        feedback.setText(saved?"已保存 "+(selected*90)+"°。请核对显示和触摸位置。":
            applied?"方向已设置，但开机偏好未保存。":"系统设置未生效，请检查权限。");
        refresh();
        if(saved) status.postDelayed(()->{
            if(isFinishing() || isDestroyed()) return;
            refresh();
            if(angle()!=prefs.getInt(BootReceiver.TARGET,-1)) feedback.setText("设置已保存，当前画面仍受系统或前台应用的方向限制。");
        },1600);
    }

    @Override protected void onResume() { super.onResume(); refresh(); }
    @Override public void onConfigurationChanged(Configuration c) { super.onConfigurationChanged(c); refresh(); }

    private void refresh() {
        int target=prefs.getInt(BootReceiver.TARGET,-1);
        boolean enabled=RotationPolicy.valid(target);
        boolean granted=Settings.System.canWrite(this);
        status.setText("当前 "+(90*angle())+"°     开机 "+(enabled?(90*target)+"°":"未启用")+(granted?"":"     待授权"));
        for(int i=0;i<choices.length;i++) {
            choices[i].setBackground(box(selected==i?TEAL:0xffe9f0f4));
            choices[i].setTextColor(selected==i?Color.WHITE:NAVY);
            choices[i].setSelected(i==selected);
        }
        permission.setVisibility(granted?View.GONE:View.VISIBLE);
        save.setVisibility(granted?View.VISIBLE:View.GONE);
        disable.setVisibility(enabled?View.VISIBLE:View.GONE);
        String r=prefs.getString("result","");
        int lastTarget=prefs.getInt("lastTarget",-1);
        if(RotationPolicy.valid(lastTarget)) {
            boolean ok=r.equals("APPLIED") || r.equals("UNCHANGED");
            last.setText("最近一次开机检查   "+(lastTarget*90)+"°   "+(ok?"系统设置已核对":"未完成，请检查权限"));
        } else last.setText("尚未收到开机通知");
    }
}
