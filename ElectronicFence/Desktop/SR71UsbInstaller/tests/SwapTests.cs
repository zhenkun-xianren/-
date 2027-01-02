using System;
using System.IO;
using System.Windows;
using System.Windows.Controls;

namespace RadarUsb
{
    // Only simulated transports. The test command handler never executes a package-manager operation.
    sealed class SwapFixture : FakeWifi
    {
        public const string Factory151="74B040A50EF79FD1C9318AB9AF607621132D90AE3B463FC5C9F766DB7EDD3656";
        public const string Local151="C01B9DC19FF273B345AEAC683ADB5A50D57556D4E364F1BEE1783938C48ECAB8";
        public const string Local158="DF770C9F19DEB99BD7679A76BC4BE6D3D97F1DCD38513663EB94BCB50E12FCA8";
        public const string Local1515="0854DF0587A7F3D9D4A19A249E6793710DD668661F5DC3068EC144FF6E9B9955";
        public Reply DataStat;
        public string Prior=Local158, Readback, LastCommand;
        public string Base="/data/app/~~demo-Q==/com.sr71.radar-g1_A==/base.apk";
        public bool Usb=true, Full, SecondUser;
        public int Swaps;
        public Reply Result=new Reply(0,"SR71_REMOVED\nSuccess");

        public SwapFixture()
        {
            Before=new Release("1.5.8",18);Package=new Release("1.5.1",11);
            TestDigest=Factory151;
            AsAlias=true;Services=ConnectLine;
        }
        public Bridge Link()
        {
            if(Usb) return new Bridge(this);
            var wireless=new Wireless(this,Nets);
            return new Bridge(this,wireless,wireless.Discover().Unique(false));
        }
        public override Reply Adb(string args,int seconds)
        {
            if(Usb && args=="-d get-serialno") return new Reply(0,Serial);
            if(Usb && args=="devices -l") return new Reply(0,Serial+" device model:Demo_USB transport_id:"+Id);
            string prefix="-t "+Id+" shell ";
            if(args==prefix+"pm path "+Release.Id) return new Reply(0,"package:"+Base);
            if(args==prefix+"sha256sum "+Base)
                return new Reply(0,(Installed ? Readback??TestDigest : Prior).ToLowerInvariant()+"  "+Base);
            if(args==prefix+"pm list users") return new Reply(0,"Users:\nUserInfo{0:Owner:13} running"+
                (SecondUser ? "\nUserInfo{10:Work:30}" : ""));
            if(args==prefix+"df -k /data")
                return new Reply(0,"Filesystem 1K-blocks Used Available Use% Mounted on\n/dev/block/demo 12345678 42 "+
                    (Full ? "0":"4567890")+" 32% "+(DataStat==null ? "/data" : "/mnt/installer/0/emulated/0/Android/obb"));
            if(args==prefix+"stat -f -c %a:%S /data" && DataStat!=null) return DataStat;
            if(args.StartsWith(prefix,StringComparison.Ordinal) && args.Contains("pm uninstall"))
            {
                if(Remote.Length==0) throw new Exception("not staged");
                LastCommand=args; Swaps++;
                Installed=Result.Code==0 && Result.Out.Contains("Success");
                return Result;
            }
            return base.Adb(args,seconds);
        }
    }

    static partial class Tests
    {
        static Outcome Simulate(SwapFixture fake,string sample,Func<Board,Release,bool> approve)
        {
            var link=fake.Link();
            var board=link.Detect(true);
            using(var item=new Selection(sample,fake))
                return link.Install(board,item,t=>{},null,true,approve);
        }

        static void SwapTests(string sample)
        {
            var raw=new Release("1.5.1",11,SwapFixture.Factory151);
            var local=new Release("1.5.1",11,SwapFixture.Local151);
            Check(Approved.Different(raw,local) && raw.Certificate==Approved.Factory &&
                local.Certificate==Approved.Local,"two verified 1.5.1 packages use distinct signing keys");
            Check(!Approved.Different(raw,new Release("1.5.8",18,SwapFixture.Local151)) &&
                !Approved.Different(raw,new Release("1.5.1",11,SwapFixture.Local151.Substring(0,8))) &&
                !Approved.Different(local,new Release("1.5.1",11,new string('0',64))),"unapproved digest or wrong metadata never qualifies");
            var fake=new SwapFixture();
            Check(!Simulate(fake,sample,null).Ok && fake.Swaps==0 && fake.Blocks==0 && fake.Installs==0,
                "ordinary downgrade approval cannot trigger removal");
            int prompts=0;
            var no=Simulate(fake,sample,(b,r)=>{prompts++;return false;});
            Check(no.Title.Contains("取消") && prompts==1 && fake.Blocks>0 && fake.Removed==1 &&
                fake.Swaps==0 && fake.Installs==0 && fake.Starts==0,"cancellation after staging only discards temporary upload");
            foreach(bool usb in new[]{true,false})
            {
                var f=new SwapFixture{Usb=usb};
                int consent=0;
                Outcome done=Simulate(f,sample,(b,r)=>{
                    if(f.Remote.Length==0 || f.Swaps!=0 || r.Certificate!=Approved.Factory || b.Current.Certificate!=Approved.Local)
                        throw new Exception("premature swap or wrong package");
                    consent++;return true;
                });
                Check(done.Ok && done.Device.Current.Certificate==Approved.Factory && consent==1 && f.Swaps==1 &&
                    f.Installs==0 && f.Starts==0 && f.Removed==1,(usb?"USB":"Wireless")+" verified factory transition, no auto launch");
                string cmd=f.LastCommand;
                Check(cmd.StartsWith("-t "+f.Id+" shell ") && cmd.Contains("pm uninstall --versionCode 18 "+Release.Id) &&
                    cmd.Contains(f.Prior.ToLowerInvariant()) && cmd.Contains(f.TestDigest.ToLowerInvariant()) &&
                    cmd.IndexOf("pm uninstall",StringComparison.Ordinal)<cmd.IndexOf("pm install ",StringComparison.Ordinal) &&
                    !cmd.Contains(" -d ") && !cmd.Contains(" -k "),"swap bound to transport, exact files and installed version");
                var bad=new SwapFixture{Usb=usb,FailVerify=true};
                Check(!Simulate(bad,sample,(b,r)=>true).Ok && bad.Swaps==0,"failed file verification keeps old app");
                var lost=new SwapFixture{Usb=usb,LoseReceipt=1};
                Check(!Simulate(lost,sample,(b,r)=>true).Ok && lost.Swaps==0,"upload interruption keeps old app");
            }
            var reverse=new SwapFixture{Before=raw,Prior=SwapFixture.Factory151,TestDigest=SwapFixture.Local151};
            Check(Simulate(reverse,sample,(b,r)=>true).Ok && reverse.Swaps==1,"factory to local even at equal version");
            foreach(bool usb in new[]{true,false})
            {
                var rk=new SwapFixture{Usb=usb,Before=raw,Prior=SwapFixture.Factory151,
                    Package=new Release("1.5.15",25),TestDigest=SwapFixture.Local1515,DataStat=new Reply(0,"102400:4096")};
                int approvals=0;
                var installed=Simulate(rk,sample,(b,r)=>{approvals++; return b.Current.Certificate==Approved.Factory &&
                    r.Certificate==Approved.Local && r.Code==25 && r.Name=="1.5.15";});
                Check(installed.Ok && approvals==1 && rk.Swaps==1 && rk.Installs==0 && rk.Starts==0 &&
                    installed.Device.Current.Digest==SwapFixture.Local1515 && rk.LastCommand.Contains("pm uninstall --versionCode 11 "),
                    (usb?"USB":"Wireless")+" RK3568 factory 1.5.1 -> local 1.5.15 with explicit confirmation");
            }
            foreach(var stat in new[]{new Reply(0,"0:4096"),new Reply(0,"1:1"),new Reply(0,"99:0"),
                new Reply(0,"broken"),new Reply(0,"-1:4096"),new Reply(1,"9999:4096"),new Reply(0,"1:4096\n2:4096")})
            {
                var uncertain=new SwapFixture{DataStat=stat};
                Check(Simulate(uncertain,sample,(b,r)=>{throw new Exception("unsafe space check");}).Title.Contains("空间") &&
                    uncertain.Swaps==0,"unknown or insufficient /data must not authorize removal");
            }
            var normal=new SwapFixture{TestDigest=SwapFixture.Local151};
            Check(Simulate(normal,sample,(b,r)=>false).Ok && normal.Swaps==0 && normal.Installs==1 && normal.LastDowngrade,
                "same certificate keeps existing downgrade workflow");
            var unknown=new SwapFixture{Prior=new string('7',64),InstallReply=new Reply(1,"INSTALL_FAILED_UPDATE_INCOMPATIBLE")};
            Check(!Simulate(unknown,sample,(b,r)=>true).Ok && unknown.Swaps==0 && unknown.Installs==1,"Android rejection never escalates to removal");
            var split=new SwapFixture{Base="/data/app/com.sr71.radar-a/base.apk\npackage:/data/app/other.apk"};
            Check(split.Link().Detect(true).Current.Certificate=="","split or unexpected paths disable swap");
            var multi=new SwapFixture{SecondUser=true};
            Check(!Simulate(multi,sample,(b,r)=>true).Ok && multi.Swaps==0,"never remove across profiles");
            var full=new SwapFixture{Full=true};
            Check(!Simulate(full,sample,(b,r)=>true).Ok && full.Swaps==0,"low free space stops before removal");
            var changed=new SwapFixture();
            Check(!Simulate(changed,sample,(b,r)=>{changed.Id="90";return true;}).Ok && changed.Swaps==0,"changed device after consent");
            var newFile=new SwapFixture();
            Check(!Simulate(newFile,sample,(b,r)=>{newFile.Prior=new string('F',64);return true;}).Ok && newFile.Swaps==0,
                "installed APK changed after consent despite identical metadata");
            foreach(var result in new[]{new Reply(1,"SR71_GUARD"),new Reply(1,"SR71_REMOVE_FAILED"),
                new Reply(-1,"SR71_REMOVED"),new Reply(0,"Success"),new Reply(1,"SR71_REMOVED\nFailure [INSTALL_FAILED_INVALID_APK]")})
            {
                var failed=new SwapFixture{Result=result};
                var status=Simulate(failed,sample,(b,r)=>true);
                Check(!status.Ok && failed.Swaps==1 && failed.Installs==0 && failed.Starts==0 &&
                    (!result.Has("Failure [") || status.Title.Contains("旧版已卸载")),"no false success or retry: "+result.Out.Replace("\n"," "));
            }
            var mismatch=new SwapFixture{Readback=SwapFixture.Local151};
            Check(!Simulate(mismatch,sample,(b,r)=>true).Ok && mismatch.Swaps==1,"readback checks digest even for identical version labels");
            var guard=new SwapFixture();
            var guardPipe=guard.Link();
            var signed=guardPipe.Detect(true);
            guard.Prior=new string('C',64);
            Check(!guardPipe.Start(signed).Ok && guard.Starts==0,"different app at same version cannot inherit launch approval");
            var paused=new SwapFixture{Usb=false,LoseReceipt=1};
            var pipe=paused.Link();var original=pipe.Detect(true);
            using(var item=new Selection(sample,paused))
            {
                int ask=0;
                Func<Board,Release,bool> accept=(b,r)=>{ask++;return true;};
                Check(!pipe.Install(original,item,s=>{},null,false,accept).Ok && ask==0 && item.Transfer.Pending,"no consent during partial transfer");
                Check(pipe.Install(original,item,s=>{},null,false,accept).Ok && ask==1 && paused.Swaps==1,"resumed transfer prompts only after hash");
            }
            SwapUi(sample,new SwapFixture(),"本机版","原厂版","signer-swap");
            SwapUi(sample,new SwapFixture{Before=raw,Prior=SwapFixture.Factory151,Package=new Release("1.5.15",25),
                TestDigest=SwapFixture.Local1515,DataStat=new Reply(0,"102400:4096")},"原厂版","本机版","factory-to-1515");
        }

        static void SwapUi(string sample,SwapFixture test,string prior,string next,string screenshot)
        {
            var panel=new Panel(()=>test);
            var w=panel.View;
            w.Opacity=0;w.ShowActivated=false;w.ShowInTaskbar=false;
            Func<string,string> text=n=>((TextBlock)w.FindName(n)).Text;
            var btn=(Button)w.FindName("Install");
            var choose=(Button)w.FindName("Choose");
            int requests=0;
            panel.ConfirmDowngrade=(from,to)=>{throw new Exception("wrong dialog");};
            panel.ConfirmSwap=(from,to)=>++requests==2;
            w.Show();
            Wait(()=>text("Installed")==test.Before.Name);
            panel.SelectFile(sample);
            Wait(()=>btn.IsEnabled);
            Check(text("InstalledCaption").Contains(prior) && text("TargetCaption").Contains(next) &&
                (string)btn.Content=="准备换装" && text("Status").Contains("签名") && requests==0,"UI separate flow before download");
            Snap(w,screenshot);
            panel.InstallSelected();
            Wait(()=>choose.IsEnabled);
            Check(requests==1 && test.Swaps==0 && text("Status").Contains("取消"),"WPF no removal when cancelled");
            panel.InstallSelected();
            Wait(()=>choose.IsEnabled);
            Check(requests==2 && test.Swaps==1 && test.Starts==0 && text("InstalledCaption").Contains(next) &&
                text("Status").Contains("换装成功"),"WPF successful swap requires second explicit choice");
            w.Close();
        }
    }
}
