package com.sr71.distance;

import com.sr71.camerabench.DistanceFixture;
import com.sr71.link.DistanceWire;
import com.sr71.link.CalState;
import com.sr71.link.CalState.*;
import com.sr71.link.DistanceWire.Sample;
import java.net.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class LinkTest {
    static long now(){return System.nanoTime()/1000000;}
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    static Sample await(BlockingQueue<Sample> entries,String state)throws Exception{
        long end=now()+3600;
        while(now()<end){
            Sample s=entries.poll(200,TimeUnit.MILLISECONDS);
            if(s!=null && s.state.equals(state))return s;
        }
        throw new AssertionError("Missing "+state);
    }
    static CalState next(BlockingQueue<CalState> q,String previous)throws Exception{
        long end=now()+4000;
        while(now()<end){
            CalState reply=q.poll(200,TimeUnit.MILLISECONDS);
            if(reply!=null && !reply.token.equals(previous))return reply;
        }
        throw new AssertionError("No calibration acknowledgement");
    }
    static void calibrate(DistanceClient client)throws Exception{
        BlockingQueue<CalState> status=new LinkedBlockingQueue<>();
        client.watch(status::offer);
        CalState s=next(status,"");check(s.phase==Phase.READY);
        client.send(new Command(s.token,Op.START,0));s=next(status,s.token);
        for(int i=0;i<5;i++){
            check(s.phase==Phase.STEP && s.step==i);
            client.send(new Command(s.token,Op.SNAP,i==4?170:200));
            s=next(status,s.token);
        }
        check(s.phase==Phase.REVIEW&&s.first==200&&s.second==170);
        client.send(new Command(s.token,Op.SAVE,0));s=next(status,s.token);
        check(s.phase==Phase.SAVED);
        client.watch(null);
        System.out.println("Calibration request, five samples, review, commit and ACK passed");
    }
    public static void main(String[] args)throws Exception{
        InetAddress local=InetAddress.getByAddress(new byte[]{127,0,0,1});
        if(args.length>0){
            local=DistanceWire.address(args[0]);
            check(local!=null && NetworkInterface.getByInetAddress(local)!=null);
            System.out.println("Automatic discovery via local host only");
        }
        String code=DistanceWire.pin();
        BlockingQueue<Sample> inbox=new LinkedBlockingQueue<>();
        AtomicReference<Sample> frame=new AtomicReference<>(Sample.empty("IDLE","WAIT",0));
        ExecutorService pool=Executors.newFixedThreadPool(2);
        try(DatagramSocket server=new DatagramSocket(DistanceWire.BOARD,local)){
            Future<?> serving=pool.submit(()->{
                try{DistanceFixture.serve(code,server,LinkTest::now,frame::get);}
                catch(Exception e){if(!server.isClosed())throw new RuntimeException(e);}
            });
            String other=(code.startsWith("0")?"1":"0")+code.substring(1);
            for(String pin:new String[]{other,code}){
                try(DistanceClient phone=new DistanceClient(pin,local.isLoopbackAddress()?local:null,LinkTest::now)){
                    Future<?> listening=pool.submit(()->{
                        try{phone.listen(inbox::add);}catch(SocketException closed){}
                        catch(Exception e){throw new RuntimeException(e);}
                    });
                    if(pin.equals(other)){
                        check(inbox.poll(950,TimeUnit.MILLISECONDS)==null&&!listening.isDone());
                        System.out.println("Wrong code rejected");
                    }else{
                        check(await(inbox,"WAIT").dm==0);
                        frame.set(DistanceFixture.frame(now(),false));
                        Sample s=await(inbox,"VALUE");
                        check(s.dm==40 && s.feed.equals("REPLAY"));
                        System.out.println("Replay: two people -> nearest 4.0 m");
                        check(await(inbox,"STALE").dm==0);
                        System.out.println("Stale frame cleared");
                        frame.set(Sample.empty("LIVE","CAL",now()));
                        check(await(inbox,"CAL").dm==0);
                        frame.set(DistanceFixture.frame(now(),true));
                        s=await(inbox,"VALUE");
                        check(s.dm==40 && s.feed.equals("LIVE"));
                        frame.set(Sample.empty("LIVE","NONE",now()));
                        check(await(inbox,"NONE").dm==0);
                        System.out.println("Calibration, resume, live and clear passed");
                        calibrate(phone);
                    }
                    phone.close();listening.get(2,TimeUnit.SECONDS);
                }
            }
            server.close();serving.get(2,TimeUnit.SECONDS);
        }finally{pool.shutdownNow();}
    }
}
