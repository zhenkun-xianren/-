package com.sr71.camerabench;

import android.app.*;
import com.sr71.link.CalState;
import com.sr71.link.CalState.*;
import com.sr71.link.CalibrationPanel;
import com.sr71.link.DistanceWire.Sample;
import android.os.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import androidx.media3.common.*;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.rtsp.RtspMediaSource;
import java.io.*;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.*;

@androidx.media3.common.util.UnstableApi
public class BenchActivity extends Activity {
    private static final int VIDEO=11,CAL=12;
    private static final int DARK=0xff0a131d, CARD=0xff132332, MUTED=0xff9db3c3, WHITE=0xffeff8ff,
            MINT=0xff63e5ce, AMBER=0xffffcc63, SOFT=0xff203649;
    private static final int MATCH=-1,WRAP=-2;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Bitmap[] images={Bitmap.createBitmap(768,432,Bitmap.Config.ARGB_8888),
        Bitmap.createBitmap(768,432,Bitmap.Config.ARGB_8888)};
    private final int[] pixels=new int[768*432];
    private int buffer;
    private TextureView texture;
    private FrameLayout stage;
    private Preview preview;
    private TextView placeholder,state,status,info,marks,count,stats,source,videoButton,liveButton,calButton,stopButton;
    private ExoPlayer player;
    private TextView shareButton,guideButton;
    private CalibrationPanel guide;
    private ScrollView statsPanel;
    private Uri liveStream;
    private ProfileStore store;
    private Profile beforeCalibration;
    private AlertDialog permission;
    private boolean loaded;
    private final Calibrator wizard=new Calibrator(this::saveDraft);
    private boolean saveDraft(Profile p){
        if(store==null||!p.fits(width,height)||!store.commit(p))return false;
        apply(p);loaded=true;return true;
    }
    private PhoneShare share;
    private AlertDialog shareDialog;
    private volatile Sample published=Sample.empty("IDLE","WAIT",0);
    Inference openDetector() throws Exception {return new Detector(getApplicationContext());}
    private Inference detector;
    private Presence algorithm;
    private Profile active;
    private boolean busy,ready,requesting,running,live,firstFrame;
    private int generation,width,height,frames;
    private long lastTimestamp=-1,lastGood,started,cpu;
    private final Runnable ticker=new Runnable(){
        public void run(){
            if(!running)return;
            tick();ui.postDelayed(this,200);
        }
    };
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private GradientDrawable rect(int color,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;
    }
    private TextView label(String s,int sp,int color,boolean bold){
        TextView v=new TextView(this);v.setText(s);v.setTextSize(sp);v.setTextColor(color);
        v.setIncludeFontPadding(false);v.setGravity(Gravity.CENTER_VERTICAL);
        if(bold)v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }
    private TextView button(String s,boolean main,View.OnClickListener action){
        TextView v=label(s,15,main?DARK:WHITE,true);v.setGravity(Gravity.CENTER);
        v.setBackground(rect(main?MINT:SOFT,9));v.setPadding(dp(12),0,dp(12),0);
        v.setOnClickListener(action);v.setFocusable(true);v.setMinHeight(dp(44));
        v.setContentDescription(s);return v;
    }
    private LinearLayout line(int orientation){
        LinearLayout l=new LinearLayout(this);l.setOrientation(orientation);
        l.setGravity(Gravity.CENTER_VERTICAL);return l;
    }
    private void add(LinearLayout l,View v,int w,int h,float weight,int left,int top){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(w,h,weight);
        lp.leftMargin=dp(left);lp.topMargin=dp(top);l.addView(v,lp);
    }
    private void layout(){
        LinearLayout root=line(LinearLayout.VERTICAL);root.setPadding(dp(18),dp(10),dp(18),dp(12));
        LinearLayout bar=line(LinearLayout.HORIZONTAL);add(root,bar,MATCH,dp(46),0,0,0);
        ImageView icon=new ImageView(this);icon.setImageResource(R.drawable.mark);
        add(bar,icon,dp(32),dp(32),0,0,0);
        add(bar,label("后摄识别试验",21,WHITE,true),WRAP,MATCH,0,10,0);
        add(bar,label("CPU  ·  0.3.0",12,MUTED,false),0,MATCH,1,14,0);
        add(bar,label("无报警与制动输出",13,MUTED,false),WRAP,MATCH,0,0,0);
        guideButton=button("现场校准",false,v->openGuide());
        add(bar,guideButton,WRAP,dp(42),0,12,0);
        shareButton=button("距离共享",false,v->toggleShare());
        add(bar,shareButton,WRAP,dp(42),0,14,0);
        LinearLayout body=line(LinearLayout.HORIZONTAL);add(root,body,MATCH,0,1,0,9);
        stage=new FrameLayout(this);stage.setBackground(rect(0xff050b10,12));
        add(body,stage,0,MATCH,1,0,0);
        texture=new TextureView(this);preview=new Preview(this);
        stage.addView(texture);stage.addView(preview);
        stage.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(r-l==or-ol&&b-t==ob-ot)return;
            int w=Math.min(r-l,(b-t)*16/9),h=w*9/16;
            for(View view:new View[]{texture,preview})view.setLayoutParams(new FrameLayout.LayoutParams(w,h,Gravity.CENTER));
        });
        placeholder=label("",17,MUTED,false);placeholder.setGravity(Gravity.CENTER);
        placeholder.setBackgroundColor(0xff08121b);
        stage.addView(placeholder,new FrameLayout.LayoutParams(MATCH,MATCH));
        source=label("本地测试",13,WHITE,true);source.setPadding(dp(10),dp(6),dp(10),dp(6));
        source.setBackground(rect(0xd5162938,6));FrameLayout.LayoutParams badge=new FrameLayout.LayoutParams(WRAP,WRAP);
        badge.setMargins(dp(12),dp(12),0,0);stage.addView(source,badge);
        ScrollView panel=new ScrollView(this);panel.setBackground(rect(CARD,12));
        add(body,panel,dp(getResources().getConfiguration().screenWidthDp>1000?285:225),MATCH,0,13,0);
        statsPanel=panel;
        guide=new CalibrationPanel(this,false,c->request(c,false),this::hideGuide);
        add(body,guide,dp(Math.min(345,Math.max(255,getResources().getConfiguration().screenWidthDp*2/5))),MATCH,0,12,0);
        guide.setVisibility(View.GONE);
        LinearLayout col=line(LinearLayout.VERTICAL);panel.addView(col);
        col.setPadding(dp(17),dp(16),dp(17),dp(16));col.setGravity(Gravity.TOP);
        state=label("正在载入模型",14,MINT,true);add(col,state,MATCH,WRAP,0,0,0);
        add(col,label("画面内检出人员",13,MUTED,false),MATCH,WRAP,0,0,18);
        count=label("—",28,WHITE,true);add(col,count,MATCH,WRAP,0,0,4);
        LinearLayout block=line(LinearLayout.VERTICAL);block.setPadding(dp(13),dp(11),dp(13),dp(11));
        block.setBackground(rect(SOFT,9));add(col,block,MATCH,WRAP,0,0,13);
        add(block,label("5 米范围",14,WHITE,true),MATCH,WRAP,0,0,0);
        status=label("待标定",24,MUTED,true);add(block,status,MATCH,WRAP,0,0,4);
        info=label("",13,MUTED,false);add(col,info,MATCH,WRAP,0,0,12);
        marks=label("",13,MUTED,false);add(col,marks,MATCH,WRAP,0,0,8);
        View rule=new View(this);rule.setBackgroundColor(0xff294153);add(col,rule,MATCH,dp(1),0,0,14);
        stats=label("",14,WHITE,false);stats.setLineSpacing(dp(5),1);add(col,stats,MATCH,WRAP,0,0,10);
        add(col,label("3 米暂缓验证。未检出不能证明无人。",12,MUTED,false),MATCH,WRAP,0,0,14);
        LinearLayout actions=line(LinearLayout.HORIZONTAL);add(root,actions,MATCH,dp(49),0,0,12);
        videoButton=button("选择录像",true,v->pick(VIDEO));
        liveButton=button("连接后摄",false,v->address());
        calButton=button("机位标定",false,v->calibration());
        stopButton=button("停止测试",false,v->stop("已停止"));
        add(actions,videoButton,0,MATCH,1,0,0);
        for(View v:new View[]{liveButton,calButton,stopButton})add(actions,v,0,MATCH,1,10,0);
        add(actions,button("退出",false,v->finish()),WRAP,MATCH,0,10,0);
        setContentView(root);
    }
    protected void onCreate(Bundle b){
        super.onCreate(b);
        androidx.media3.common.util.Log.setLogLevel(androidx.media3.common.util.Log.LOG_LEVEL_OFF);
        layout();reset("正在载入识别模型");controls();
        worker.execute(()->{
            try{
                detector=openDetector();
                ui.post(()->{if(isDestroyed())return;ready=true;stop("模型就绪");});
            }catch(Exception|LinkageError e){ui.post(()->{state.setText("模型不可用");reset("模型加载失败，请核对安装包和系统架构");});}
        });
    }
    private void toggleShare(){
        if(share!=null){if(!share.address.isEmpty())showCode();return;}
        if(wizard.state().editing()){message("请先完成或取消本轮校准，再开启距离共享");return;}
        shareButton.setText("正在连接…");
        PhoneShare[] token=new PhoneShare[1];
        share=token[0]=new PhoneShare(this,error->ui.post(()->{
            if(share!=token[0] || isFinishing() || isDestroyed())return;
            if(!error.isEmpty()){endShare();message(error);return;}
            shareButton.setText("共享中 · 查看码");
            shareButton.setTextColor(MINT);
            showCode();
        }));
        share.start(()->published,cmd->{
            CalState now=wizard.state();
            if(cmd.op!=Op.GET&&now.token.equals(cmd.token)){
                ui.post(()->{if(share==token[0]&&!isDestroyed())request(cmd,true);});
            }
            return now;
        });
    }
    private void showCode(){
        if(share==null || (shareDialog!=null&&shareDialog.isShowing()))return;
        LinearLayout box=line(LinearLayout.VERTICAL);
        box.setPadding(dp(24),dp(12),dp(24),0);
        add(box,label("在手机「后摄距离」中输入连接码",15,WHITE,false),MATCH,WRAP,0,0,0);
        TextView digits=label(share.code.substring(0,4)+" "+share.code.substring(4),34,MINT,true);
        digits.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);
        add(box,digits,MATCH,WRAP,0,0,10);
        add(box,label("安卓板地址    "+share.address,16,WHITE,false),MATCH,WRAP,0,0,12);
        add(box,label("仅在可信热点使用。共享距离和状态，不传视频。切到后台会结束共享。",14,MUTED,false),MATCH,WRAP,0,0,12);
        shareDialog=new AlertDialog.Builder(this).setTitle("距离共享").setView(box)
            .setNegativeButton("结束共享",(d,i)->endShare()).setPositiveButton("保持共享",null).create();
        shareDialog.setOnDismissListener(d->shareDialog=null);
        shareDialog.show();
    }
    private void endShare(){
        if(share!=null){share.close();share=null;}
        if(permission!=null)permission.cancel();
        if(shareDialog!=null)shareDialog.dismiss();
        shareButton.setText("距离共享");shareButton.setTextColor(WHITE);
    }
    private void drawGuide(){
        if(guide==null)return;
        if(guide.getVisibility()==View.VISIBLE)guide.display(wizard.state());
        controls();
    }
    private void hideGuide(){
        guide.setVisibility(View.GONE);statsPanel.setVisibility(View.VISIBLE);
    }
    private void openGuide(){
        if(store==null){
            message("请先连接实时后摄，录像不能保存现场校准");return;
        }
        guide.setVisibility(View.VISIBLE);statsPanel.setVisibility(View.GONE);drawGuide();
    }
    void prepareSource(Uri stream,int w,int h){
        width=w;height=h;apply(null);resetGuide(stream);
    }
    private void resetGuide(Uri stream){
        if(permission!=null){permission.dismiss();permission=null;}
        hideGuide();store=null;loaded=false;
        if(stream!=null){
            store=new ProfileStore(this,stream,width,height);
            Profile saved=store.current();
            if(saved!=null){apply(saved);loaded=true;message("已自动载入本机保存的后摄标定");}
        }
        wizard.reset(store==null?0:width,store==null?0:height,loaded?Note.OLD:Note.OK);
        controls();
    }
    private void request(CalState.Command cmd,boolean remote){
        if(store==null||!cmd.token.equals(wizard.state().token)||cmd.op==Op.GET)return;
        if(cmd.op==Op.START && !remote && share!=null){
            new AlertDialog.Builder(this).setTitle("开始现场校准？")
                .setMessage("距离共享已开启，持有本次连接码的手机可同步采点和确认保存。请先停机并独立驻车。")
                .setPositiveButton("开始",(d,i)->{if(wizard.state().token.equals(cmd.token))begin(cmd);})
                .setNegativeButton("取消",null).show();return;
        }
        if(cmd.op==Op.START&&!remote)beforeCalibration=active;
        wizard.command(cmd,SystemClock.elapsedRealtime(),remote);
        if(wizard.state().phase==Phase.ASK && permission==null){
            final String revision=wizard.state().token;
            permission=new AlertDialog.Builder(this).setTitle("允许手机校准本次后摄？")
                .setMessage("确认车辆已停机并独立驻车。允许后，可在手机采集五个站位并保存到安卓板。")
                .setPositiveButton("允许本次",(d,i)->approve(revision,true))
                .setNegativeButton("拒绝",(d,i)->approve(revision,false))
                .setOnCancelListener(d->approve(revision,false)).show();
            ui.postDelayed(()->{
                if(wizard.state().token.equals(revision)&&permission!=null)permission.cancel();
            },45000);
        }
        if(cmd.op==Op.START&&!remote&&wizard.state().editing())apply(null);
        if(cmd.op==Op.CANCEL){
            apply(beforeCalibration);beforeCalibration=null;hideGuide();
            if(loaded)wizard.reset(width,height,Note.OLD);
        }
        if(cmd.op==Op.SAVE&&wizard.state().phase==Phase.SAVED){
            beforeCalibration=null;message("已保存到安卓板，重新开机后自动载入");
        }
        drawGuide();
    }
    private void begin(CalState.Command cmd){
        beforeCalibration=active;
        wizard.command(cmd,SystemClock.elapsedRealtime(),false);
        apply(null);drawGuide();
    }
    private void approve(String revision,boolean ok){
        permission=null;
        if(!wizard.state().token.equals(revision))return;
        wizard.approve(revision,ok);
        if(ok){beforeCalibration=active;apply(null);openGuide();}
        drawGuide();
    }
    private void restorePrevious(){
        ProfileStore snapshot=store;
        Profile old=snapshot==null?null:snapshot.previous();
        if(old==null){message("没有可恢复的上一份标定");return;}
        String revision=wizard.state().token;
        new AlertDialog.Builder(this).setTitle("恢复上一份标定？")
            .setMessage("请确认摄像头与上一份标定的机位一致。当前标定会保留为上一份。")
            .setPositiveButton("恢复",(d,i)->{
                if(snapshot!=store||!revision.equals(wizard.state().token))return;
                if(!snapshot.commit(old)){message("恢复未完成");return;}
                apply(old);loaded=true;wizard.reset(width,height,Note.RESTORED);drawGuide();
                message("已恢复并保存上一份标定");
            }).setNegativeButton("取消",null).show();
    }
    private void controls(){
        boolean free=!wizard.state().editing()&&wizard.state().phase!=Phase.ASK;
        enable(videoButton,ready&&free);enable(liveButton,ready&&free);
        enable(calButton,player!=null&&width>0&&free);
        enable(guideButton,store!=null&&free);
        enable(stopButton,player!=null&&free);
    }
    private void enable(View v,boolean enabled){v.setEnabled(enabled);v.setAlpha(enabled?1:.43f);}
    private void reset(String text){
        published=Sample.empty(player==null?"IDLE":live?"LIVE":"REPLAY","WAIT",SystemClock.elapsedRealtime());
        preview.clear();placeholder.setVisibility(View.VISIBLE);placeholder.setText(text);
        count.setText("—");status.setText(active==null?"待标定":"等待画面");status.setTextColor(MUTED);
        stats.setText("识别帧率    —\n处理耗时    —\n进程 CPU   —");
        info.setText(active==null?"未启用距离估算，仅识别人。":active.camera+" / "+active.pose+
                (active.focal>0?"\n地面距离估算":"\n仅按纵向估算"));
        marks.setText(width>0?width+" × "+height:"请选择 16∶9 横屏视频");
    }
    private void pick(int code){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(code==VIDEO?"video/*":"*/*");
        try{
            requesting=true;
            if(player!=null){player.pause();apply(active);reset("正在选择文件");}
            startActivityForResult(i,code);
        }catch(ActivityNotFoundException e){
            requesting=false;if(player!=null)player.play();message("系统缺少文件选择器");
        }
    }
    protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);requesting=false;
        if(player!=null)player.play();
        if(result!=RESULT_OK||data==null||data.getData()==null)return;
        Uri uri=data.getData();
        if(!"content".equals(uri.getScheme())){message("请选择本机文件");return;}
        if(code==VIDEO)play(uri,false);
        else if(code==CAL&&player!=null)loadCalibration(uri);
    }
    private void message(String msg){Toast.makeText(this,msg,Toast.LENGTH_LONG).show();}
    private void address(){
        EditText input=new EditText(this);input.setSingleLine();
        input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        input.setHint("rtsp://…");input.setSaveEnabled(false);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("连接后摄")
            .setMessage("填写本地摄像头 RTSP 视频地址。仅本次连接使用，请在可信网络测试。")
            .setView(input).setNegativeButton("取消",null).setPositiveButton("连接",null).create();
        dialog.setOnShowListener(d->dialog.getButton(-1).setOnClickListener(v->{
            Uri u=Uri.parse(input.getText().toString().trim());
            if(!"rtsp".equalsIgnoreCase(u.getScheme())||u.getHost()==null||u.getHost().isEmpty()){
                input.setError("需要有效的 RTSP 地址");return;
            }
            input.setText("");dialog.dismiss();play(u,true);
        }));dialog.show();
    }
    private void calibration(){
        String revision=wizard.state().token;
        new AlertDialog.Builder(this).setTitle("机位标定")
            .setItems(new String[]{"选择标定文件","载入随包的临时标定","关闭本次距离估算",
                    "现场校准（五点）","载入本机已保存标定","恢复上一份标定"},(d,i)->{
                if(!revision.equals(wizard.state().token))return;
                if(i==0)pick(CAL);
                if(i==1)loadCalibration(null);
                if(i==2)apply(null);
                if(i==3)openGuide();
                if(i==4){
                    Profile saved=store==null?null:store.current();
                    if(saved!=null)apply(saved);else message("当前实时后摄没有可用的保存记录");
                }
                if(i==5)restorePrevious();
            }).show();
    }
    private void loadCalibration(Uri uri){
        final int id=generation;
        worker.execute(()->{
            try(InputStream s=uri==null?getAssets().open("recorded.json"):getContentResolver().openInputStream(uri)){
                Profile p=CalibrationFile.read(s);
                ui.post(()->{
                    if(generation!=id||player==null||isFinishing())return;
                    if(!p.fits(width,height)){message("分辨率与标定文件不同，未切换标定");return;}
                    new AlertDialog.Builder(this).setTitle("确认机位与安装角度")
                        .setMessage(p.camera+" / "+p.pose+"    "+width+" × "+height+
                                "\n仅在同一镜头、角度、高度、裁切和地面条件下使用。机位调整后请重新标定。")
                        .setNegativeButton("取消",null).setPositiveButton("本次使用",(d,v)->{
                            if(generation==id&&player!=null&&p.fits(width,height))apply(p);
                        }).show();
                });
            }catch(Exception e){ui.post(()->{if(generation==id)message("标定文件缺失或格式无效，未切换标定");});}
        });
    }
    void apply(Profile profile){
        active=profile;generation++;algorithm=new Presence(active,5);
        reset("等待新画面");frames=0;lastGood=SystemClock.elapsedRealtime();
    }
    void stop(String why){
        generation++;running=false;ui.removeCallbacks(ticker);
        if(player!=null){ExoPlayer old=player;player=null;old.clearVideoTextureView(texture);old.release();}
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        liveStream=null;beforeCalibration=null;resetGuide(null);
        active=null;algorithm=null;width=height=0;frames=0;firstFrame=false;lastTimestamp=-1;
        source.setText("本地测试");state.setText(why);
        reset("选择本地录像，或连接后摄开始测试");controls();
    }
    private void play(Uri uri,boolean rtsp){
        stop("正在打开视频");live=rtsp;liveStream=rtsp?uri:null;
        source.setText(live?"后摄实测":"录像回放");
        reset("等待视频画面");algorithm=new Presence(null,5);
        try{
            ExoPlayer ex=new ExoPlayer.Builder(this).build();player=ex;
            ex.setVolume(0);ex.setVideoTextureView(texture);
            ex.addListener(new Player.Listener(){
                public void onVideoSizeChanged(VideoSize size){
                    if(player!=ex||size.width==0||size.height==0)return;
                    if(Math.abs(size.width/(double)size.height-16./9)>.015||
                            Math.abs(size.pixelWidthHeightRatio-1)>.01||size.unappliedRotationDegrees!=0){
                        stop("仅支持 16∶9 横屏视频");return;
                    }
                    if(width!=size.width||height!=size.height){
                        prepareSource(liveStream,size.width,size.height);
                    }
                }
                public void onRenderedFirstFrame(){if(player==ex)firstFrame=true;}
                public void onPlaybackStateChanged(int s){
                    if(player!=ex)return;
                    if(s==Player.STATE_ENDED){stop("回放结束");return;}
                    if(s==Player.STATE_BUFFERING){
                        generation++;algorithm=new Presence(active,5);frames=0;
                        state.setText("视频缓冲中");reset("等待画面");
                    }
                    if(s==Player.STATE_READY)state.setText(live?"后摄已连接":"录像播放中");
                }
                public void onPlayerError(PlaybackException e){if(player==ex)stop(live?"后摄连接中断，请检查地址和网络":"视频打开失败，请检查编码或文件");}
            });
            if(live)ex.setMediaSource(new RtspMediaSource.Factory().setForceUseRtpTcp(true)
                    .setTimeoutMs(8000).createMediaSource(MediaItem.fromUri(uri)));
            else ex.setMediaItem(MediaItem.fromUri(uri));
            ex.prepare();ex.play();running=true;lastGood=SystemClock.elapsedRealtime();
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            controls();ui.post(ticker);
        }catch(RuntimeException e){stop("无法打开视频源");}
    }
    private void tick(){
        long now=SystemClock.elapsedRealtime();
        if(wizard.state().editing()){wizard.tick(now);drawGuide();}
        if(now-lastGood>2000&&placeholder.getVisibility()!=View.VISIBLE){
            apply(active);state.setText("画面中断");reset("暂无新结果");
        }
        if(requesting||busy||player==null||!player.isPlaying()||!firstFrame||width==0||!texture.isAvailable())return;
        SurfaceTexture tex=texture.getSurfaceTexture();
        if(tex==null||tex.getTimestamp()==lastTimestamp)return;
        long stamp=tex.getTimestamp();
        final Bitmap picture=images[buffer];
        try{if(texture.getBitmap(picture)==null)return;}catch(RuntimeException e){return;}
        lastTimestamp=stamp;busy=true;
        final Presence calc=algorithm;
        final int id=generation;
        final double time=live?now*.001:player.getCurrentPosition()*.001;
        worker.execute(()->{
            Presence.Frame frame=null;
            try{
                picture.getPixels(pixels,0,768,0,0,768,432);
                List<Box> boxes=detector.detect(pixels);
                frame=calc.step(time,pixels,boxes);
            }catch(Exception|LinkageError ignored){}
            final Presence.Frame result=frame;
            ui.post(()->{
                busy=false;
                if(id!=generation||!running)return;
                if(result==null){stop("识别失败，测试已停止");return;}
                buffer=1-buffer;
                present(picture,result,now);
            });
        });
    }
    void present(Bitmap picture,Presence.Frame f,long before){
        long now=SystemClock.elapsedRealtime();
        if(frames==0){started=before;cpu=android.os.Process.getElapsedCpuTime();}
        lastGood=now;frames++;placeholder.setVisibility(View.GONE);
        if(wizard.state().editing()){
            wizard.frame(f,before,now);drawGuide();
            published=Sample.empty("LIVE","CAL",before);
        }else published=DistanceReading.measure(active,f,live,before);
        preview.show(picture,f,active);
        state.setText(live?"后摄识别中":"录像识别中");
        int pending=f.boxes.size()-f.accepted;
        count.setText(f.accepted==0&&pending>0?pending+" 待复核":f.accepted+" 人"+(pending==0?"":"  ·  "+pending+" 待复核"));
        status.setText(active==null?"待标定":f.wide.text);
        status.setTextColor(active!=null&&f.wide.ordinal()>=2?AMBER:MUTED);
        marks.setText(getString(R.string.frame_count,width==0?"":width+" × "+height+"    ",frames));
        double elapsed=Math.max(1,now-started);
        String usage=frames<2?"采样中":String.format(Locale.ROOT,"%.0f%%",(android.os.Process.getElapsedCpuTime()-cpu)*100./elapsed);
        stats.setText(frames<2?"识别帧率    采样中\n处理耗时    采样中\n进程 CPU   采样中":
                String.format(Locale.ROOT,"识别帧率    %.1f fps\n处理耗时    %d ms\n进程 CPU   %s",
                frames*1000./elapsed,now-before,usage));
    }
    protected void onStop(){
        if(!requesting){endShare();if(player!=null)stop("后台已停止");}
        super.onStop();
    }
    protected void onDestroy(){
        endShare();stop("已退出");worker.execute(()->{try{if(detector!=null)detector.close();}catch(Exception ignored){}});
        worker.shutdown();super.onDestroy();
    }
}
