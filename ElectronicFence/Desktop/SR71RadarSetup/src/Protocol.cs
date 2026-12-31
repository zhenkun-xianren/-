using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Threading;

namespace SR71 {
    sealed class CheckFailed : Exception {
        internal CheckFailed(string reason) : base(reason) {}
    }
    sealed class Frame {
        internal int Port, Id;
        internal byte[] Bytes;
        internal Frame(int port, int id, params byte[] bytes) { Port=port; Id=id; Bytes=bytes; }
        internal string Source {get{return "CAN"+(Port+1)+" / ID "+Protocol.Sensor(Id)+" (0x"+Id.ToString("X3")+")";}}
    }
    sealed class Radar {
        public int Id, Port, Output;
        public bool ReadOk, WriteOk;
        public string Version;
        public string Mode { get { return Output==1 ? "Object" : Output==0 ? "已关闭" : "Clusters"; } }
        public string Label { get { return "ID "+Id+"  ·  "+Mode+"  ·  CAN"+(Port+1); } }
        public bool Matches(int desired) { return Id==desired && Output==1; }
        public bool SameUnit(Radar r) { return r!=null && Port==r.Port && Version==r.Version; }
    }

    // SR71Radar 1.5.1 / Sr71Protocol.kt. These fields are contained within individual bytes.
    static class Protocol {
        // A power-up announcement on the base heartbeat address is not a
        // firmware version and is not evidence of a sensor with ID zero.
        internal static bool IsPowerOn(Frame f) {
            if(f.Id!=0x700 || f.Bytes.Length!=8)return false;
            foreach(byte b in f.Bytes)if(b!=0xAA)return false;
            return true;
        }
        internal static int Sensor(int id) {
            int group=id & 0x78f;
            return id>=0 && id<=0x7ff && (group==0x201 || group==0x700 || group==0x60a ||
                group==0x60b || group==0x404) ? ((id>>4)&7) : -1;
        }
        internal static Radar Decode(Frame f) {
            var d=f.Bytes;
            int id=Sensor(f.Id);
            if ((f.Id&0x78f)!=0x201 || id<0 || d.Length!=8 || (d[4]&7)!=id)
                throw new CheckFailed("收到的状态与雷达编号不一致。请确认只接了一台 SR71，再重新检测。");
            if ((d[6]&0xe0)!=0) throw new CheckFailed("雷达报告的速率与 500 kbit/s 不符。请核对设备，软件不会修改速率。");
            int output=(d[5]>>2)&3;
            if(output==3) throw new CheckFailed("无法识别雷达输出模式，请核对 SR71 固件版本。");
            return new Radar{ Id=id, Port=f.Port, Output=output, ReadOk=(d[0]&64)!=0, WriteOk=(d[0]&128)!=0 };
        }
        internal static Frame Changes(Radar current, int goal) {
            if (goal<1 || goal>4 || current.Id<0 || current.Id>7 || current.Output<0 || current.Output>2)
                throw new CheckFailed("编号或模式无效，已停止。");
            if (current.Matches(goal)) return null;
            byte[] data=new byte[8];
            data[0]=0x80; data[5]=0x80; // StoreInNVM valid + active
            if(current.Id!=goal) {data[0]|=2; data[4]=(byte)goal;}
            if(current.Output!=1) {data[0]|=8; data[4]|=8;} // OutputType = 1
            return new Frame(current.Port,0x200+current.Id*16,data);
        }
    }

    interface IBus : IDisposable {
        void Flush();
        IEnumerable<Frame> Poll();
        void SendOnce(Frame data);
        void EnsurePresent();
    }
    interface IClock { long Ms {get;} void Wait(); }
    sealed class WallClock : IClock {
        readonly Stopwatch timer=Stopwatch.StartNew();
        public long Ms {get{return timer.ElapsedMilliseconds;}}
        public void Wait(){ Thread.Sleep(25); }
    }

    // A new observation window is required on each side of a write and a power cycle.
    sealed class WindowRead {
        int stable;
        long first=-1, last=-1, started=-1;
        internal Frame Origin {get;private set;}
        internal Frame Announcement {get;private set;}
        string version;
        internal Radar State;
        internal void Push(Frame f, long now) {
            int id=Protocol.Sensor(f.Id);
            if(id<0) return;
            if(Announcement!=null && Announcement.Port!=f.Port)
                throw new CheckFailed("上电标记来自 CAN"+(Announcement.Port+1)+"，随后收到 "+f.Source+"。请检查是否连接了多个通道。");
            if(Protocol.IsPowerOn(f)) {
                if(Origin!=null || Announcement!=null)
                    throw new CheckFailed("检测过程中再次收到上电标记。请检查雷达供电和接线，等待稳定后重新检测。");
                Announcement=f;
                return;
            }
            if(Origin==null) {Origin=f;started=now;}
            else if(Origin.Port!=f.Port || Protocol.Sensor(Origin.Id)!=id) {
                string reason=Origin.Port!=f.Port?"多个 CAN 通道":"同一通道出现多个编号";
                throw new CheckFailed(reason+"。"+Origin.Source+" 和 "+f.Source+"。请检查接线，只接一台雷达和一个通道后重新检测。");
            }
            if(f.Id==0x700+id*16 && f.Bytes.Length>=3) {
                string v=String.Format("{0}.{1}.{2}", f.Bytes[0],f.Bytes[1],f.Bytes[2]);
                if(version!=null && version!=v) throw new CheckFailed("雷达版本发生变化。请检查是否接入多台设备。");
                version=v;
            }
            if(f.Id!=0x201+id*16) return;
            Radar r=Protocol.Decode(f);
            if(State==null || State.Output!=r.Output || State.ReadOk!=r.ReadOk || State.WriteOk!=r.WriteOk) {
                stable=1; first=now;
            } else if(now-first>=400) {stable++;}
            State=r;last=now;
        }
        // Only a short, one-way prefix is eligible. A second stable state, a
        // different firmware, or an unrelated ID is never a startup exception.
        internal bool CanStartTarget(Frame f,long now,Radar expected,int previousId) {
            if(Origin==null || now-started>1000 || stable>=2 || Origin.Port!=expected.Port ||
               f.Port!=expected.Port || Protocol.Sensor(f.Id)!=expected.Id)return false;
            int id=Protocol.Sensor(Origin.Id);
            return id!=expected.Id && (id==0 || id==previousId) && (version==null || version==expected.Version);
        }
        internal bool Sustained(long now) {
            return started>=0 && now-started>=2150 && first>=0 && last-first>=1500 && now-last<=1500;
        }
        internal Radar Complete() {
            if (stable<2 || version==null) return null;
            State.Version=version;
            return State;
        }
    }

    sealed class ConfigSession {
        readonly IBus bus;
        readonly IClock clock;
        readonly CancellationToken cancel;
        readonly Action<string,string> report;
        internal string BootNote {get;private set;}
        internal ConfigSession(IBus b,IClock c,CancellationToken token,Action<string,string> note) {
            bus=b; clock=c; cancel=token; report=note;
        }
        Radar Observe(int timeout, bool afterWrite, int goal, Radar reboot=null,int previousId=-1) {
            cancel.ThrowIfCancellationRequested();
            bus.EnsurePresent();
            bus.Flush();
            long start=clock.Ms;
            var read=new WindowRead();
            while(clock.Ms-start<timeout) {
                cancel.ThrowIfCancellationRequested();
                foreach(Frame f in bus.Poll()) {
                    long now=clock.Ms;
                    if(reboot!=null && Protocol.Sensor(f.Id)>=0) {
                        if(f.Port!=reboot.Port)
                            throw new CheckFailed("复验通道不同。断电前为 CAN"+(reboot.Port+1)+" / ID "+goal+"，上电后收到 "+f.Source+"。请检查接线和盒子通道。");
                        if(BootNote==null && read.CanStartTarget(f,now,reboot,previousId)) {
                            BootNote="启动时先收到 "+read.Origin.Source+"，随后稳定为 ID "+goal+"。";
                            read=new WindowRead(); // discard ALL earlier evidence, including the heartbeat
                        }
                    }
                    read.Push(f,now);
                }
                Radar r=read.Complete();
                if(r!=null && clock.Ms-start>=2150 && (reboot==null || read.Sustained(clock.Ms))) {
                    if(!afterWrite || (r.Matches(goal) && r.WriteOk)) {
                        bus.EnsurePresent();
                        if(reboot!=null && read.Announcement!=null)
                            BootNote="已识别上电标记，CAN"+(r.Port+1)+" 稳定读到 ID "+r.Id+"。";
                        return r;
                    }
                }
                clock.Wait();
            }
            if(read.State!=null && afterWrite && !read.State.WriteOk)
                throw new CheckFailed("雷达没有确认写入存储器。请保持供电并重新检测，勿连续写入。");
            if(afterWrite) throw new CheckFailed("新参数未得到确认。请检查供电、连接和当前编号，再重新检测。");
            throw new CheckFailed(read.State==null ? "未收到 SR71 状态。请检查雷达供电、CAN 高低线、终端电阻和 500K 速率。" :
                "缺少持续的状态或版本心跳。请检查 CAN 接线，确保没有其他程序占用盒子。");
        }
        internal Radar Detect() { return Observe(7200,false,0); }
        // The next write always performs a second scan, even when the UI has a current reading.
        internal Radar Configure(Radar preview,int goal,bool isolated) {
            if(!isolated) throw new CheckFailed("请先确认当前只接一台 SR71。");
            report("pre","正在再次核对编号和通信状态…");
            Radar r=Detect();
            if(!r.SameUnit(preview) || r.Id!=preview.Id || r.Output!=preview.Output)
                throw new CheckFailed("检测结果有变化。请确认当前雷达，再重新检测。");
            Frame command=Protocol.Changes(r,goal);
            if(command==null) {report("same","两项均正确，跳过写入。");return r;}
            if(!r.ReadOk) throw new CheckFailed("雷达报告存储读取异常。请给雷达重新上电后再检测。");
            cancel.ThrowIfCancellationRequested();
            bus.EnsurePresent();
            report("writing","正在写入编号和目标输出设置，暂时不要断电。");
            cancel.ThrowIfCancellationRequested();
            bus.SendOnce(command);
            // Ignore transitional reports queued at the old address. Never retransmit.
            long t=clock.Ms;
            while(clock.Ms-t<650) { cancel.ThrowIfCancellationRequested(); clock.Wait(); }
            Radar after=Observe(8500,true,goal);
            if(!after.SameUnit(r)) throw new CheckFailed("通道或版本已变化，无法确认写入结果。请重新检测。");
            return after;
        }

        internal Radar PowerCycle(Radar before,int goal,int previousId=-1) {
            BootNote=null;
            bus.Flush();
            long last=clock.Ms, started=last, check=last;
            while(clock.Ms-started<120000) {
                cancel.ThrowIfCancellationRequested();
                if(clock.Ms-check>=900) {bus.EnsurePresent();check=clock.Ms;}
                foreach(Frame f in bus.Poll()) {
                    if(Protocol.Sensor(f.Id)<0) continue;
                    if(Protocol.IsPowerOn(f) && f.Port==before.Port)
                        throw new CheckFailed("在断电确认前收到上电标记。请重新检测，等助手提示重新上电后再恢复雷达供电。");
                    if(Protocol.Sensor(f.Id)!=goal || f.Port!=before.Port)
                        throw new CheckFailed("等待断电时，原为 CAN"+(before.Port+1)+" / ID "+goal+"，又收到 "+f.Source+"。请检查接线，只给原雷达重新上电。");
                    last=clock.Ms;
                }
                if(clock.Ms-last>=3400) break;
                clock.Wait();
            }
            if(clock.Ms-last<3400) throw new CheckFailed("等待断电超时。未验证保存，可以重新检测。");
            bus.EnsurePresent();
            report("on","现在给同一台雷达重新上电，保持 USB 盒子连接。");
            Radar verified=Observe(90000,false,goal,before,previousId);
            if(!verified.SameUnit(before)) throw new CheckFailed("雷达版本或通道已变化，无法确认保存结果。");
            if(!verified.Matches(goal)) throw new CheckFailed("上电后读到 "+verified.Label+"，与预期 ID "+goal+" / Object 不符，请重新检测。");
            if(!verified.ReadOk || !verified.WriteOk)
                throw new CheckFailed("参数一致，但雷达未同时确认存储读写正常。请检查固件和存储状态。");
            return verified;
        }
    }
}
