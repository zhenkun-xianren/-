using System;
using System.IO;
using System.Collections.Generic;
using System.Threading;
using System.Windows;
using System.Windows.Threading;
namespace SR71 {
    sealed class Fake:IClock,IBus {
        public long Ms {get;private set;}
        public int Id,Mode,Port,Count;
        public bool conflict,secondPort,stale,onlyBeat,noBeat,noWrite,skipAck,skipRead,holdPower,cut,wrongFirmware,dropMode,revertId;
        public long changeAt=-1;
        public Func<long,IEnumerable<Frame>> bootFrames;
        public long stopAfterBoot=-1;
        public Frame command;
        public void Wait(){Ms+=25;}
        public void EnsurePresent(){if(cut && Ms>=4500)throw new CheckFailed("USB-CAN 盒子已断开");}
        public void Flush(){}
        public void Dispose(){}
        public void SendOnce(Frame f) {
            if(++Count>1)throw new Exception("Duplicate write");
            if(f.Id!=0x200+16*Id || f.Port!=Port) throw new Exception("Wrong address");
            command=f;
            if(noWrite)return;
            if((f.Bytes[0]&2)!=0)Id=f.Bytes[4]&7;
            if((f.Bytes[0]&8)!=0)Mode=(f.Bytes[4]>>3)&3;
        }
        public IEnumerable<Frame> Poll(){
            long delta=changeAt<0 ? -1 : Ms-changeAt;
            if(!holdPower && delta>=0 && delta<5100)yield break;
            if(delta>=5100 && bootFrames!=null)
                foreach(var frame in bootFrames(delta-5100))yield return frame;
            if(stopAfterBoot>=0 && delta>=5100+stopAfterBoot)yield break;
            if(Ms%500!=0 || stale && Ms!=0)yield break;
            int id=delta>=5100 && revertId?0:Id;
            if(!noBeat)yield return new Frame(Port,0x700+16*id,1,3,(byte)(wrongFirmware&&delta>=5100?8:7));
            if(conflict) yield return new Frame(Port,0x700+16*((id+1)%8),1,3,7);
            if(secondPort) yield return new Frame(1-Port,0x60a+16*id,0,0,0,0);
            if(!onlyBeat)yield return new Frame(Port,0x201+16*id,(byte)((skipRead?0:64)|(skipAck?0:128)),0,0,0,(byte)id,(byte)((delta>=5100&&dropMode?0:Mode)<<2),0,0);
        }
        public ConfigSession Session() {return new ConfigSession(this,this,CancellationToken.None,(kind,text)=>{});}
    }
    static class Tests {
        static int passed;
        static void Assert(bool ok,string name) {if(!ok)throw new Exception("FAILED: "+name);passed++;}
        static void Fails(Action f,string message) {
            try {f();}catch(CheckFailed ex){Assert(ex.Message.Contains(message),message+" / "+ex.Message);return;}
            throw new Exception("Expected failure: "+message);
        }
        static string Hex(Frame f){return BitConverter.ToString(f.Bytes);}
        static Fake BootWith(Func<long,IEnumerable<Frame>> extra) {
            return new Fake{Id=4,Mode=1,bootFrames=extra};
        }
        static Radar Restart(Fake b) {
            var session=b.Session();var current=session.Detect();
            b.changeAt=b.Ms+500;
            return session.PowerCycle(current,4,current.Id);
        }
        static void AnnouncementTests(){
            var bytes=new byte[]{170,170,170,170,170,170,170,170};
            var boot=new Frame(0,0x700,bytes);
            Assert(Protocol.IsPowerOn(boot),"eight AA startup announcement");
            Assert(!Protocol.IsPowerOn(new Frame(0,0x730,bytes)),"only base heartbeat");
            Assert(!Protocol.IsPowerOn(new Frame(0,0x700,170,170,170)),"do not drop short heartbeat");
            Assert(!Protocol.IsPowerOn(new Frame(0,0x700,170,170,170,170,170,170,170,0)),"entire payload required");
            var read=new WindowRead();
            read.Push(boot,0);
            Assert(read.Origin==null && read.State==null && read.Complete()==null,"no ID or version from announcement");
            var id0=new Frame(0,0x201,192,0,0,0,0,4,0,0);
            read.Push(id0,150);read.Push(id0,1150);
            Assert(read.Complete()==null,"announcement cannot stand in for ID 0 firmware");
            read.Push(new Frame(0,0x700,2,1,8),1200);
            Assert(read.Complete().Version=="2.1.8" && read.Complete().Id==0,"ID 0 still recognized");
            Fails(()=>read.Push(boot,1600),"上电标记");
            var other=new WindowRead();other.Push(boot,0);
            Fails(()=>other.Push(new Frame(1,0x740,1,3,7),100),"多个通道");
            var duplicate=new WindowRead();duplicate.Push(boot,0);
            Fails(()=>duplicate.Push(boot,50),"上电标记");
            var empty=new Frame[0];
            var good=BootWith(t=>t==0?new[]{boot}:t==100?new[]{new Frame(0,0x64a,0,0,0,0)}:empty);
            var session=good.Session();var before=session.Detect();good.changeAt=good.Ms+500;
            var after=session.PowerCycle(before,4,4);
            Assert(after.Matches(4) && after.Version=="1.3.7" && session.BootNote.Contains("上电标记") && good.Count==0,"announcement then object frames then real status");
            Fails(()=>Restart(BootWith(t=>t==0?new[]{new Frame(1,0x700,bytes)}:empty)),"复验通道不同");
            Fails(()=>Restart(BootWith(t=>t==500?new[]{boot}:empty)),"上电标记");
            Fails(()=>Restart(BootWith(t=>t==0?new[]{new Frame(0,0x700,170,170,170,170,170,170,170,0)}:empty)),"多个编号");
            Fails(()=>Restart(BootWith(t=>t==0?new[]{boot}:t==700?new[]{new Frame(0,0x700,1,3,7)}:empty)),"多个编号");
            var fw=BootWith(t=>t==0?new[]{boot}:empty);fw.wrongFirmware=true;
            Fails(()=>Restart(fw),"版本");
        }
        static void BootTests(){
            AnnouncementTests();
            // Only the first poll after power returns has a heartbeat at ID 0.
            Frame[] empty=new Frame[0], zero={new Frame(0,0x700,1,3,7)};
            var b=BootWith(t=>t==0?zero:empty);
            var s=b.Session();
            var before=s.Detect();
            b.changeAt=b.Ms+500;
            var verified=s.PowerCycle(before,4);
            Assert(verified.Matches(4) && b.Count==0,"one startup heartbeat, ID 0 then ID 4, no writes");
            Assert(s.BootNote.Contains("CAN1 / ID 0 (0x700)") && s.BootNote.Contains("ID 4"),"startup evidence");
            Assert(b.Ms-b.changeAt>=5100+250+2150,"observation begins at target, not the power-on prompt");
            var old=BootWith(t=>t==0?new[]{new Frame(0,0x720,1,3,7)}:empty);
            old.Id=2;var session=old.Session();var original=session.Detect();
            var written=session.Configure(original,4,true);
            old.changeAt=old.Ms+500;
            Assert(session.PowerCycle(written,4,original.Id).Matches(4) && old.Count==1,"previous ID prefix, no retransmit");
            Fails(()=>Restart(BootWith(t=>t==0?new[]{new Frame(1,0x700,1,3,7)}:empty)),"CAN2 / ID 0");
            Fails(()=>Restart(BootWith(t=>t==0?new[]{new Frame(0,0x720,1,3,7)}:empty)),"ID 2 (0x720)");
            Fails(()=>Restart(BootWith(t=>t==0?new[]{new Frame(0,0x700,1,3,8)}:empty)),"多个编号");
            Fails(()=>Restart(BootWith(t=>t==0||t==500?zero:empty)),"多个编号");
            Fails(()=>Restart(BootWith(t=>t==2000?zero:empty)),"ID 0 (0x700)");
            Fails(()=>Restart(BootWith(t=>t==0?new[]{new Frame(0,0x700,1,3,7),new Frame(0,0x710,1,3,7)}:empty)),"多个编号");
            var stale=BootWith(t=>t==0?zero:empty);stale.stopAfterBoot=1000;
            Fails(()=>Restart(stale),"心跳");
            var noHeartbeat=BootWith(t=>t==0?zero:empty);
            var silent=noHeartbeat.Session();var first=silent.Detect();noHeartbeat.noBeat=true;noHeartbeat.changeAt=noHeartbeat.Ms+500;
            Fails(()=>silent.PowerCycle(first,4),"心跳");
            var read=new WindowRead();var target=new Radar{Id=4,Port=0,Version="1.3.7"};
            read.Push(zero[0],0);
            Assert(!read.CanStartTarget(new Frame(0,0x740),1001,target,4),"late ID transition");
            var state=new Frame(0,0x201,192,0,0,0,0,4,0,0);
            read.Push(state,0);read.Push(state,500);
            Assert(!read.CanStartTarget(new Frame(0,0x740),550,target,4),"stable other ID cannot be discarded");
            var strict=new Fake{Id=4,Mode=1};var initial=strict.Session().Detect();strict.conflict=true;
            Fails(()=>strict.Session().Configure(initial,1,true),"多个编号");
            Assert(strict.Count==0,"pre-write conflict cannot be ignored");
            Console.WriteLine("Boot transition and conflict checks passed.");
        }
        static void ProtocolTests(){
            Assert(Hex(Protocol.Changes(new Radar{Id=0,Output=1},1))=="82-00-00-00-01-80-00-00","ID 1 protocol sample");
            Assert(Hex(Protocol.Changes(new Radar{Id=4,Output=2},4))=="88-00-00-00-08-80-00-00","Object only");
            Assert(Hex(Protocol.Changes(new Radar{Id=7,Output=0},3))=="8A-00-00-00-0B-80-00-00","Both");
            Assert(Protocol.Changes(new Radar{Id=4,Output=1},4)==null,"no unnecessary NVM");
            for(int i=0;i<8;i++)for(int m=0;m<3;m++)for(int g=1;g<=4;g++){
                var b=new Fake{Id=i,Mode=m,Port=g%2};
                var s=b.Session();var r=s.Detect();
                Assert(r.Id==i && r.Output==m && r.Version=="1.3.7","status");
                var changed=s.Configure(r,g,true);
                Assert(changed.Matches(g) && b.Count==((i==g && m==1)?0:1),"selective write");
                if(b.Count!=0){
                    var x=b.command.Bytes;
                    Assert(x[0]==(128+(i!=g?2:0)+(m!=1?8:0)) && x[4]==((i!=g?g:0)+(m!=1?8:0)) && x[5]==128 &&
                        (x[1]|x[2]|x[3]|x[6]|x[7])==0,"untouched fields");
                }
                b.changeAt=b.Ms+500;
                Assert(s.PowerCycle(changed,g).Matches(g),"reboot");
            }
            Fails(()=>Protocol.Decode(new Frame(0,0x211,192,0,0,0,0,4,0,0)),"不一致");
            Fails(()=>Protocol.Decode(new Frame(0,0x201,192,0,0,0,0,4,0x20,0)),"500");
            Fails(()=>Protocol.Decode(new Frame(0,0x201,192,0,0,0,0,12,0,0)),"模式");
            Fails(()=>Protocol.Decode(new Frame(0,0x201,192,0,0,0,0,4)),"不一致");
            Fails(()=>Protocol.Changes(new Radar(),0),"编号");
            Fails(()=>new Fake{conflict=true}.Session().Detect(),"多个");
            Fails(()=>new Fake{secondPort=true}.Session().Detect(),"多个");
            Fails(()=>new Fake{onlyBeat=true}.Session().Detect(),"未收到");
            Fails(()=>new Fake{noBeat=true}.Session().Detect(),"心跳");
            Fails(()=>new Fake{stale=true}.Session().Detect(),"心跳");
            var c=new Fake();var session=c.Session();var old=session.Detect();
            Fails(()=>session.Configure(old,1,false),"一台"); c.Id=1;
            Fails(()=>session.Configure(old,2,true),"变化");Assert(c.Count==0,"nothing sent");
            foreach(var f in new[]{new Fake{noWrite=true},new Fake{skipAck=true},new Fake{skipRead=true}}){
                var a=f.Session();var e=a.Detect();
                Fails(()=>a.Configure(e,2,true),f.noWrite?"未得到":f.skipAck?"写入":"读取异常");
                Assert(f.Count==(f.skipRead?0:1),"no repeated write");
            }
            foreach(var f in new[]{new Fake{holdPower=true},new Fake{wrongFirmware=true},new Fake{dropMode=true},new Fake{cut=true},new Fake{revertId=true},new Fake{skipRead=true}}) {
                f.Id=1;f.Mode=1;var a=f.Session();var e=a.Detect();
                f.changeAt=f.Ms+1000;
                Fails(()=>a.PowerCycle(e,1),f.holdPower?"超时":f.wrongFirmware?"版本":f.cut?"断开":f.skipRead?"存储":"不符");
            }
            var token=new CancellationTokenSource();token.Cancel();
            try{new ConfigSession(c,c,token.Token,(k,v)=>{}).Detect();throw new Exception("not cancelled");}catch(OperationCanceledException){passed++;}
            Assert(Box.Family(@"USB\VID_0471&PID_1200\foo")=="zlg","ZLG");
            Assert(Box.Family(@"USB\VID_04d8&PID_0053\bar")=="cx","CX");
            Assert(Box.Family(@"USB\VID_04d8&PID_0052\bar")==null,"not compatible");
            Assert(Box.Family(@"USB\VID_04D8&PID_0053&MI_01\bar")==null,"not exact");
            Console.WriteLine("Protocol, flow and device checks: "+passed);
        }
        static void EnvironmentTests(bool bundled) {
            var loaded=Prerequisites.Scan();
            Console.WriteLine("Local runtime: "+loaded.NetText+"; SDK: "+loaded.LibraryText(null));
            Assert(loaded.NetReady,"Framework 4.8 or newer on test host");
            Assert(loaded.LibraryReady(null)==bundled,"SDK availability matches bundled libraries");
            Assert(!new Prerequisites(528039,true,true).NetReady,"4.8 lower bound");
            Assert(new Prerequisites(528040,true,true).NetReady,"4.8 accepted");
            Assert(new Prerequisites(533320,true,true).NetText.Contains("4.8.1"),"4.8.1");
            Assert(new Prerequisites(0,true,true).NetText.Contains("未检测到"),"missing runtime");
            Assert(new Prerequisites(-1,true,true).NetText.Contains("无法核验"),"unknown runtime");
            var partial=new Prerequisites(528040,false,true);
            Assert(partial.LibraryText(null).Contains("创芯"),"name the missing library");
            Assert(partial.BlockReason(new Box{Brand="zlg"})==null,"other family still usable");
            Assert(partial.BlockReason(new Box{Brand="cx"})!=null,"required library unavailable");
            Assert(Prerequisites.DriverText(new Box{Error=1},false)=="未配置完成","driver not configured");
            Assert(Prerequisites.DriverText(new Box{Service="other"},false).Contains("不匹配"),"wrong driver");
            Assert(Prerequisites.DriverText(new Box(),false)=="未检测到驱动","missing service");
        }
        [STAThread] public static int Main(string[] args) {
            try {
                ProtocolTests();
                BootTests();
                EnvironmentTests(typeof(Tests).Assembly.GetManifestResourceInfo("payload")!=null);
                if(typeof(Tests).Assembly.GetManifestResourceInfo("payload")!=null)
                foreach(var kind in new[]{"cx","zlg"}){
                    using(var b=new CanBus(new Box{Brand=kind},true)) Console.WriteLine(kind+" VCI exports: OK");
                    foreach(bool x64 in new[]{true,false})using(var pack=new Bundle()) {
                        var path=pack.Driver(kind,x64);
                        Assert(File.ReadAllText(path).ToUpperInvariant().Contains(kind=="cx"?Box.CxId:Box.ZlgId),"driver matches");
                    }
                }
                var found=Box.Find();
                Console.WriteLine("Supported PnP adapter currently visible: "+(found!=null));
                var app=new Application();
                SynchronizationContext.SetSynchronizationContext(new DispatcherSynchronizationContext(Dispatcher.CurrentDispatcher));
                for(int i=1;i<=4;i++){
                    var mock=new Fake{Id=0,Mode=2,changeAt=8400,Port=i%2};
                    new PanelUi().ExerciseFlow(mock,mock,i,true);
                    Assert(mock.Id==i && mock.Mode==1 && mock.Count==1,"button flow");
                }
                var equal=new Fake{Id=2,Mode=1,changeAt=6200};
                new PanelUi().ExerciseFlow(equal,equal,2,true);
                Assert(equal.Count==0,"same parameters, no write");
                var prefix=BootWith(t=>t==0?new[]{new Frame(0,0x700,1,3,7)}:new Frame[0]);
                prefix.changeAt=6200;
                new PanelUi().ExerciseFlow(prefix,prefix,4,true);
                Assert(prefix.Count==0,"UI verification after startup prefix");
                var fail=new Fake{Id=0,Mode=0,changeAt=8500,dropMode=true};
                new PanelUi().ExerciseFlow(fail,fail,1,false);
                Assert(fail.Count==1,"no repeat");
                var ui=new PanelUi();
                foreach(string k in new[]{"guard","choose","off","done","fail","driver","online","confirm","installing","broken","libfail","missing","reboot","installed","unplugged","unusable","startup","conflict"}) {
                    ui.Preview(k,"work/"+k+".png");
                    string status=((System.Windows.Controls.TextBlock)ui.Win.FindName("DriverStatus")).Text;
                    string summary=((System.Windows.Controls.TextBlock)ui.Win.FindName("EnvSummary")).Text;
                    string button=(string)((System.Windows.Controls.Button)ui.Win.FindName("Action")).Content;
                    string hint=((System.Windows.Controls.TextBlock)ui.Win.FindName("Hint")).Text;
                    if(k=="conflict")Assert(hint.Contains("ID 4 (0x740)") && hint.Contains("ID 0 (0x700)") && button.Contains("重新检测"),"source details");
                    if(k=="startup")Assert(hint.Contains("启动时先收到") && button.Contains("断电"),"operator confirmation still required");
                    if(k=="driver")Assert(status=="未安装" && summary=="缺少驱动" && button=="安装驱动","missing driver");
                    if(k=="online")Assert(status=="未安装" && button.Contains("联网"),"driver online fallback");
                    if(k=="broken")Assert(status.Contains("异常") && status.Contains("10") && button.Contains("重新检测"),"fault code");
                    if(k=="missing")Assert(status=="接入盒子后检查" && summary=="等待接入","unplugged clears status");
                    if(k=="installing")Assert(status=="安装中…" && summary!="环境已就绪","install pending");
                    if(k=="reboot")Assert(status=="需重启电脑" && summary=="需要重启" && button=="关闭助手","reboot before readiness");
                    if(k=="installed")Assert(summary=="环境已就绪" && button.Contains("检测雷达"),"driver re-enumerated and ready");
                    if(k=="unplugged")Assert(status=="接入盒子后检查" && summary=="等待接入","adapter removed during install");
                    if(k=="unusable")Assert(status=="未安装" && button.Contains("重新检测"),"successful installer alone is insufficient");
                    if(k=="libfail")Assert(summary=="通信库异常" && button.Contains("重新检测"),"SDK blocks detection");
                    if(k=="guard"||k=="fail")Assert(summary=="环境已就绪" && status.Contains("可用"),"environment independent of radar status");
                }
                Console.WriteLine("Checks passed: "+passed+". WPF screenshots rendered. No hardware writes.");app.Shutdown();
                return 0;
            } catch(Exception ex){Console.WriteLine(ex.ToString());return 1;}
        }
    }
}
