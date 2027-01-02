package com.sr71.camerabench;

import java.net.*;
import java.util.*;
import java.util.function.*;
import com.sr71.link.DistanceWire;
import com.sr71.link.DistanceWire.Sample;

// Cross-project harness. No packets address any other host. Not included in the APK.
public final class DistanceFixture {
    public static Sample frame(long t,boolean live) {
        Profile p=new Profile("cam","test",768,432,new double[][]{{3,320},{4,270},{5,240}},
                new double[]{4,384,144,2,624,2});
        List<Box> boxes=Arrays.asList(new Box(100,60,188,270,.89),new Box(340,60,428,270,.86));
        return DistanceReading.measure(p,new Presence(p,5).step(1,new int[768*432],boxes),live,t);
    }
    public static void serve(String pin,DatagramSocket s,LongSupplier now,Supplier<Sample> sample)throws Exception{
        InetAddress self=s.getLocalAddress();
        if(NetworkInterface.getByInetAddress(self)==null)throw new AssertionError();
        boolean loopback=self.isLoopbackAddress();
        new RangeHost(pin,now,sample).serve(s,loopback?null:self,loopback);
    }
}
