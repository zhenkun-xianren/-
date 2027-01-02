package com.sr71.camerabench;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowAlertDialog;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,qualifiers="zh-rCN-w1280dp-h720dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public class ScreenTest {
    public static class Screen extends BenchActivity {
        @Override Inference openDetector(){
            return new Inference(){
                public List<Box> detect(int[] pixels){return Collections.emptyList();}
                public void close(){}
            };
        }
    }
    static TextView field(View root,String text){
        if(root instanceof TextView && text.contentEquals(((TextView)root).getText()))return (TextView)root;
        if(root instanceof ViewGroup){
            ViewGroup v=(ViewGroup)root;
            for(int i=0;i<v.getChildCount();i++){
                TextView t=field(v.getChildAt(i),text);if(t!=null)return t;
            }
        }
        return null;
    }
    static void proof(View root,int w,int h,String name)throws Exception{
        for(int i=0;i<2;i++){
            root.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));
            root.layout(0,0,w,h);
        }
        Bitmap image=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(image);canvas.drawColor(0xff0a131d);root.draw(canvas);
        File folder=new File(System.getProperty("proofDir"));folder.mkdirs();
        try(OutputStream os=new FileOutputStream(new File(folder,name+".png"))){
            image.compress(Bitmap.CompressFormat.PNG,100,os);
        }
    }
    @Test public void controlsAndReset() throws Exception{
        try(var ctrl=Robolectric.buildActivity(Screen.class).setup()){
            Screen a=ctrl.get();
            ViewGroup root=((ViewGroup)a.findViewById(android.R.id.content));
            for(int i=0;i<50&&field(root,"模型就绪")==null;i++){
                Thread.sleep(10);Shadows.shadowOf(Looper.getMainLooper()).idle();
            }
            assertNotNull(field(root,"模型就绪"));
            assertFalse(field(root,"机位标定").isEnabled());
            assertFalse(field(root,"停止测试").isEnabled());
            proof(root,1280,720,"ready");
            for(String label:new String[]{"选择录像","连接后摄","机位标定","停止测试","退出"})
                assertTrue(field(root,label).getWidth()>0);
            field(root,"连接后摄").performClick();
            AlertDialog d=ShadowAlertDialog.getLatestAlertDialog();
            assertTrue(d.isShowing());d.dismiss();
            Bitmap img=Bitmap.createBitmap(768,432,Bitmap.Config.ARGB_8888);
            Presence.Frame row=new Presence(null,5).step(1,new int[768*432],
                Arrays.asList(new Box(200,110,350,400,.88)));
            a.present(img,row,SystemClock.elapsedRealtime());
            assertNotNull(field(root,"1 人"));assertNotNull(field(root,"待标定"));
            a.stop("已停止");assertNull(field(root,"1 人"));
            assertNotNull(field(root,"已停止"));assertNotNull(field(root,"待标定"));
            localFrame(a,root);
            field(root,"选择录像").performClick();
            Intent request=Shadows.shadowOf(a).getNextStartedActivity();
            assertEquals(Intent.ACTION_OPEN_DOCUMENT,request.getAction());
            assertEquals("video/*",request.getType());
            field(root,"退出").performClick();assertTrue(a.isFinishing());
        }
    }
    // Local test-only fixtures are never loaded by the APK.
    private static void localFrame(Screen a,ViewGroup root)throws Exception{
        File folder=new File(System.getProperty("proofDir"));
        File file=new File(folder,"fixture.txt");
        if(!file.exists())return;
        Profile p;
        try(InputStream in=new FileInputStream(new File(folder,"fixture.json"))){p=CalibrationFile.read(in);}
        Bitmap image=android.graphics.BitmapFactory.decodeFile(new File(folder,"fixture.jpg").getPath());
        int[] rgb=new int[768*432];image.getPixels(rgb,0,768,0,0,768,432);
        List<Box> boxes=new ArrayList<>();
        try(Scanner scanner=new Scanner(file).useLocale(Locale.ROOT)){
            while(scanner.hasNextInt())boxes.add(new Box(scanner.nextInt(),scanner.nextInt(),
                scanner.nextInt(),scanner.nextInt(),scanner.nextDouble()));
        }
        a.apply(p);a.present(image,new Presence(p,5).step(1,rgb,boxes),SystemClock.elapsedRealtime());
        assertNotNull(field(root,"有人"));
        proof(root,1280,720,"replay");
        a.stop("已停止");assertNull(field(root,"有人"));assertNotNull(field(root,"待标定"));
    }
    @Test public void reloadAfterReopeningAndIsolateReplay()throws Exception{
        android.net.Uri uri=android.net.Uri.parse("rtsp://example.invalid/rear-stream");
        Profile p=new Profile("rear","stored",768,432,new double[][]{{3,320},{4,270},{5,240}},
                new double[]{4,384,144,2,624,2});
        try(var first=Robolectric.buildActivity(Screen.class).setup()){
            assertTrue(new ProfileStore(first.get(),uri,768,432).commit(p));
        }
        try(var next=Robolectric.buildActivity(Screen.class).setup()){
            Screen a=next.get();
            View root=a.findViewById(android.R.id.content);
            for(int i=0;i<50&&field(root,"模型就绪")==null;i++){
                Thread.sleep(10);Shadows.shadowOf(Looper.getMainLooper()).idle();
            }
            a.prepareSource(uri,768,432);
            assertNotNull(field(root,"rear / stored\n地面距离估算"));
            field(root,"现场校准").performClick();
            assertNotNull(field(root,"已加载本机标定"));
            field(root,"开始校准").performClick();
            assertNotNull(field(root,"正中 · 3 米"));
            proof(root,1024,600,"calibration");
            a.prepareSource(null,768,432);
            assertFalse(field(root,"现场校准").isEnabled());
            assertNull(field(root,"rear / stored\n地面距离估算"));
            a.prepareSource(uri,1280,720);
            assertNull(field(root,"rear / stored\n地面距离估算"));
            a.prepareSource(uri,768,432);
            assertNotNull(field(root,"rear / stored\n地面距离估算"));
        }
    }
    @Test public void calibrationParsing() throws Exception{
        String cal="{format:'rear-range-v2',context:{cameraId:'example',poseId:'example',width:768,height:432,sourceWidth:1280,sourceHeight:720},"+
            "points:[{d:3,y:320},{d:4,y:270},{d:5,y:240}]}";
        Profile p=CalibrationFile.read(new ByteArrayInputStream(cal.getBytes("UTF-8")));
        assertTrue(p.fits(1280,720));assertFalse(p.fits(768,432));assertEquals(5,p.depth(240),.001);
        assertThrows(IllegalArgumentException.class,()->CalibrationFile.read(
            new ByteArrayInputStream(cal.replace("v2","v1").getBytes("UTF-8"))));
    }
}
