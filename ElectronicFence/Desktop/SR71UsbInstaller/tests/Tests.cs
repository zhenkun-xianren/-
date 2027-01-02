using System;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Threading;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;

namespace RadarUsb
{
    partial class Fake : ICommands
    {
        public virtual Reply Pair(string address,string code){throw new Exception("Unexpected pairing in USB mode");}
        public string Id = "42", Serial = "demo", Mode = "device";
        public string ManifestId = Release.Id;
        public int Installs, Starts;
        public bool LastDowngrade;
        public Release Before = new Release("1.4.0",9), Package = new Release("1.5.1",11);
        public bool SwitchDuringInstall, OldReadback, BadLaunch, Installed;
        public Reply InstallReply = new Reply(0,"Performing Streamed Install\r\nSuccess");
        public virtual Reply Adb(string args, int seconds)
        {
            if (args == "-d get-serialno")
                return Mode == "device" ? new Reply(0,Serial) : new Reply(1,"","error: " + Mode);
            if (args == "devices -l")
                return new Reply(0,"List of devices attached\r\nemulator-0000 device transport_id:1\r\n" +
                  Serial+"     device product:demo model:Test_Board transport_id:"+Id);
            string prefix = "-t "+Id+" ";
            if (!args.StartsWith(prefix, StringComparison.Ordinal)) throw new Exception("Unbound transport");
            string command = args.Substring(prefix.Length);
            if(command=="shell dumpsys window displays" || command.StartsWith("shell wm ")) return Screen(command);
            if (command == "shell pm path com.sr71.radar") return new Reply(0,"package:/x/base.apk\r\n");
            if (command == "shell dumpsys package com.sr71.radar")
                return new Reply(0,"Packages:\r\n  Package [com.sr71.radar] (abc):\r\n    userId=10400\r\n    versionCode=" +
                    (Installed && !OldReadback ? Package : Before).Code + " minSdk=23\r\n    versionName=" +
                    (Installed && !OldReadback ? Package : Before).Name +
                    "\r\n    owner=demo\r\nOther:\r\n");
            if (command == "shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p com.sr71.radar")
            {
                Starts++;
                return BadLaunch ? new Reply(0,"Error: Activity not started") : new Reply(0,"Starting: Intent\nStatus: ok\nComplete");
            }
            throw new Exception("Unexpected command: " + command);
        }

        public Reply Install(string prefix, string path, bool downgrade)
        {
            if (prefix != "-t " + Id + " " || !File.Exists(Path.Combine(path,"package.apk")))
                throw new Exception("Target mismatch");
            LastDowngrade=downgrade;
            Installs++;
            if (SwitchDuringInstall) Id = "43";
            Installed = InstallReply.Code == 0 && !InstallReply.Has("Failure [");
            return InstallReply;
        }

        public string TestDigest="";
        public string SnapshotDigest(Stream input) { return TestDigest; }
        public Reply Manifest(string dir)
        { return new Reply(0,"package: name='" + ManifestId + "' versionCode='"+Package.Code+"' versionName='"+Package.Name+"'"); }
    }

    static partial class Tests
    {
        static int count;
        static void Check(bool ok, string test)
        {
            if (!ok) throw new Exception("Failed: " + test);
            Console.WriteLine("PASS " + test);
            ++count;
        }
        static bool Reject(Action call)
        {
            try { call(); return false; }
            catch (InvalidDataException) { return true; }
        }
        static void Wait(Func<bool> stop)
        {
            var clock = Stopwatch.StartNew();
            while (!stop())
            {
                if (clock.ElapsedMilliseconds > 12000) throw new Exception("UI timeout");
                Application.Current.Dispatcher.Invoke(DispatcherPriority.Background,new Action(()=>{}));
                Thread.Sleep(12);
            }
            Application.Current.Dispatcher.Invoke(DispatcherPriority.Background,new Action(()=>{}));
        }
        static void Snap(Window w, string file, int width=740, int height=747)
        {
            FrameworkElement el=(FrameworkElement)w.Content;
            w.Width=width+16; w.Height=height+39;
            w.UpdateLayout();
            el.Measure(new Size(width,height));
            el.Arrange(new Rect(0,0,width,height));
            el.UpdateLayout();
            var bitmap=new RenderTargetBitmap(width,height,96,96,PixelFormats.Pbgra32);
            bitmap.Render(el);
            var png=new PngBitmapEncoder();
            png.Frames.Add(BitmapFrame.Create(bitmap));
            using(var stream=File.Create(Path.Combine("work",file+".png"))) png.Save(stream);
        }
        static void Unit(string sample)
        {
            var fake=new Fake();
            var usb=new Bridge(fake);
            var states=new[] {"no devices found","device unauthorized","device offline","more than one device/emulator","TIMEOUT"};
            var results=new[]{Link.Missing,Link.Unauthorized,Link.Offline,Link.Several,Link.Fault};
            for (int i=0; i<states.Length; i++)
            {
                fake.Mode=states[i]; Check(usb.Detect(false).State==results[i],"link "+states[i]);
            }
            fake.Mode="device";
            var board=usb.Detect(true);
            Check(board.Ready && board.Route=="42" && board.Current.Code==9 && board.Model=="Test Board","physical USB and installed version");
            Check(Release.FromDevice("Package [other] (xyz):\n  versionName=1.0\n  versionCode=7")==null,"ignore other package");
            Check(Reject(()=>Release.FromApk(new Reply(0,"garbage"))),"reject broken manifest");
            Check(Reject(()=>Release.FromApk(new Reply(1,"package: name='com.sr71.radar' versionCode='11' versionName='1.5.1'"))),"require valid inspector exit");
            fake.ManifestId="com.sr71.radar.uipreview";
            Check(Reject(()=>new Selection(sample,fake)),"reject look-alike ID");
            fake.ManifestId=Release.Id;
            Check(Reject(()=>new Selection("other.zip",fake)),"reject non-APK");
            Action<string> empty=delegate(string s){};
            string tmp;
            using(var chosen=new Selection(sample,fake))
            {
                tmp=chosen.Folder;
                Check(File.Exists(Path.Combine(tmp,"package.apk")),"normalized private snapshot");
                fake.Id="77";
                Check(!usb.Install(board,chosen,empty).Ok && fake.Installs==0,"device replaced before install");
                fake.Id="42";
                fake.InstallReply = new Reply(1,"","Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]");
                var failure=usb.Install(board,chosen,empty);
                Check(!failure.Ok && failure.Detail.Contains("原程序") && fake.Starts==0,"conflict never uninstalls");
                fake.InstallReply = new Reply(0,"Failure [INSTALL_FAILED_VERSION_DOWNGRADE]");
                Check(!usb.Install(board,chosen,empty).Ok,"failure despite exit zero");
                fake.InstallReply = new Reply(-1,"","TIMEOUT");
                Check(!usb.Install(board,chosen,empty).Ok,"install timeout");
                fake.InstallReply = new Reply(0,"Performing Streamed Install\nSuccess\n");
                fake.OldReadback=true;
                Check(!usb.Install(board,chosen,empty).Ok,"stale version does not pass");
                fake.OldReadback=false;fake.SwitchDuringInstall=true;
                Check(!usb.Install(board,chosen,empty).Ok,"board changed during installation");
                fake.Id="42";fake.SwitchDuringInstall=false;
                var ok=usb.Install(board,chosen,empty);
                Check(ok.Ok && ok.Device.Current.Code==11 && fake.Starts==0,"verify install without launching");
                fake.Id="101";
                Check(!usb.Start(ok.Device).Ok && fake.Starts==0,"do not launch on replacement");
                fake.Id="42";fake.BadLaunch=true;
                Check(!usb.Start(ok.Device).Ok,"report launch failure separately");
                fake.BadLaunch=false;
                Check(usb.Start(ok.Device).Ok && fake.Starts==2,"manual launch");
            }
            Check(!Directory.Exists(tmp),"remove selected snapshot");
            Check(Bridge.Explain(new Reply(1,"INSTALL_FAILED_INSUFFICIENT_STORAGE")).Title.Contains("空间"),"storage message");
            Check(Bridge.Explain(new Reply(1,"INSTALL_FAILED_USER_RESTRICTED")).Title.Contains("许可"),"permissions message");
        }

        static void Ui(string sample)
        {
            var fake=new Fake{Mode="no devices found"};
            var panel=new Panel(()=>fake);
            var w=panel.View;
            w.Opacity=0; w.ShowActivated=false; w.ShowInTaskbar=false;
            Func<string,Button> btn=name=>(Button)w.FindName(name);
            Func<string,string> label=name=>((TextBlock)w.FindName(name)).Text;
            Action<string> click=name=>btn(name).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            w.Show();
            Wait(()=>btn("Choose").IsEnabled && label("Connection").Contains("请连接"));
            Check(!btn("Install").IsEnabled && btn("Start").Visibility==Visibility.Collapsed,"initial controls");
            Snap(w,"disconnected");
            click("Help");
            Snap(w,"help",620,483);
            click("Help");
            fake.Mode="device unauthorized";click("Retry");
            Wait(()=>label("Connection").Contains("等待安卓板"));
            Check(!btn("Install").IsEnabled,"no installation before authorization");
            fake.Mode="device";click("Retry");
            Wait(()=>label("Installed")=="1.4.0");
            panel.SelectFile(sample);
            Wait(()=>btn("Install").IsEnabled);
            Check(label("Target")=="1.5.1" && fake.Installs==0,"manual selection only");
            Snap(w,"ready");
            fake.Id="55";click("Retry");Wait(()=>!btn("Install").IsEnabled);
            Check(label("Target")=="—" && fake.Installs==0,"reselect after changing USB target");
            panel.SelectFile(sample);
            Wait(()=>btn("Install").IsEnabled);
            fake.ManifestId="wrong";
            panel.SelectFile(sample);
            Wait(()=>btn("Choose").IsEnabled);
            Check(!btn("Install").IsEnabled && label("Target")=="—","rejected file clears old choice");
            fake.ManifestId=Release.Id;
            panel.SelectFile(sample);
            Wait(()=>btn("Install").IsEnabled);
            fake.InstallReply=new Reply(1,"Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]");
            click("Install"); Wait(()=>btn("Choose").IsEnabled);
            Check(btn("Start").Visibility==Visibility.Collapsed && fake.Starts==0,"no launch on failed install");
            Snap(w,"incompatible");
            fake.InstallReply=new Reply(0,"Success");
            click("Install");Wait(()=>btn("Choose").IsEnabled);
            Check(label("Installed")=="1.5.1" && fake.Installs==2 && fake.Starts==0 && btn("Start").IsEnabled,"manual launch offered after verified install");
            Snap(w,"success");
            click("Start");Wait(()=>btn("Choose").IsEnabled);
            Check(fake.Starts==1 && label("Status")=="启动成功","manual launch UI");
            fake.Id="99";click("Retry");Wait(()=>btn("Start").Visibility!=Visibility.Visible);
            Check(!btn("Start").IsEnabled && !btn("Install").IsEnabled,"reset on reconnection");
            w.Close();
        }

        static void DowngradeTests(string sample)
        {
            var high = new Release("1.5.8",18);
            var low = new Release("1.5.4",14);
            Check(Tools.InstallCommand(true)=="install -r -d " && Tools.InstallCommand(false)=="install -r ",
                "only confirmed downgrade requests -d in both installers");
            Check(new Release("2",15).IsOlderThan(high) && !new Release("1.0",18).IsOlderThan(high) &&
                !low.IsOlderThan(null),"compare numeric codes, not names, and never assume unread version");
            var fake = new Fake { Before=high, Package=low };
            var link=new Bridge(fake);
            var device=link.Detect(true);
            using(var chosen=new Selection(sample,fake))
            {
                Check(!link.Install(device,chosen,s=>{}).Ok && fake.Installs==0,"no implicit downgrade");
                fake.Before=new Release("1.5.9",19);
                Check(!link.Install(device,chosen,s=>{},null,true).Ok && fake.Installs==0,
                    "different installed version invalidates consent");
                fake.Before=high;
                fake.InstallReply=new Reply(1,"Failure [INSTALL_FAILED_VERSION_DOWNGRADE]");
                var denied=link.Install(device,chosen,s=>{},null,true);
                Check(!denied.Ok && denied.Title.Contains("不允许降级") && fake.LastDowngrade && fake.Installs==1 &&
                    fake.Starts==0,"system denial never retries or removes original");
                fake.InstallReply=new Reply(0,"Success");
                var done=link.Install(device,chosen,s=>{},null,true);
                Check(done.Ok && fake.LastDowngrade && low.Same(done.Device.Current) && fake.Starts==0,
                    "USB downgrade 18 to 14 confirmed by readback");
                Check(link.Install(done.Device,chosen,s=>{},null,true).Ok && !fake.LastDowngrade,
                    "equal version never passes -d");
            }
            var radio=new FakeWifi { Before=high, Package=low, AsAlias=true, Services=FakeWifi.ConnectLine };
            var wifi=new Wireless(radio,radio.Nets);
            var wireless=new Bridge(radio,wifi,wifi.Discover().Unique(false));
            var board=wireless.Detect(true);
            using(var chosen=new Selection(sample,radio))
            {
                Check(!wireless.Install(board,chosen,s=>{}).Ok && radio.Blocks==0,
                    "no wireless upload without confirmation");
                var changed=wireless.Install(board,chosen,s=>{},(n,total)=>{
                    if(n==total) radio.Before=new Release("1.5.7",17);
                },true);
                Check(!changed.Ok && radio.Installs==0 && chosen.Transfer.Pending,
                    "recheck version after upload before wireless downgrade");
                radio.Before=high;
                Check(!wireless.Install(board,chosen,s=>{}).Ok && radio.Installs==0,"resume needs fresh consent");
                var done=wireless.Install(board,chosen,s=>{},null,true);
                Check(done.Ok && radio.LastDowngrade && low.Same(done.Device.Current) &&
                    radio.Starts==0 && radio.Installs==1, "wireless signed-package flow and no auto-start");
            }

            var test=new Fake{ Before=high, Package=low };
            var panel=new Panel(()=>test);
            var window=panel.View;
            window.Opacity=0;window.ShowActivated=false;window.ShowInTaskbar=false;
            var button=(Button)window.FindName("Install");
            var choose=(Button)window.FindName("Choose");
            var status=(TextBlock)window.FindName("Status");
            int prompts=0;
            panel.ConfirmDowngrade=(from,to)=>{
                if (!from.Same(high) || !to.Same(low)) throw new Exception("wrong downgrade message");
                return ++prompts>1;
            };
            window.Show();
            Wait(()=>((TextBlock)window.FindName("Installed")).Text=="1.5.8");
            panel.SelectFile(sample);
            Wait(()=>button.IsEnabled);
            Check((string)button.Content=="降级安装" && status.Text.Contains("较低") && prompts==0,
                "WPF identifies lower code before a click");
            Snap(window,"downgrade");
            panel.InstallSelected();
            Wait(()=>choose.IsEnabled);
            Check(prompts==1 && test.Installs==0 && status.Text.Contains("取消") && button.IsEnabled,
                "cancel leaves device intact and permits retry");
            panel.InstallSelected();
            Wait(()=>choose.IsEnabled);
            Check(prompts==2 && test.Installs==1 && test.LastDowngrade && test.Starts==0 &&
                ((TextBlock)window.FindName("Installed")).Text=="1.5.4","WPF confirmation installs selected version only");
            window.Close();
        }

        [STAThread]
        static int Main(string[] args)
        {
            try
            {
                var app=new Application{ ShutdownMode=ShutdownMode.OnExplicitShutdown };
                SynchronizationContext.SetSynchronizationContext(new DispatcherSynchronizationContext(app.Dispatcher));
                string sample=Path.GetFullPath(@"work\模拟 安装包.apk.1.1");
                File.WriteAllText(sample,"unit test fixture");
                Unit(sample);
                DowngradeTests(sample);
                SwapTests(sample);
                DualTests(sample);
                WirelessUnit(sample);
                RotationUnit();
                var tools=new Tools(Path.GetFullPath(@"work\test-工具"));
                Check(Reject(()=>new Selection(sample,tools)),"real aapt2 rejects invalid APK");
                foreach(string file in args.Where(a=>a!="--check-usb"))
                {
                    using(var selection=new Selection(file,tools))
                    {
                        Check(selection.Version.Code>0,"APK read only: "+selection.Version.Display);
                        CheckSampleResume(selection);
                    }
                }
                if (args.Contains("--check-usb"))
                {
                    var detected=new Bridge(tools).Detect(false);
                    Check(detected.State!=Link.Fault,"real ADB read only: "+detected.State);
                    var discovery=tools.Adb("mdns services",8);
                    Check(discovery.Code==0 && discovery.Has("mdns services"),"real ADB mDNS listing available");
                }
                Ui(sample);
                WirelessUi(sample);
                RotationUi(sample);
                Console.WriteLine("Passed: " + count);
                return 0;
            }
            catch(Exception e)
            {
                for (;e!=null;e=e.InnerException)
                {
                    Console.Error.WriteLine(e.GetType().FullName);
                    try{Console.Error.WriteLine(e.Message);}catch{}
                    try{Console.Error.WriteLine(e.StackTrace);}catch{}
                }
                return 1;
            }
        }
    }
}
