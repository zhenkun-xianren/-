package com.sr71.link;

import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

// Both apps use this file verbatim. ASCII, decimetres, no arbitrary text or media.
public final class DistanceWire {
    public static final int BOARD = 39861, PHONE = 39862, TTL = 2000;
    public static final int MAX = 192;
    private final SecretKeySpec key;
    private static final SecureRandom rng = new SecureRandom();

    public static final class Sample {
        public final String feed, state;
        public final int dm;
        public final boolean partial;
        public final long captured;
        public Sample(String feed, String state, int dm, boolean partial, long captured) {
            this.feed=feed; this.state=state; this.dm=dm; this.partial=partial; this.captured=captured;
            if (!("LIVE".equals(feed)||"REPLAY".equals(feed)||"IDLE".equals(feed)) ||
                    !state.matches("WAIT|CAL|VALUE|FAR|NONE|UNCERTAIN|STALE") ||
                    (state.equals("VALUE") ? dm < 30 || dm > 60 : dm != 0) ||
                    (feed.equals("IDLE") && !state.equals("WAIT")) ||
                    (partial && !state.equals("VALUE") && !state.equals("FAR")))
                throw new IllegalArgumentException("Invalid distance");
        }
        public static Sample empty(String feed,String state,long now){
            return new Sample(feed,state,0,false,now);
        }
        public boolean fresh(long now) {
            return now >= captured && now - captured < TTL;
        }
    }
    public DistanceWire(String pin) {
        if (!pin.matches("[0-9]{8}")) throw new IllegalArgumentException();
        key=new SecretKeySpec(pin.getBytes(StandardCharsets.US_ASCII),"HmacSHA256");
    }
    public static String pin(){
        return String.format(java.util.Locale.ROOT,"%08d",rng.nextInt(100000000));
    }
    private static String hex(byte[] raw) {
        String digits="0123456789abcdef";
        StringBuilder b=new StringBuilder(raw.length*2);
        for (byte x:raw) b.append(digits.charAt((x&255)>>>4)).append(digits.charAt(x&15));
        return b.toString();
    }
    private String signature(String body){
        try{
            Mac mac=Mac.getInstance("HmacSHA256");
            mac.init(key);
            return hex(mac.doFinal(body.getBytes(StandardCharsets.US_ASCII)));
        }catch(GeneralSecurityException e){throw new IllegalStateException(e);}
    }
    private String sign(String message){return message+" "+signature(message);}
    private String read(String packet) {
        int n=packet.length()-65;
        if(n<=0||packet.length()>MAX||packet.charAt(n)!=' ')return "";
        String body=packet.substring(0,n);
        return MessageDigest.isEqual(signature(body).getBytes(StandardCharsets.US_ASCII),
              packet.substring(n+1).getBytes(StandardCharsets.US_ASCII))?body:"";
    }
    public String hello(){return sign("RD1 HELLO");}
    public boolean matches(String message){return "RD1 HELLO".equals(read(message));}
    public static String nonce(){byte[] bytes=new byte[16]; rng.nextBytes(bytes); return hex(bytes);}
    public String request(String nonce){return sign("RD1 POLL "+nonce);}
    public String answer(String request,Sample s,long now){
        String body=read(request);
        if(!body.matches("RD1 POLL [0-9a-f]{32}"))return null;
        if (s.state.equals("WAIT")) s=Sample.empty(s.feed,"WAIT",now);
        else if(!s.fresh(now)) s=Sample.empty(s.feed,"STALE",now);
        return sign("RD1 DATA "+body.substring(9)+" "+s.feed+" "+s.state+" "+
            s.dm+" "+(s.partial?1:0)+" "+(now-s.captured));
    }
    public Sample decode(String packet,String nonce,long sent,long now){
        if (now<sent || now-sent>=TTL) return null;
        String[] f=read(packet).split(" ",-1);
        if (f.length!=8 || !f[0].equals("RD1") || !f[1].equals("DATA") ||
            !f[2].equals(nonce) || !f[6].matches("[01]"))return null;
        try{
            int age=Integer.parseInt(f[7]);
            if(age<0||age>=TTL)return null;
            Sample s=new Sample(f[3],f[4],Integer.parseInt(f[5]),"1".equals(f[6]),sent-age);
            return s.fresh(now) ? s : Sample.empty(s.feed,"STALE",now);
        }catch(IllegalArgumentException bad){return null;}
    }
    public static InetAddress address(String s) {
        if(!s.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}"))return null;
        try{
            String[] fields=s.split("\\.");
            byte[] a=new byte[4];
            for(int i=0;i<4;i++){
                int b=Integer.parseInt(fields[i]);
                if(b>255)return null;
                a[i]=(byte)b;
            }
            InetAddress ip=InetAddress.getByAddress(a);
            return ip.isSiteLocalAddress()?ip:null;
        }catch(UnknownHostException e){return null;}
    }
    public static void send(DatagramSocket socket, InetAddress address, int port, String value) throws IOException {
        byte[] bytes=value.getBytes(StandardCharsets.US_ASCII);
        socket.send(new DatagramPacket(bytes,bytes.length,address,port));
    }
    public static String receive(DatagramSocket s,DatagramPacket p)throws IOException {
        p.setLength(p.getData().length);s.receive(p);
        if(p.getLength()>MAX)return "";
        return new String(p.getData(),0,p.getLength(),StandardCharsets.US_ASCII);
    }
    public String query(String nonce,CalState.Command c){
        String args=c==null?"0000000000000000 GET 0":c.token+" "+c.op+" "+c.cm;
        return sign("RC2 "+nonce+" "+args);
    }
    public String calibration(String packet,java.util.function.Function<CalState.Command,CalState> handler){
        if(!packet.startsWith("RC2 "))return null;
        String[] f=read(packet).split(" ",-1);
        if(f.length!=5||!f[0].equals("RC2")||!f[1].matches("[0-9a-f]{32}"))return null;
        try{
            CalState.Command cmd=new CalState.Command(f[2],CalState.Op.valueOf(f[3]),Integer.parseInt(f[4]));
            CalState status=handler.apply(cmd);
            return status==null?null:sign("RS2 "+f[1]+" "+status.fields());
        }catch(IllegalArgumentException bad){return null;}
    }
    public CalState response(String payload,String nonce){
        String prefix="RS2 "+nonce+" ",body=read(payload);
        if(!body.startsWith(prefix))return null;
        try{return CalState.parse(body.substring(prefix.length()));}
        catch(IllegalArgumentException bad){return null;}
    }
}
