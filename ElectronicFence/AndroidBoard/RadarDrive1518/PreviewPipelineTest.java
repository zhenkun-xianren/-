package com.sr71.radar;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.BitmapFactory;
import com.sr71.diagnostics.SourceWire;
import com.sr71.mobile.FrameReader;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import java.util.List;
import java.io.*;
import static org.junit.Assert.*;

/** Separate offline harness. No activity, RTSP, device, CAN or PLC connection. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=34, manifest=Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PreviewPipelineTest {
    @Test public void dualBitmapsThroughWire() throws Exception {
        var feed=new CameraFeed();
        var src=Bitmap.createBitmap(640,360,Bitmap.Config.ARGB_8888);
        feed.session(true,true);
        feed.preview(true);
        feed.status(1000,true,2,0,2);
        src.eraseColor(Color.GREEN);
        feed.allow(true);
        feed.offer(0,1L,1000,src,null);
        src.eraseColor(Color.BLUE);
        feed.offer(1,1L,1000,src,List.of(new AiDet(0,0,"person",.9f,80f,25f,210f,250f,false)));
        src.recycle();
        SourceWire.View a=null,b=null;
        for(int n=0;n<250;n++){
            var s=feed.snapshot(1100);
            if(s.getFront().getImage().length>0)a=s.getFront();
            if(s.getRear().getImage().length>0)b=s.getRear();
            if(a!=null&&b!=null)break;
            Thread.sleep(20);
        }
        assertNotNull("front video with AI off",a);
        assertNotNull("rear video with AI on",b);
        var s=feed.snapshot(1700);
        assertTrue(s.getFront().getImage().length>0 && s.getRear().getImage().length>0);
        assertEquals(0,feed.snapshot(1800).getRear().getImage().length);
        var sink=new ByteArrayOutputStream();
        var out=new DataOutputStream(sink);
        byte[] challenge=new byte[16];
        String pin=java.util.UUID.randomUUID().toString();
        out.write(challenge);out.writeByte(0x71);
        new SourceWire(pin,challenge).write(out,s);
        out.writeByte(2);out.writeByte(255);out.write(new byte[8]);
        var data=new DataInputStream(new ByteArrayInputStream(sink.toByteArray()));
        var phone=new FrameReader();
        assertTrue(phone.login(data,new ByteArrayOutputStream(),pin));
        var status=phone.read(data,1700).getSources();
        assertEquals(-1,status.getFront().getPeople());
        assertEquals(1,status.getRear().getPeople());
        assertEquals(4,status.getDrive().getFrontState());
        int i=0;
        for(var v:List.of(status.getFront(),status.getRear())){
            var pic=v.getImage();
            var decoded=BitmapFactory.decodeByteArray(pic,0,pic.length);
            assertNotNull(decoded);
            assertEquals(512,decoded.getWidth());assertEquals(288,decoded.getHeight());
            int c=decoded.getPixel(15,15);
            assertTrue(i++==0 ? Color.green(c)>220 : Color.blue(c)>220);
            decoded.recycle();
        }
        feed.allow(false);
        assertFalse(feed.snapshot(1800).getAllowed());
        assertEquals(0,feed.snapshot(1800).getFront().getImage().length);
        assertEquals(3,feed.snapshot(4000).getDrive().getFrontState());
        feed.session(false,false);
    }
}
