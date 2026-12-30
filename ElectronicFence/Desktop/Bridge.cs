using System;
using System.Net;
using System.Net.Sockets;
using System.Threading;
using System.Diagnostics;
using System.IO;
using System.Text;

internal sealed class Bridge : IDisposable {
    public readonly Stopwatch Clock=Stopwatch.StartNew();
    public readonly string Code=Wire.NewCode();
    public volatile bool Active=true;
    public volatile int Scene;
    public volatile string SourceState="等待数据源", PhoneState="等待手机连接";
    public volatile bool Paired;
    public volatile bool Failed;
    private readonly TcpListener listener;
    internal readonly HotspotLink Auto;
    private volatile TcpClient phone,board;
    private readonly object gate=new object();
    private byte[] last=new byte[9];
    private long lastAt;
    private readonly int mode;
    private readonly IPAddress upstream;
    private readonly string boardCode;
    public Bridge(IPAddress bind,int source,int scene,IPAddress host,string pin) {
        mode=source;Scene=scene;upstream=host;boardCode=pin;
        if(bind!=null && !Wire.Private(bind)) throw new ArgumentException("请选择电脑热点地址");
        if(mode==1 && (host==null || !Wire.Private(host) || host.Equals(bind) ||
            !System.Text.RegularExpressions.Regex.IsMatch(pin,"^[0-9]{8}$")))
            throw new ArgumentException("请检查安卓板局域网地址及 8 位连接码");
        if(bind==null){
            Auto=new HotspotLink();
            Start(delegate{Auto.Run(this);});
        }else{
            listener=new TcpListener(bind,Wire.Port);
            listener.Start(2);
            Start(Serve);
        }
        Start(Pump);
    }
    internal static void Start(ThreadStart work) {new Thread(work){IsBackground=true}.Start();}
    public void Publish(byte[] b) { lock(gate){last=b;lastAt=Clock.ElapsedMilliseconds;} }
    public byte[] Latest() {
        lock(gate){
            if(Clock.ElapsedMilliseconds-lastAt<1200) return last;
            var empty=new byte[9];empty[0]=last[0];return empty;
        }
    }
    private void Pump(){
        try {
            if(mode==0) {
                SourceState="模拟数据 · 非实测";
                int tick=0;
                while(Active){Publish(Scenarios.Get(Scene,tick++));Thread.Sleep(100);}
            } else if(mode==1) {
                while(Active){
                    try {
                        using(var c=new TcpClient()){
                            board=c;
                            c.ReceiveTimeout=2000; c.SendTimeout=2000;
                            var connect=c.BeginConnect(upstream,Wire.Port,null,null);
                            using(var handle=connect.AsyncWaitHandle)
                                if(!handle.WaitOne(2500)) throw new IOException("安卓板连接超时");
                            c.EndConnect(connect);
                            var stream=c.GetStream();
                            Wire.Login(stream,boardCode);
                            SourceState="安卓板已连接";
                            while(Active) Publish(Wire.Packet(stream));
                        }
                    } catch(Exception ex) {
                        Publish(new byte[9]);
                        SourceState=(ex is InvalidDataException?ex.Message:"安卓板未连接")+" · 重试中";
                        Thread.Sleep(2100);
                    } finally {board=null;}
                }
            } else UsbCan.Run(this,mode==4?3u:4u,mode==3?1u:0u);
        } catch(Exception e) {
            SourceState=e is DllNotFoundException ? "缺少匹配的 ControlCAN.dll 或依赖" : e.Message;
            Failed=true;
            Publish(new byte[9]);
        }
    }
    private void Serve() {
        while(Active){
            try {
                using(var client=listener.AcceptTcpClient()){
                    phone=client;
                    if(!Active || !Wire.Private(((IPEndPoint)client.Client.RemoteEndPoint).Address)) continue;
                    client.NoDelay=true;client.ReceiveTimeout=2500;client.SendTimeout=1500;
                    var stream=client.GetStream();
                    if(!Wire.Accept(stream,Code)){
                        PhoneState="连接码错误"; Thread.Sleep(1200); continue;
                    }
                    Paired=true;PhoneState="手机已连接";
                    while(Active){Wire.Send(stream,Latest());Thread.Sleep(100);}
                }
            } catch(Exception) {
                if(Active){PhoneState="手机已断开 · 等待连接";Thread.Sleep(200);}
            } finally {Paired=false; phone=null;}
        }
    }
    public void Dispose(){
        Active=false;if(listener!=null)listener.Stop();if(Auto!=null)Auto.Dispose();
        var a=phone;var b=board;
        if(a!=null) a.Close();if(b!=null)b.Close();
    }
}

// Fixed file only, temporary download, at most thirty minutes. Does not list or serve any directory.
internal sealed class ApkShare : IDisposable {
    readonly TcpListener listener;
    readonly byte[] bytes;
    volatile bool active=true;
    readonly Stopwatch clock=Stopwatch.StartNew();
    public string Url,State;
    public bool Active {get{return active;}}
    public ApkShare(IPAddress bind, IPAddress allowedPhone=null){
        if(!Wire.Private(bind)) throw new ArgumentException("请选择电脑热点地址");
        bytes=File.ReadAllBytes(Path.Combine(AppDomain.CurrentDomain.BaseDirectory,"RadarView.apk"));
        string path="/"+Wire.NewCode()+".apk";
        listener=new TcpListener(bind,38772);
        listener.Start(2);
        Url="http://"+bind+":38772"+path; State=Url;
        Bridge.Start(delegate(){
            try{
                while(active && clock.Elapsed.TotalSeconds < 1800) {
                    if(!listener.Pending()){Thread.Sleep(100);continue;}
                    try{
                        using(TcpClient c=listener.AcceptTcpClient()){
                            var peer=((IPEndPoint)c.Client.RemoteEndPoint).Address;
                            if(!Wire.Private(peer) || (allowedPhone!=null && !peer.Equals(allowedPhone) && !peer.Equals(bind)))continue;
                            c.ReceiveTimeout=1800;c.SendTimeout=4500;
                            var stream=c.GetStream();
                            StringBuilder req=new StringBuilder();
                            for(int i=0;i<4096;i++){
                                int v=stream.ReadByte();
                                if(v<0 || v=='\n')break;
                                req.Append((char)v);
                            }
                            // Drain HTTP headers before closing the connection after the response.
                            int line=0;
                            bool complete=false;
                            for(int i=0;i<8192;i++){
                                int next=stream.ReadByte();
                                if(next<0)break;
                                if(next=='\n'){
                                    if(line==0){complete=true;break;}
                                    line=0;
                                }else if(next!='\r')line++;
                            }
                            bool head=req.ToString().StartsWith("HEAD "+path+" HTTP/",StringComparison.Ordinal);
                            if(!complete || (!head && !req.ToString().StartsWith("GET "+path+" HTTP/",StringComparison.Ordinal))){
                                Wire.Send(stream,Encoding.ASCII.GetBytes("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"));
                                continue;
                            }
                            Wire.Send(stream,Encoding.ASCII.GetBytes("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.android.package-archive\r\nContent-Disposition: attachment; filename=RadarView.apk\r\nCache-Control: no-store\r\nContent-Length: "+bytes.Length+"\r\nConnection: close\r\n\r\n"));
                            if(!head)Wire.Send(stream,bytes);
                            c.Client.Shutdown(SocketShutdown.Send);
                            if(!head)State="安装包已发送";
                        }
                    }catch(IOException){}catch(SocketException){}
                }
                State="临时下载已关闭";
            }catch(Exception){State="临时下载已关闭";}
            finally {Dispose();}
        });
    }
    public void Dispose(){active=false;listener.Stop();}
}
