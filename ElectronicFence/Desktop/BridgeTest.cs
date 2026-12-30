#if TEST_LOOPBACK
using System;
using System.Net;
using System.Net.Sockets;
using System.Threading;
using System.IO;
using System.Text;
using System.Linq;

internal static class BridgeTest {
    static void Require(bool ok,string detail){if(!ok)throw new Exception(detail);}
    static TcpClient Connect(IPAddress ip) {
        var c = new TcpClient();
        c.Connect(ip,Wire.Port);c.ReceiveTimeout=5000;return c;
    }
    static byte[] Http(string path){
        using(var c=new TcpClient()){
            c.Connect(IPAddress.Loopback,38772);
            c.ReceiveTimeout=5000;
            var s=c.GetStream();
            Wire.Send(s,Encoding.ASCII.GetBytes("GET "+path+" HTTP/1.1\r\nHost: localhost\r\nUser-Agent: test\r\n\r\n"));
            using(var payload=new MemoryStream()){s.CopyTo(payload);return payload.ToArray();}
        }
    }
    public static void Main(string[] args){
        if(args.Length==3 && args[0]=="--auto"){
            HotspotLink.TestPort=int.Parse(args[1]);
            HotspotLink.TestFolder=args[2];
            using(var bridge=new Bridge(null,0,0,null,null)){
                Console.WriteLine(bridge.Code);
                Console.Out.Flush();
                Console.ReadLine();
            }
            return;
        }
        var ip=IPAddress.Loopback;
        Require(!Wire.Private(IPAddress.Parse("192.168.1.1")),"loopback only");
        using(var bridge=new Bridge(ip,0,0,null,null)){
            using(var client=Connect(ip)){
                bool rejected=false;
                try{Wire.Login(client.GetStream(),"00000000");}
                catch(InvalidDataException){rejected=true;}
                Require(rejected,"bad code accepted");
            }
            using(var client=Connect(ip)){
                var s=client.GetStream();Wire.Login(s,bridge.Code);
                foreach(int scene in new[]{0,1,2,3}){
                    bridge.Scene=scene;
                    int total=new[]{5,0,4,0}[scene];
                    bool match=false;
                    for(int i=0;i<15;i++){
                        var b=Wire.Packet(s);
                        if (b[0]!=1) continue;
                        match=scene==3?b.Length==9:Wire.Summary(b).EndsWith("  "+total);
                        if(match)break;
                    }
                    Require(match,"scene "+scene);
                }
            }
        }
        Console.WriteLine("PASS: production bridge loopback, bad code rejected, four scene changes.");
        string apk=Path.Combine(AppDomain.CurrentDomain.BaseDirectory,"RadarView.apk");
        if(File.Exists(apk)){
            using(var share=new ApkShare(ip)){
                Require(Encoding.ASCII.GetString(Http("/wrong")).StartsWith("HTTP/1.1 404"),"wrong path");
                var result=Http(new Uri(share.Url).AbsolutePath);
                int idx=Encoding.ASCII.GetString(result,0,Math.Min(500,result.Length)).IndexOf("\r\n\r\n");
                Require(idx>0 && result.Skip(idx+4).SequenceEqual(File.ReadAllBytes(apk)),"APK mismatch");
            }
            Console.WriteLine("PASS: local file delivery, wrong URL rejected, APK identical.");
        }
    }
}
#endif
