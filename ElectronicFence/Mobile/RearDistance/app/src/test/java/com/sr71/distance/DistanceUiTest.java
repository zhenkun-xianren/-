package com.sr71.distance;
import static org.junit.Assert.*;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import com.sr71.link.DistanceWire;
import com.sr71.link.CalState;
import com.sr71.link.CalState.*;
import com.sr71.link.CalibrationPanel;
import com.sr71.link.DistanceWire.Sample;
import java.io.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,qualifiers="zh-rCN-w412dp-h870dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public class DistanceUiTest {
    static View find(View v,String s){
        if(s.contentEquals(v.getContentDescription()==null?"":v.getContentDescription()) ||
            v instanceof TextView && s.contentEquals(((TextView)v).getText()))return v;
        if(v instanceof ViewGroup){
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++){
                View m=find(g.getChildAt(i),s);if(m!=null)return m;
            }
        }
        return null;
    }
    static void draw(View v,String name,int w,int h) throws Exception {
        for(int i=0;i<2;i++){
            v.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));
            v.layout(0,0,w,h);
        }
        Bitmap b=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(b);c.drawColor(0xff081319);v.draw(c);
        File dir=new File(System.getProperty("proofDir"));dir.mkdirs();
        try(FileOutputStream f=new FileOutputStream(new File(dir,name+".png"))){
            b.compress(Bitmap.CompressFormat.PNG,100,f);
        }
    }
    @Test public void displayAndExpiry() throws Exception{
        try(var controller=Robolectric.buildActivity(DistanceActivity.class).setup()){
            DistanceActivity activity=controller.get();View v=activity.findViewById(android.R.id.content);
            draw(v,"idle",412,870);assertNotNull(find(v,"●  未连接"));
            activity.accept(new Sample("REPLAY","VALUE",38,false,0),10);
            draw(v,"replay",412,870);assertNotNull(find(v,"录像回放 · 非实时"));
            assertNotNull(find(v,"最近可测距离 3.8 米"));
            activity.expire(2000);assertNull(find(v,"最近可测距离 3.8 米"));
            activity.accept(new Sample("LIVE","VALUE",45,true,3000),3020);
            draw(v,"live",412,870);assertNotNull(find(v,"另有目标距离待确认"));
            activity.accept(Sample.empty("LIVE","CAL",3030),3040);assertNotNull(find(v,"最近可测距离 待标定 "));
            activity.accept(Sample.empty("LIVE","NONE",3050),3060);assertNotNull(find(v,"最近可测距离 未检出 "));
            activity.accept(new Sample("LIVE","VALUE",36,false,250),3061);
            assertNull(find(v,"最近可测距离 3.6 米"));
            activity.expire(5060);assertNull(find(v,"后摄实测"));
        }
    }
    @Test public void connectionInput() throws Exception{
        try(var controller=Robolectric.buildActivity(DistanceActivity.class).setup()){
            DistanceActivity activity=controller.get();
            activity.pair();
            android.app.Dialog dialog=org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertTrue(dialog.isShowing());
            View root=dialog.getWindow().getDecorView();
            draw(dialog.findViewById(android.R.id.content),"pair",380,390);
            find(root,"连接").performClick();assertTrue(dialog.isShowing());
            find(root,"找不到设备？手动填写板端地址").performClick();
            assertNotNull(find(root,"改用热点自动连接"));
            find(root,"取消").performClick();
        }
    }
    @Test public void calibrationControls() throws Exception {
        try(var controller=Robolectric.buildActivity(DistanceActivity.class).setup()){
            DistanceActivity a=controller.get();
            java.util.List<Command> commands=new java.util.ArrayList<>();
            CalibrationPanel panel=new CalibrationPanel(a,true,commands::add,()->{});
            String token=DistanceWire.nonce().substring(0,16);
            panel.display(new CalState(token,Phase.STEP,Note.OK,0,0,0,0,0));
            draw(panel,"center",380,418);
            find(panel,"采集当前点").performClick();assertEquals(Op.SNAP,commands.get(0).op);
            panel.display(new CalState(token,Phase.STEP,Note.OK,4,0,200,0,0));
            for(int i=0;i<6;i++)find(panel,"减少 5 厘米").performClick();
            draw(panel,"offset",380,490);
            find(panel,"采集当前点").performClick();assertEquals(170,commands.get(1).cm);
            panel.display(new CalState(token,Phase.REVIEW,Note.OK,5,0,200,170,2));
            draw(panel,"review",380,440);
            find(panel,"保存并应用").performClick();
            assertEquals(2,commands.size());
            org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog().getButton(-1).performClick();
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            assertEquals(Op.SAVE,commands.get(2).op);
            panel.display(new CalState(token,Phase.SAVED,Note.OK,5,0,200,170,2));
            assertNotNull(find(panel,"已保存到安卓板"));
            panel.offline();assertNull(find(panel,"保存并应用"));
        }
    }
    @Test public void wireRevision(){
        String pin=DistanceWire.pin(),nonce=DistanceWire.nonce();
        DistanceWire w=new DistanceWire(pin);
        CalState step=new CalState(nonce.substring(0,16),Phase.REVIEW,Note.OK,5,0,200,170,2);
        String q=w.query(nonce,new Command(step.token,Op.SAVE,170));
        assertNull(w.calibration(q.replace("SAVE","CANCEL"),x->step));
        String reply=w.calibration(q,x->step);assertTrue(reply.length()<=DistanceWire.MAX);
        assertNull(w.response(reply,DistanceWire.nonce()));
        assertEquals(step.fields(),w.response(reply,nonce).fields());
    }
    @Test public void onlyPrivateHotspot(){
        assertNull(DistanceWire.address("localhost"));
        assertNull(DistanceWire.address("127.0.0.1"));
        assertNull(DistanceWire.address("8.8.8.8"));
        assertNull(DistanceWire.address("10.0.5.256"));
        assertNotNull(DistanceWire.address("192.168.60.2"));
    }
}
