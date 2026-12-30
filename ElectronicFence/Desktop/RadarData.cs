using System;
using System.IO;
using System.Collections.Generic;
using System.Diagnostics;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Threading;

// SR71 standard CAN identifiers: 0x60A + (id << 4), 0x60B + (id << 4).
// No control messages, commands or video on this connection.
internal sealed class FrameBank {
    private sealed class Channel {
        internal int Expected = -1, Pending, Sequence = -1;
        internal long Updated, Started;
        internal readonly Dictionary<byte,byte[]> Working = new Dictionary<byte,byte[]>();
        internal byte[][] Targets = new byte[0][];
    }
    readonly Channel[] channels = new Channel[8];
    internal FrameBank() { for (int i=0; i<8; i++) channels[i]=new Channel(); }

    internal void Can(int id, byte[] data, long ms) {
        if (data.Length != 8) return;
        int type = id & ~0x70, sid = (id >> 4) & 7;
        if (type != 0x60a && type != 0x60b) return;
        lock(channels) {
            Channel c=channels[sid];
            if (type == 0x60a) {
                c.Working.Clear();
                c.Expected = data[0];
                c.Pending = data[1]*256 + data[2];
                c.Started = ms;
            } else {
                if (c.Expected < 1 || ms - c.Started > 500) return;
                c.Working[data[0]]=(byte[])data.Clone();
            }
            if (c.Working.Count == c.Expected) {
                if (c.Sequence != c.Pending) {
                    c.Sequence = c.Pending;
                    c.Updated = ms;
                    c.Targets = new List<byte[]>(c.Working.Values).ToArray();
                }
                c.Expected = -1;
            }
        }
    }

    internal byte[] Snapshot(long ms, bool simulation) {
        lock(channels) using (MemoryStream stream=new MemoryStream()) {
            stream.WriteByte((byte)(simulation ? 1 : 0));
            foreach (Channel c in channels) {
                if (c.Sequence < 0 || ms - c.Updated >= 1200) { stream.WriteByte(0); continue; }
                stream.WriteByte(1);
                stream.WriteByte((byte)(c.Sequence >> 8));
                stream.WriteByte((byte)c.Sequence);
                stream.WriteByte((byte)c.Targets.Length);
                foreach (byte[] t in c.Targets) stream.Write(t,0,8);
            }
            return stream.ToArray();
        }
    }
}

internal static class Scenarios {
    internal const int Frames = 120;
    static byte[] Point(int id, double x, double y, double vx, double vy) {
        int lon=(int)Math.Round((y+500)*10), lat=(int)Math.Round((x+102.4)*10);
        int v=(int)Math.Round((vy+128)*4), u=(int)Math.Round((vx+64)*4);
        int state=Math.Abs(vx)>Math.Abs(vy)?3:vy<0?1:vy>0?2:0;
        return new byte[] {(byte)id,(byte)(lon>>5),(byte)((lon<<3)|(lat>>8)),(byte)lat,
            (byte)(v>>2),(byte)((v<<6)|(u>>3)),(byte)((u<<5)|state),128};
    }
    static void Channel(FrameBank bank,int sensor,int seq,params byte[][] targets) {
        int channel=sensor<<4;
        bank.Can(0x60A+channel,new byte[]{(byte)targets.Length,(byte)(seq>>8),(byte)seq,0,0,0,0,0},0);
        foreach (var t in targets) bank.Can(0x60B+channel,t,0);
    }
    // The demo uses the same measurement counter, Motorola signals and cycle assembler as USB-CAN.
    internal static byte[] Get(int scene,int tick) {
        var bank=new FrameBank();
        double a=2*Math.PI*(tick%Frames)/Frames;
        if (scene==0) {
            Channel(bank,1,tick,Point(7,-1.4+2*Math.Sin(a),6.5-1.5*Math.Cos(a),1.047*Math.Cos(a),.785*Math.Sin(a)),
                    Point(3,5.4,7.8,0,0),Point(12,-5.9,7.1,0,0));
            Channel(bank,2,tick,Point(1,.6,5.8,0,0));
            Channel(bank,3,tick);
            Channel(bank,4,tick,Point(2,-2.5,4.8,0,0));
        } else if (scene==1) {
            for (int s=1;s<=4;s++) Channel(bank,s,tick);
        } else if (scene==2) {
            Channel(bank,1,tick,Point(2,1.2,8.1,0,0));
            Channel(bank,2,tick,Point(9,1.6*Math.Cos(a),4.2+1.6*Math.Sin(a),-.84*Math.Sin(a),.84*Math.Cos(a)));
            Channel(bank,3,tick,Point(5,1+2*Math.Sin(a),6.8-1.3*Math.Cos(a),1.05*Math.Cos(a),.68*Math.Sin(a)));
            Channel(bank,4,tick,Point(4,4*Math.Sin(2*a),9-2.4*Math.Cos(2*a),4.19*Math.Cos(2*a),2.51*Math.Sin(2*a)));
        } else if (scene!=3) throw new ArgumentException("Unknown scene");
        return bank.Snapshot(0,true);
    }
}

internal static class Wire {
    internal const int Port=38771;
    internal static bool Private(IPAddress ip) {
#if TEST_LOOPBACK
        return IPAddress.IsLoopback(ip);
#else
        byte[] a=ip.GetAddressBytes();
        return a.Length==4 && (a[0]==10 || (a[0]==172 && a[1]>=16 && a[1]<=31) || (a[0]==192 && a[1]==168));
#endif
    }
    internal static string NewCode() {
        var bytes=new byte[4];
        using (var rng=RandomNumberGenerator.Create()) rng.GetBytes(bytes);
        return (10000000+BitConverter.ToUInt32(bytes,0)%90000000).ToString();
    }
    internal static byte[] Read(Stream stream, int count) {
        byte[] b=new byte[count]; int pos=0;
        while(pos<count) {
            int n=stream.Read(b,pos,count-pos);
            if(n<=0) throw new EndOfStreamException();
            pos+=n;
        }
        return b;
    }
    static byte[] Sign(byte[] nonce,string code) {
        using (var h=new HMACSHA256(Encoding.ASCII.GetBytes(code))) return h.ComputeHash(nonce);
    }
    internal static void Send(Stream stream,byte[] bytes) { stream.Write(bytes,0,bytes.Length); }
    internal static bool Accept(Stream stream,string code) {
        byte[] nonce=new byte[16];
        using (var rng=RandomNumberGenerator.Create()) rng.GetBytes(nonce);
        Send(stream,nonce);
        var expected=Sign(nonce,code); var answer=Read(stream,32);
        int diff=0;
        for(int i=0;i<32;i++) diff|=expected[i]^answer[i];
        stream.WriteByte(diff==0?(byte)0x71:(byte)0);
        return diff==0;
    }
    internal static void Login(Stream stream,string code) {
        Send(stream,Sign(Read(stream,16),code));
        if(stream.ReadByte()!=0x71) throw new InvalidDataException("安卓板连接码不正确");
    }
    internal static byte[] Packet(Stream stream) {
        using(var b=new MemoryStream()) {
            int mode=stream.ReadByte();
            if(mode!=0 && mode!=1) throw new InvalidDataException("数据源断开");
            b.WriteByte((byte)mode);
            for(int i=0;i<8;i++){
                int status=stream.ReadByte();
                if(status!=0 && status!=1) throw new InvalidDataException("通道数据中断");
                b.WriteByte((byte)status);
                if(status==1) {
                    byte[] head=Read(stream,3);Send(b,head);
                    Send(b,Read(stream,head[2]*8));
                }
            }
            return b.ToArray();
        }
    }
    internal static string Summary(byte[] b) {
        int p=1, count=0;var ids=new List<string>();
        for(int i=0;i<8;i++) if (b[p++]==1){
            ids.Add(i.ToString()); int n=b[p+2];count+=n;p+=3+8*n;
        }
        return ids.Count==0?"无有效雷达帧":("在线 ID  "+string.Join(" · ",ids.ToArray())+"      目标  "+count);
    }
}
