using System;
using System.Net;
using System.Net.Sockets;
using System.IO;
using System.Threading;

class TestServer {
    static void Check(bool pass) { if(!pass)throw new Exception("Telemetry check failed"); }
    static void UnitTest(){
        var bank=new FrameBank();
        var head=new byte[]{2,0,1,0,0,0,0,0};
        var data=new byte[8];
        bank.Can(0x61a,head,0);
        bank.Can(0x61b,data,1);
        bank.Can(0x61b,data,2);
        Check(bank.Snapshot(2,false)[2]==0);
        data[0]=1;
        bank.Can(0x61b,data,3);
        Check(bank.Snapshot(3,false)[5]==2);
        Check(bank.Snapshot(1300,false)[2]==0);
        bank.Can(0x61a,new byte[]{0,0,2,0,0,0,0,0},1310);
        var empty=bank.Snapshot(1311,false);
        Check(empty[2]==1 && empty[5]==0);
        bank.Can(0x61a,head,1500); bank.Can(0x61b,data,2200);
        data[0]=2;bank.Can(0x61b,data,2201);
        Check(bank.Snapshot(2600,false)[2]==0);
        for(int scene=0;scene<4;scene++){
            for(int i=0;i<Scenarios.Frames;i++){
                byte[] raw=Scenarios.Get(scene,i);
                byte[] copy=Wire.Packet(new MemoryStream(raw));
                Check(raw[0]==1 && Convert.ToBase64String(copy)==Convert.ToBase64String(raw));
            }
        }
        Console.WriteLine("PASS: frame assembly, duplicate, timeout, empty, partial, 480 simulation frames.");
    }
    static int Main(string[] args) {
        UnitTest();
        if(args.Length==2 && args[0]=="export"){
            Directory.CreateDirectory(args[1]);
            for(int scene=0;scene<4;scene++) using(var f=File.Create(Path.Combine(args[1],"scene"+scene+".sr71")))
                for(int i=0;i<Scenarios.Frames;i++)Wire.Send(f,Scenarios.Get(scene,i));
            return 0;
        }
        if(args.Length!=1)return 0;
        var listener=new TcpListener(IPAddress.Loopback,0);
        listener.Start(1);
        try {
            File.WriteAllText(args[0],((IPEndPoint)listener.LocalEndpoint).Port.ToString());
            for(int i=0;!listener.Pending();i++){
                if(i>=1800)return 1;
                Thread.Sleep(100);
            }
            using(var c=listener.AcceptTcpClient()) {
                c.ReceiveTimeout=5000;
                var stream=c.GetStream();
                Check(Wire.Accept(stream,"12345678"));
                Wire.Send(stream,Scenarios.Get(0,0));
                Wire.Send(stream,Scenarios.Get(1,1));
                Wire.Send(stream,Scenarios.Get(3,2));
                Console.WriteLine("PASS: HMAC login and loopback transfer.");
            }
        }finally{listener.Stop();}
        return 0;
    }
}
