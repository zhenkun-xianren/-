package com.sr71.camerabench;

import android.app.Application;
import android.net.Uri;
import java.io.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34)
public class StorageTest {
    Profile draft(String name,int shift){
        return new Profile("rear",name,768,432,new double[][]{{3,320+shift},{4,270+shift},{5,240+shift}},
            new double[]{4,384,144,2,624,2});
    }
    @Test public void reopenOverwriteRollbackAndPartialWrite()throws Exception{
        Application app=RuntimeEnvironment.getApplication();
        Uri uri=Uri.parse("rtsp://rear.invalid/video");
        ProfileStore store=new ProfileStore(app,uri,768,432);
        assertTrue(store.commit(draft("A",0)));
        store=new ProfileStore(app,uri,768,432);
        assertEquals("A",store.current().pose);
        assertFalse(store.commit(null));assertEquals("A",store.current().pose);
        assertTrue(store.commit(draft("B",7)));
        store=new ProfileStore(app,uri,768,432);
        assertEquals(4,store.current().depth(277),.01);
        assertEquals("A",store.previous().pose);
        File record=app.getNoBackupFilesDir().listFiles((d,n)->n.endsWith("-0.bin"))[0];
        try(FileOutputStream partial=new FileOutputStream(record)){partial.write(32);}
        store=new ProfileStore(app,uri,768,432);
        assertEquals("B",store.current().pose);
        assertTrue(store.commit(store.previous()));
        assertEquals("A",new ProfileStore(app,uri,768,432).current().pose);
        assertEquals("B",store.previous().pose);
        assertNull(new ProfileStore(app,uri,1280,720).current());
        assertNull(new ProfileStore(app,Uri.parse("rtsp://rear.invalid/different"),768,432).current());
        assertFalse(store.commit(new Profile("rear","X",768,432,
            new double[][]{{3,320},{4,270},{5,240}},null)));
        assertEquals("A",store.current().pose);
        try(FileOutputStream broken=new FileOutputStream(record)){broken.write(1);}
        assertEquals("B",new ProfileStore(app,uri,768,432).current().pose);
        File other=new File(record.getPath().replace("-0.bin","-1.bin"));
        try(FileOutputStream broken=new FileOutputStream(other)){broken.write(1);}
        assertNull(new ProfileStore(app,uri,768,432).current());
    }
}
