package com.sr71.camerabench;

import android.content.Context;
import android.net.*;
import android.os.SystemClock;
import com.sr71.link.DistanceWire;
import java.io.IOException;
import java.net.*;
import java.util.function.Consumer;

// Prefer wlan even when the camera Ethernet subnet is Android's default route.
final class PhoneShare implements AutoCloseable {
    private final ConnectivityManager manager;
    private volatile boolean closed;
    private volatile DatagramSocket active;
    final String code=DistanceWire.pin();
    volatile String address="";
    private final Consumer<String> state;
    PhoneShare(Context c,Consumer<String> state){
        manager=(ConnectivityManager)c.getSystemService(Context.CONNECTIVITY_SERVICE);
        this.state=state;
    }
    private static final class Wifi {
        final Network network;
        final InetAddress ip, gateway;
        Wifi(Network n,InetAddress ip,InetAddress gateway){
            this.network=n;this.ip=ip;this.gateway=gateway;
        }
    }
    @SuppressWarnings("deprecation")
    private Wifi wifi() throws SocketException {
        for(Network n:manager.getAllNetworks()){
            NetworkCapabilities caps=manager.getNetworkCapabilities(n);
            if(caps==null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))continue;
            LinkProperties lp=manager.getLinkProperties(n);
            if(lp==null)continue;
            InetAddress gateway=null;
            for(RouteInfo r:lp.getRoutes()){
                InetAddress g=r.getGateway();
                if(r.isDefaultRoute() && g instanceof Inet4Address && g.isSiteLocalAddress())gateway=g;
            }
            for(LinkAddress a:lp.getLinkAddresses()){
                InetAddress ip=a.getAddress();
                if(ip instanceof Inet4Address && ip.isSiteLocalAddress()) return new Wifi(n,ip,gateway);
            }
        }
        // Some industrial ROMs hide the secondary network from ConnectivityManager.
        for(java.util.Enumeration<NetworkInterface> list=NetworkInterface.getNetworkInterfaces();
                list!=null && list.hasMoreElements();){
            NetworkInterface iface=list.nextElement();
            if(!iface.isUp() || !iface.getName().startsWith("wlan"))continue;
            for(InterfaceAddress a:iface.getInterfaceAddresses()){
                InetAddress ip=a.getAddress();
                if(ip instanceof Inet4Address && ip.isSiteLocalAddress())return new Wifi(null,ip,null);
            }
        }
        return null;
    }
    void start(java.util.function.Supplier<DistanceWire.Sample> sample,
               java.util.function.Function<com.sr71.link.CalState.Command,com.sr71.link.CalState> commands){
        new Thread(()->{
            try{
                Wifi w=wifi();
                if(closed)return;
                if(w==null){state.accept("未找到 Wi-Fi，请先连接手机热点");return;}
                try(DatagramSocket s=new DatagramSocket(null)){
                    active=s;
                    if(closed)return;
                    if(w.network!=null)w.network.bindSocket(s);
                    s.bind(new InetSocketAddress(w.ip,DistanceWire.BOARD));
                    if(closed)return;
                    address=w.ip.getHostAddress();
                    state.accept("");
                    new RangeHost(code,SystemClock::elapsedRealtime,sample).calibration(commands).serve(s,w.gateway,false);
                }
            }catch(IOException|RuntimeException ex){
                if(!closed)state.accept("距离共享已中断，请检查 Wi-Fi 后重新开启");
            }
        },"RearDistance").start();
    }
    public void close(){
        closed=true;
        DatagramSocket s=active;
        if(s!=null)s.close();
    }
}
