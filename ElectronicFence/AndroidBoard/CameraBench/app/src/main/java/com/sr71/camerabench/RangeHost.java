package com.sr71.camerabench;

import com.sr71.link.DistanceWire;
import com.sr71.link.CalState;
import com.sr71.link.DistanceWire.Sample;
import java.io.*;
import java.net.*;
import java.util.function.*;

// Authenticated reads and calibration requests. No device-control interface.
final class RangeHost {
    private final DistanceWire wire;
    private final LongSupplier clock;
    private final Supplier<Sample> current;
    RangeHost(String code, LongSupplier clock, Supplier<Sample> current) {
        wire=new DistanceWire(code); this.clock=clock; this.current=current;
    }
    private Function<CalState.Command,CalState> controller;
    RangeHost calibration(Function<CalState.Command,CalState> callback){
        controller=callback;return this;
    }
    void serve(DatagramSocket socket, InetAddress gateway, boolean localTest) throws IOException {
        socket.setSoTimeout(300);
        DatagramPacket packet=new DatagramPacket(new byte[DistanceWire.MAX+1],DistanceWire.MAX+1);
        long next=0;
        while(!socket.isClosed()){
            long now=clock.getAsLong();
            if(gateway!=null && now>=next){
                DistanceWire.send(socket,gateway,DistanceWire.PHONE,wire.hello());
                next=now+1100;
            }
            try{
                String poll=DistanceWire.receive(socket,packet);
                InetAddress from=packet.getAddress();
                if(!from.isSiteLocalAddress() && !(localTest && from.isLoopbackAddress()))continue;
                if(packet.getPort()!=DistanceWire.PHONE) continue;
                String data=controller!=null&&poll.startsWith("RC2 ")?
                    wire.calibration(poll,controller):wire.answer(poll,current.get(),clock.getAsLong());
                if(data!=null)DistanceWire.send(socket,from,packet.getPort(),data);
            }catch(SocketTimeoutException timeout){ /* periodically announce */ }
        }
    }
}
