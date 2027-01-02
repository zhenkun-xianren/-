package com.sr71.distance;

import com.sr71.link.DistanceWire;
import com.sr71.link.CalState;
import com.sr71.link.DistanceWire.Sample;
import java.net.*;
import java.io.*;
import java.util.function.*;

// This phone normally owns the hotspot. No active Wi-Fi client network is required.
final class DistanceClient implements AutoCloseable {
    private final LongSupplier clock;
    private final InetAddress manual;
    private final DistanceWire wire;
    private volatile DatagramSocket active;
    private volatile boolean closed;
    private volatile Consumer<CalState> control;
    private volatile CalState.Command pending;
    private volatile long deadline;
    void watch(Consumer<CalState> callback){pending=null;control=callback;}
    void send(CalState.Command cmd){deadline=clock.getAsLong()+1800;pending=cmd;}

    DistanceClient(String code,InetAddress manual,LongSupplier clock){
        this.manual=manual; this.clock=clock; wire=new DistanceWire(code);
    }
    void listen(Consumer<Sample> update) throws IOException {
        try(DatagramSocket socket=new DatagramSocket(null)){
            active=socket;
            if(closed)return;
            socket.bind(new InetSocketAddress(DistanceWire.PHONE));
            socket.setSoTimeout(80);
            DatagramPacket p=new DatagramPacket(new byte[DistanceWire.MAX+1],DistanceWire.MAX+1);
            InetAddress address=manual;
            String nonce=null,calNonce=null;
            long calSent=0;
            long sent=0,seen=0,next=0;
            while(!closed){
                long now=clock.getAsLong();
                if(address!=null && manual==null && now-seen>=DistanceWire.TTL){
                    address=null;nonce=null;calNonce=null;pending=null;
                }
                if(nonce!=null && now-sent>=700)nonce=null;
                if(address!=null && nonce==null && now>=next){
                    nonce=DistanceWire.nonce();
                    sent=now;next=now+200;
                    DistanceWire.send(socket,address,DistanceWire.BOARD,wire.request(nonce));
                    if(control!=null && (calNonce==null||now-calSent>650)){
                        calNonce=DistanceWire.nonce();calSent=now;
                        CalState.Command outgoing=pending;
                        DistanceWire.send(socket,address,DistanceWire.BOARD,
                            wire.query(calNonce,now<deadline?outgoing:null));
                    }
                }
                try{
                    String packet=DistanceWire.receive(socket,p);
                    InetAddress from=p.getAddress();
                    if(p.getPort()!=DistanceWire.BOARD)continue;
                    now=clock.getAsLong();
                    if(address==null){
                        if(!from.isSiteLocalAddress()||!wire.matches(packet))continue;
                        address=from;seen=now;next=0;continue;
                    }
                    if(!address.equals(from))continue;
                    if(calNonce!=null&&packet.startsWith("RS2 ")){
                        Consumer<CalState> receiver=control;
                        CalState reply=wire.response(packet,calNonce);
                        if(reply!=null&&receiver!=null&&now-calSent<900){
                            calNonce=null;
                            CalState.Command sentCommand=pending;
                            if(sentCommand!=null && !sentCommand.token.equals(reply.token) &&
                                  sentCommand==pending)pending=null;
                            receiver.accept(reply);
                        }
                        continue;
                    }
                    if(nonce==null)continue;
                    Sample s=wire.decode(packet,nonce,sent,now);
                    if(s!=null){seen=now;nonce=null;update.accept(s);}
                }catch(SocketTimeoutException ignored){ /* check again */ }
            }
        }
    }
    public void close(){
        closed=true;
        DatagramSocket s=active;
        if(s!=null)s.close();
    }
}
