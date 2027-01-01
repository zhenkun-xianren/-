using System;
using System.Net;
using System.IO;
using System.Security.Cryptography;
using System.Windows;
using System.Windows.Controls;

namespace RadarUsb
{
    // Synthetic subnet and ADB responses. No real clients, credentials or network requests.
    sealed class FakeWifi : Fake, IWifiFiles
    {
        public readonly MemoryStream Remote=new MemoryStream();
        public int Blocks, LoseReceipt, Reopens, Removed;
        public bool FailVerify, DropWhenWriting, ChangeAfterHash;
        public Reply Inspect(Board device,string path)
        {
            if(Offline) return new Reply(1,"offline");
            if(ChangeAfterHash) Id="72";
            using(var hash=SHA256.Create())
            {
                var digest=BitConverter.ToString(hash.ComputeHash(Remote.GetBuffer(),0,(int)Remote.Length)).Replace("-","").ToLowerInvariant();
                return new Reply(0,Remote.Length+"\r\n"+(FailVerify?new string('0',64):digest)+"  "+path);
            }
        }
        public Reply AppendBlock(Board device,string path,string folder)
        {
            if(device.Route!=Id || Offline) throw new Exception("Unbound upload");
            var bytes=File.ReadAllBytes(Path.Combine(folder,"block.bin"));
            Remote.Write(bytes,0,bytes.Length);
            if(++Blocks==LoseReceipt)
            {
                Offline=DropWhenWriting;
                return new Reply(1,"","write failed: closed");
            }
            return new Reply(0,Remote.Length.ToString());
        }
        public Reply InstallFile(Board device,string path,string folder,bool downgrade)
        {
            if(Remote.Length!=new FileInfo(Path.Combine(folder,"package.apk")).Length)
                throw new Exception("Incomplete install");
            return Install(device.Prefix,folder,downgrade);
        }
        public void Remove(Board device,string path)
        {
            Remote.SetLength(0);
            Remote.Position=0;
            Removed++;
        }
        public static readonly string Ip=Client(2);
        public static readonly string Host=Client(1);
        public static readonly string PairAddress=Ip+":32001";
        public static readonly string Address=Ip+":39002";
        public static readonly string Key="adb-unit-0001";
        public static readonly string ConnectLine=Key+"\t_adb-tls-connect._tcp.\t"+Address;
        public static readonly string Both=ConnectLine+"\r\n"+Key+"\t_adb-tls-pairing._tcp.\t"+PairAddress;
        public static readonly string SecondPair="\nother _adb-tls-pairing._tcp "+Client(4)+":32022";
        public string Services=Both;
        public bool PairOK=true, ConnectOK=true, ApActive=true, AsAlias, Offline;
        public int Pairs, Connections;
        public static string Client(byte last)
        { return new IPAddress(new byte[]{10,208,93,last}).ToString(); }
        public bool Shared, AnotherSession;
        public string ListedDevices;
        public string LiveIp=Ip, LivePort="39002";
        public WifiNetwork[] Nets()
        {
            return ApActive?new[]{new WifiNetwork(IPAddress.Parse(Host),IPAddress.Parse("255.255.255.0"),!Shared)}:new WifiNetwork[0];
        }
        public override Reply Pair(string address,string code)
        {
            if(address!=PairAddress || code.Length!=6)throw new Exception("Wrong pairing endpoint");
            Pairs++;
            if(PairOK) AsAlias=true;
            return new Reply(0,PairOK ? "Enter pairing code: Successfully paired to "+address : "Failed: incorrect password");
        }
        public override Reply Adb(string args,int seconds)
        {
            if(args=="mdns services")return new Reply(0,"List of discovered mdns services\n"+Services);
            if(args=="connect "+Key+"._adb-tls-connect._tcp")
            {
                Reopens++;
                Offline=false;
                Id="57";
                return new Reply(0,"connected");
            }
            if(args=="-t "+Id+" shell ip -4 -o addr show wlan0")return new Reply(0,"8: wlan0   inet "+LiveIp+"/24");
            if(args=="-t "+Id+" shell getprop service.adb.tls.port")return new Reply(0,LivePort);
            if(args=="connect "+Address)
            {
                Connections++;
                if(ConnectOK && ListedDevices=="") { ListedDevices=null; AsAlias=false; }
                return new Reply(0,ConnectOK?"already connected to "+Address:"not connected to "+Address);
            }
            if(args=="devices -l")
            {
                if(ListedDevices!=null) return new Reply(0,"List of devices attached\r\n"+ListedDevices);
                var usb="USB-OTHER   device model:USB transport_id:1";
                if(AnotherSession)usb+="\nother._adb-tls-connect._tcp device model:Other transport_id:900";
                string serial=AsAlias?Key+"._adb-tls-connect._tcp":Address;
                string foreign=Services.Length==0?"":"\n"+Client(3)+":39000 device transport_id:7";
                return new Reply(0,"List of devices attached\n"+usb+foreign+"\n"+
                    serial+(Offline?" offline":" device")+" product:sim model:Demo_WiFi transport_id:"+Id);
            }
            if(args=="-d get-serialno")return new Reply(1,"","no devices found");
            return base.Adb(args,seconds);
        }
    }

    static partial class Tests
    {
        static void DirectSessions()
        {
            string ip=FakeWifi.Ip+":5555";
            string direct=ip+"     device product:sim model:Demo_WiFi device:demo transport_id:42";
            string other=FakeWifi.Client(3)+":37115\tdevice model:Second transport_id:11";
            string alias=FakeWifi.Key+"._adb-tls-connect._tcp. device model:Demo_WiFi transport_id:42";
            var fake=new FakeWifi{Services="",Shared=true};
            var wifi=new Wireless(fake,fake.Nets);
            string invalid=String.Join("\r\n",new[]{
                "USB-OTHER device model:USB transport_id:1",
                "emulator-5554 device transport_id:2",
                FakeWifi.Client(5)+":5555 offline transport_id:3",
                FakeWifi.Client(6)+":5555 unauthorized transport_id:4",
                "127.0.0.1:5555 device transport_id:5",
                "192.168.71.2:5555 device transport_id:6",
                FakeWifi.Host+":5555 device transport_id:7",
                FakeWifi.Client(255)+":5555 device transport_id:8",
                FakeWifi.Client(7)+":65536 device transport_id:9",
                FakeWifi.Client(8)+":5555 device model:NoRoute",
                FakeWifi.Client(9)+":5555 device transport_id:10x",
                FakeWifi.Client(10)+":5555 device transport_id:0"});
            fake.ListedDevices=invalid;
            Check(wifi.Discover().Services.Count==0,"ignore unrelated, offline, unauthorized and invalid IP transports");
            fake.ListedDevices=invalid+"\r\n"+direct;
            var onlyIp=wifi.Discover();
            Check(onlyIp.HasIpSession && onlyIp.Suggested("")==null,"IP transport alone cannot become an automatic candidate");
            string msg;
            bool paired;
            fake.Services=FakeWifi.ConnectLine;
            var announced=wifi.Discover().Suggested("");
            Check(announced.LiveRoute==null && wifi.Open(announced.Address,false,"",out msg,out paired,announced)==null &&
                fake.Connections==0,"an advertisement without a paired transport never triggers numeric connect");
            fake.Services="";
            fake.ListedDevices=direct+"\n"+other;
            Check(wifi.Discover().Suggested("")==null,"never select an unrelated direct transport");
            fake.LivePort="5555";
            direct=direct.Replace("transport_id:42","transport_id:13");
            fake.ListedDevices=direct+"\n"+alias;
            var live=wifi.Discover().Suggested("");
            Check(live!=null && live.LiveRoute==fake.Id && live.Address==ip && live.Alias.Length!=0,
                "paired service wins over IP for same board even without broadcasts");
            var ep=wifi.Open(ip,false,"",out msg,out paired,live);
            var link=new Bridge(fake,wifi,ep);
            var board=link.Detect(true);
            Check(board.Ready && board.Serial.StartsWith(FakeWifi.Key) && board.Route==fake.Id && board.Current!=null,
                "version check uses only the previously paired route");
            fake.Services=FakeWifi.ConnectLine.Replace(FakeWifi.Address,ip);
            var republished=wifi.Discover().Suggested("");
            Check(republished.LiveRoute==fake.Id && republished.Alias==live.Alias &&
                wifi.Open(ip,false,"",out msg,out paired,republished).LiveRoute==fake.Id,
                "mDNS and an existing IP never override the authorized service");
            fake.ListedDevices=direct+"\n"+alias.Replace("transport_id:42","transport_id:55");
            Check(!link.Detect(false).Ready && wifi.Open(ip,false,"",out msg,out paired,live)==null,
                "unchanged IP and alias cannot mask a new transport ID");
            fake.ListedDevices=direct;
            Check(!link.Detect(false).Ready && wifi.Open(ip,false,"",out msg,out paired,live)==null,
                "no silent IP fallback if the paired service drops before clicking");
            fake.Services="";
            fake.ListedDevices=alias;
            Check(link.Detect(false).Ready,"IP route removal leaves paired service intact");
            fake.ListedDevices=direct;
            fake.Services=FakeWifi.Both;
            Check(wifi.Discover().Suggested("").Pairing,"pairing dialog still wins over connected IP");
            fake.Services="";
            fake.ApActive=false;
            Check(!link.Detect(false).Ready && wifi.Discover().Suggested("")==null,"network loss invalidates direct binding");
            Check(fake.Connections==0 && fake.Pairs==0 && fake.Installs==0 && fake.Starts==0 && fake.Writes==0,"existing session discovery performs no writes");
        }

        static void CheckSampleResume(Selection selection)
        {
            long size=new FileInfo(Path.Combine(selection.Folder,"package.apk")).Length;
            if(size>256L*1024*1024) return;
            int blocks=(int)((size+WifiTransfer.BlockSize-1)/WifiTransfer.BlockSize);
            var fake=new FakeWifi{AsAlias=true,Services=FakeWifi.ConnectLine,LoseReceipt=Math.Max(1,blocks/2)};
            var wifi=new Wireless(fake,fake.Nets);
            var target=new Bridge(fake,wifi,wifi.Discover().Unique(false)).Detect(true);
            var transfer=selection.Transfer;
            try
            {
                Check(transfer.Upload(fake,target,selection.Folder,s=>{},null)!=null && transfer.Pending &&
                    fake.Blocks==fake.LoseReceipt,"local APK interrupted at block "+fake.Blocks+" of "+blocks);
                long from=-1;
                var error=transfer.Upload(fake,target,selection.Folder,s=>{},(position,total)=>{if(from<0) from=position;});
                Check(error==null && from==Math.Min(size,(long)fake.LoseReceipt*WifiTransfer.BlockSize) &&
                    fake.Blocks==blocks && fake.Remote.Length==size && transfer.Sent==size && fake.Installs==0,
                    "local APK resumed at "+from+" bytes and SHA-256 verified "+size+" bytes without installation");
            }
            finally { transfer.Discard(); fake.Remote.Dispose(); }
        }

        static void TransferTests()
        {
            string sample=Path.GetFullPath(@"work\resume.apk");
            byte[] bytes=new byte[WifiTransfer.BlockSize*3+43];
            new Random(19).NextBytes(bytes);
            File.WriteAllBytes(sample,bytes);
            var fake=new FakeWifi{AsAlias=true,Services=FakeWifi.ConnectLine,LoseReceipt=2};
            var wifi=new Wireless(fake,fake.Nets);
            var bridge=new Bridge(fake,wifi,wifi.Discover().Unique(false));
            Board original=bridge.Detect(true);
            using(var chosen=new Selection(sample,fake))
            {
                Check(!bridge.Install(original,chosen,s=>{}).Ok && chosen.Transfer.Pending &&
                    chosen.Transfer.Sent==WifiTransfer.BlockSize && fake.Installs==0,"lost block receipt pauses before submitting");
                fake.Id="53";
                Check(!bridge.Install(original,chosen,s=>{}).Ok && fake.Blocks==2,"stale route cannot write another block");
                var current=wifi.Discover();
                var endpoint=Panel.OriginalService(current,original);
                var rebound=new Bridge(fake,wifi,endpoint);
                var target=rebound.Detect(true);
                Check(original.SamePair(target) && !original.Same(target),"same service needs new route binding");
                fake.AnotherSession=true;
                Check(Panel.OriginalService(wifi.Discover(),original)==null,"multiple authorized sessions never auto-reconnect");
                fake.AnotherSession=false;
                var other=new Board(Link.Ready,"adb-different._adb-tls-connect._tcp","7",original.Model,null,original.Address);
                Check(Panel.OriginalService(current,other)==null && !original.SamePair(other),"foreign service on old IP rejected");
                Check(!original.SamePair(new Board(Link.Ready,original.Serial,"7","different",null,original.Address)) &&
                    !original.SamePair(new Board(Link.Ready,original.Serial,"7",original.Model,null,FakeWifi.PairAddress)),
                    "different model or port rejected");
                long first=-1;
                var done=rebound.Install(target,chosen,s=>{},(n,total)=>{if(first<0) first=n;});
                Check(done.Ok && first==2*WifiTransfer.BlockSize && fake.Blocks==4 && fake.Installs==1 &&
                    !chosen.Transfer.Pending && fake.Removed==1,"verified prefix resumes without repeating unacknowledged block");
                fake.FailVerify=true;
                Check(!rebound.Install(target,chosen,s=>{}).Ok && !chosen.Transfer.Pending && fake.Installs==1,"bad final hash blocks install");
                fake.LoseReceipt=fake.Blocks+1;
                rebound.Install(target,chosen,s=>{});
                int before=fake.Blocks;
                Check(!rebound.Install(target,chosen,s=>{}).Ok && fake.Blocks==before && fake.Installs==1 &&
                    !chosen.Transfer.Pending,"bad prefix discarded before any append");
                fake.FailVerify=false;
                fake.ChangeAfterHash=true;
                Check(!rebound.Install(target,chosen,s=>{}).Ok && fake.Installs==1,"route changed after verification cannot install");
                fake.ChangeAfterHash=false;
                fake.Id=target.Route;
                fake.InstallReply=new Reply(1,"","closed");
                Check(rebound.Install(target,chosen,s=>{}).Title.Contains("未确认") && !chosen.Transfer.Pending &&
                    fake.Installs==2 && fake.Starts==0,"missing install response never auto-retries or reports success");
            }
        }

        static void WirelessUnit(string sample)
        {
            TransferTests();
            DirectSessions();
            var fake=new FakeWifi();
            var wifi=new Wireless(fake,fake.Nets);
            var found=wifi.Discover();
            string pin=new string('0',6),msg;
            bool paired;
            Check(found.Unique(true).Address==FakeWifi.PairAddress && found.Unique(false).Address==FakeWifi.Address,"mDNS separates pair and connect");
            Check(found.Unique(false).Alias==FakeWifi.Key+"._adb-tls-connect._tcp","network device alias");
            var offer=found.Suggested("");
            Check(offer!=null && offer.Pairing,"automatically recognize the pairing dialog");
            fake.Services+=FakeWifi.SecondPair;
            Check(wifi.Discover().Suggested("")==null && wifi.Open(offer.Address,true,pin,out msg,out paired,offer)==null && fake.Pairs==0,"block PIN when a second dialog appears before submission");
            fake.Services=FakeWifi.Both.Replace(FakeWifi.Key,"another-unit");
            Check(wifi.Open(offer.Address,true,pin,out msg,out paired,offer)==null && fake.Pairs==0,"same address with changed service identity cannot receive PIN");
            fake.Services=FakeWifi.ConnectLine;
            Check(wifi.Open(offer.Address,true,pin,out msg,out paired,offer)==null && fake.Pairs==0,"closed pairing window cannot receive PIN");
            Check(wifi.Discover().Suggested(FakeWifi.Client(3))==null,"wait for the paired screen only");
            fake.Services=FakeWifi.Both;
            foreach(string s in new[]{ "bad", "localhost:1", FakeWifi.Ip+":0", FakeWifi.Ip+":65536", FakeWifi.Address+" extra", "127.0.0.1:1234", "8.8.8.8:53", FakeWifi.Host+":10", FakeWifi.Client(255)+":100","192.168.0.1:21" })
            {
                Check(wifi.Open(s,false,"",out msg,out paired)==null && fake.Connections==0,"invalid/off-network endpoint rejected");
            }
            Check(wifi.Open(FakeWifi.PairAddress,false,"",out msg,out paired)==null && fake.Connections==0,"pairing address cannot be used to connect");
            Check(wifi.Open(FakeWifi.Address,true,pin,out msg,out paired)==null && fake.Pairs==0,"connect address cannot receive a pairing PIN");
            Check(wifi.Open(FakeWifi.PairAddress,true,"invalid",out msg,out paired)==null && fake.Pairs==0,"invalid PIN rejected");
            fake.PairOK=false;
            Check(wifi.Open(FakeWifi.PairAddress,true,pin,out msg,out paired)==null && !paired && fake.Connections==0,"bad PIN never connects");
            fake.PairOK=true;
            fake.ConnectOK=false;
            Check(wifi.Open(FakeWifi.Address,false,"",out msg,out paired)==null,"zero exit with connection failure");
            fake.ConnectOK=true;
            var ep=wifi.Open(FakeWifi.PairAddress,true,pin,out msg,out paired);
            Check(paired && ep!=null && ep.Address==FakeWifi.Address && !ep.Pairing,"pair then connect to distinct port");
            fake.Services+="\nother _adb-tls-connect._tcp "+FakeWifi.Client(4)+":32023";
            Check(wifi.Discover().Unique(false)==null,"ambiguous address not auto-selected");
            var bridge=new Bridge(fake,wifi,ep);
            Board device=bridge.Detect(true);
            Check(device.Ready && device.Wifi && device.Serial.StartsWith(FakeWifi.Key) && device.Route==fake.Id,"ignore simultaneous USB and foreign Wi-Fi");
            Check(!device.Same(new Board(Link.Ready,device.Serial,device.Route)),"isolate USB and hotspot sessions");
            fake.AsAlias=false;
            Check(!bridge.Detect(false).Ready,"paired connection cannot switch to raw IP");
            fake.AsAlias=true;
            using(var chosen=new Selection(sample,fake))
            {
                fake.ApActive=false;
                Check(!bridge.Install(device,chosen,s=>{}).Ok && fake.Installs==0,"hotspot off before install");
                fake.ApActive=true;
                fake.Offline=true;
                Check(bridge.Detect(false).State==Link.Offline && fake.Installs==0,"offline wireless transport");
                fake.Offline=false;
                var ok=bridge.Install(device,chosen,s=>{});
                Check(ok.Ok && ok.Device.Current.Code==11 && fake.Starts==0,"wireless install and readback");
                Check(bridge.Start(ok.Device).Ok && fake.Starts==1,"manual wireless launch");
                fake.Id="101";
                Check(!bridge.Start(ok.Device).Ok && fake.Starts==1,"changed wireless transport blocked");
                fake.Id="42";
                fake.SwitchDuringInstall=true;
                Check(!bridge.Install(device,chosen,s=>{}).Ok,"wireless drop during install");
            }
            fake.Services="";fake.ListedDevices="";
            Check(wifi.Open(FakeWifi.PairAddress,true,pin,out msg,out paired)==null && paired && msg.Contains("主页"),"paired without mDNS gives manual instructions");
            Check(wifi.Open(FakeWifi.Address,false,"",out msg,out paired)!=null,"manual connect without mDNS");
            fake.AsAlias=true;fake.ListedDevices=null;
            var session=wifi.Discover().Suggested("");
            Check(session!=null && session.LiveRoute==fake.Id,"reuse unique authorized TLS session");
            var activeBridge=new Bridge(fake,wifi,session);
            fake.Id="64";
            Check(!activeBridge.Detect(false).Ready && wifi.Open(session.Address,false,"",out msg,out paired,session)==null,"do not reuse stale wireless transport");
            fake.AnotherSession=true;
            Check(wifi.Discover().Suggested("")==null,"never guess between two existing sessions");
            fake.AnotherSession=false;fake.LiveIp=FakeWifi.Host;
            Check(wifi.Discover().Suggested("")==null,"reject host as existing session");
            fake.LiveIp=FakeWifi.Ip;fake.LivePort="invalid";
            Check(wifi.Discover().Suggested("")==null,"no guessed port when active screen cannot report one");
        }

        static void QuickPairUi(string sample)
        {
            var fake=new FakeWifi{Shared=true,Services=""};
            var ui=new Panel(()=>fake,fake.Nets);
            var w=ui.View;
            w.Opacity=0;w.ShowActivated=false;w.ShowInTaskbar=false;
            Func<string,Button> button=name=>(Button)w.FindName(name);
            Func<string,string> label=name=>((TextBlock)w.FindName(name)).Text;
            Action<string> click=name=>button(name).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            var secret=(PasswordBox)w.FindName("QuickPin");
            var entry=button("PairByCode");
            var submit=button("QuickConnect");
            var address=(TextBox)w.FindName("Address");
            w.Show();
            Wait(()=>entry.IsEnabled);
            Check(entry.IsVisible && !secret.IsVisible,"fixed pairing button is visible from USB startup");
            click("PairByCode");
            Wait(()=>secret.IsVisible && label("QuickStatus").Contains("保持两端"));
            Check(!address.IsVisible && !submit.IsEnabled && label("PairNetwork").Contains("手机热点"),
                "code-only dialog opens immediately without an address or a discovered device");
            Snap(w,"quick-wait",644,451);
            secret.Password=new string('1',6);
            Check(!submit.IsEnabled && fake.Pairs==0,"never submit while waiting for a unique pairing address");
            fake.Services=FakeWifi.Both;
            Wait(()=>submit.IsEnabled);
            Check(fake.Pairs==0 && secret.Password.Length==6,"arrival of a unique screen keeps early input without auto-send");
            fake.Services+=FakeWifi.SecondPair;
            Wait(()=>label("QuickStatus").Contains("多台"));
            Check(!submit.IsEnabled && secret.Password.Length==0 && fake.Pairs==0,"multiple pairing dialogs clear previous code");
            fake.Services=FakeWifi.Both;
            Wait(()=>label("QuickStatus").Contains("找到一台"));
            secret.Password=new string('2',6);
            fake.Services=FakeWifi.Both.Replace(FakeWifi.Key,"different");
            click("QuickConnect");
            Wait(()=>secret.IsEnabled && secret.Password.Length==0);
            Check(fake.Pairs==0 && secret.IsVisible,"recheck the screen identity before sending the code");
            click("QuickCancel");
            Check(!secret.IsVisible && button("UsbMode").IsEnabled && !button("Settings").IsVisible,"cancel returns to USB without switching");
            fake.Services=FakeWifi.Both;
            click("LanMode");
            Wait(()=>((PasswordBox)w.FindName("Pin")).IsVisible);
            click("PairByCode");
            Wait(()=>label("QuickStatus").Contains("找到一台"));
            Snap(w,"quick-entry",754,793);
            secret.Password=new string('1',5);
            Check(!submit.IsEnabled,"five digits cannot pair");
            fake.PairOK=false;
            secret.Password=new string('1',6);
            click("QuickConnect");
            Wait(()=>fake.Pairs==1 && secret.IsEnabled);
            Check(secret.Password.Length==0 && !submit.IsEnabled && label("QuickStatus").Contains("未成功"),"rejected code clears and permits retry");
            fake.PairOK=true;
            secret.Password=new string('2',6);
            Check(submit.IsEnabled && label("QuickStatus").Contains("已输入"),"new code clears the previous failure message");
            Snap(w,"quick-filled",754,793);
            click("QuickConnect");click("QuickConnect");
            Wait(()=>!secret.IsVisible && label("Connection").Contains("无线已连接") && button("Choose").IsEnabled);
            Check(fake.Pairs==2 && fake.Connections==0 && !address.IsVisible && secret.Password.Length==0,
                "one confirmed click uses the named wireless transport with no IP connect");
            ui.SelectFile(sample);
            Wait(()=>button("Install").IsEnabled);
            var previous=label("Filename");
            fake.Services=FakeWifi.ConnectLine;
            click("PairByCode");
            Wait(()=>secret.IsVisible && label("QuickStatus").Contains("保持两端"));
            Check(!submit.IsEnabled,"an existing authorized connection is not a pairing endpoint");
            secret.Password=new string('0',6);
            click("QuickCancel");
            Wait(()=>button("Install").IsEnabled);
            Check(label("Filename")==previous && label("Connection").Contains("无线已连接") && secret.Password.Length==0,
                "cancel preserves active connection and selected package");
            fake.Shared=false; fake.Services=FakeWifi.Both;
            click("WifiMode");
            click("PairByCode");
            Wait(()=>secret.IsVisible && label("QuickStatus").Contains("找到一台"));
            Check(label("PairNetwork")=="电脑热点" && !address.IsVisible,"computer hotspot uses its own network");
            fake.Services="";
            secret.Password=new string('1',6);
            Wait(()=>!submit.IsEnabled && secret.Password.Length==0);
            Check(fake.Pairs==2 && fake.Installs==0 && fake.Starts==0 && fake.Writes==0,
                "closing the board pairing dialog invalidates the code without other actions");
            click("QuickCancel");
            w.Close();
        }

        static void ResumeUi(string sample)
        {
            var fake=new FakeWifi{Shared=true,AsAlias=true,Services=FakeWifi.ConnectLine,LoseReceipt=4,DropWhenWriting=true};
            var ui=new Panel(()=>fake,fake.Nets);
            var w=ui.View;
            w.Opacity=0;w.ShowActivated=false;w.ShowInTaskbar=false;
            Func<string,Button> btn=n=>(Button)w.FindName(n);
            Func<string,string> label=n=>((TextBlock)w.FindName(n)).Text;
            Action<string> click=n=>btn(n).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            w.Show();
            Wait(()=>btn("LanMode").IsEnabled);
            click("LanMode");
            Wait(()=>btn("Connect").IsEnabled);
            click("Connect");
            Wait(()=>label("Connection").Contains("无线已连接") && btn("Choose").IsEnabled);
            ui.SelectFile(sample);
            Wait(()=>btn("Install").IsEnabled);
            click("Install");
            Wait(()=>label("Status").Contains("暂停") && !btn("Install").IsEnabled);
            Check(fake.Installs==0 && label("Filename")==Path.GetFileName(sample),"interruption keeps selected snapshot and reason");
            Wait(()=>label("Status").Contains("已重新连接") && btn("Install").IsEnabled);
            Check(fake.Reopens==1 && fake.Pairs==0 && fake.Connections==0 && fake.Installs==0 &&
                btn("Install").Content.ToString()=="继续下载","recover only original service and wait for explicit resume");
            Snap(w,"resume-ready",754,742);
            click("Install");
            Wait(()=>btn("Start").IsEnabled);
            Check(fake.Blocks==4 && fake.Installs==1 && fake.Starts==0 && fake.Writes==0,"lost last receipt installs once on explicit resume");
            w.Close();
        }

        static void WirelessUi(string sample)
        {
            ResumeUi(Path.GetFullPath(@"work\resume.apk"));
            QuickPairUi(sample);
            var fake=new FakeWifi{Services="",ListedDevices=""};
            var ui=new Panel(()=>fake,fake.Nets);
            var w=ui.View;
            w.Opacity=0;w.ShowActivated=false;w.ShowInTaskbar=false;
            Func<string,Button> btn=name=>(Button)w.FindName(name);
            Func<string,string> label=name=>((TextBlock)w.FindName(name)).Text;
            Action<string> click=name=>btn(name).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            var input=(TextBox)w.FindName("Address");
            var pin=(PasswordBox)w.FindName("Pin");
            w.Show();
            Wait(()=>btn("WifiMode").IsEnabled);
            click("WifiMode");
            Wait(()=>label("Connection").Contains("自动查找"));
            Check(!input.IsVisible && !pin.IsVisible && !btn("Connect").IsEnabled && !btn("Install").IsEnabled && fake.Connections==0,"discovery asks for no IP or port");
            Snap(w,"wifi-connect",754,793);
            fake.ListedDevices=null;
            fake.Services=FakeWifi.Both;
            Wait(()=>pin.IsVisible);
            Check(!input.IsVisible && !btn("PairToggle").IsVisible && !btn("Connect").IsEnabled,"PIN only when dialog is detected without clicking");
            Snap(w,"wifi-pair",754,793);
            pin.Password=new string('0',5);
            Check(!btn("Connect").IsEnabled,"require all six digits");
            fake.Services+=FakeWifi.SecondPair;click("Retry");
            Wait(()=>label("Connection").Contains("多台"));
            Check(pin.Password.Length==0 && !pin.IsVisible && !btn("Connect").IsEnabled && fake.Pairs==0,"ambiguous screens clear PIN and stop");
            Snap(w,"wifi-many",754,793);
            fake.Services=FakeWifi.Both;click("Retry");
            Wait(()=>pin.IsVisible);
            fake.PairOK=false;
            pin.Password=new string('1',6);click("Connect");Wait(()=>btn("Choose").IsEnabled);
            Check(!input.IsVisible && !btn("Connect").IsEnabled && pin.Password.Length==0 && label("NetworkTip").Contains("6 位") && fake.Connections==0,"retry after wrong code without showing IP");
            fake.PairOK=true;
            fake.Pairs=0;
            pin.Password=new string('0',6);
            click("Connect");
            Wait(()=>btn("Choose").IsEnabled);
            Check(fake.Pairs==1 && fake.Connections==0 && pin.Password.Length==0 && !pin.IsVisible,"pairing code cleared");
            ui.SelectFile(sample);
            Wait(()=>btn("Install").IsEnabled);
            Snap(w,"wifi-ready",754,685);
            click("Install");
            Wait(()=>btn("Choose").IsEnabled);
            Check(btn("Start").IsEnabled && fake.Installs==1 && fake.Starts==0,"wireless UI install");
            Snap(w,"wifi-success",754,685);
            click("Start");Wait(()=>btn("Choose").IsEnabled);
            Check(fake.Starts==1,"manual Wi-Fi launch via UI");
            click("UsbMode");
            Check(!btn("Start").IsEnabled && !btn("Install").IsEnabled && !input.IsVisible,"clear wireless target when switching");
            fake.Services=FakeWifi.ConnectLine;
            click("WifiMode");
            Wait(()=>btn("Connect").IsEnabled);
            Check(!input.IsVisible && !pin.IsVisible && btn("Connect").Content.ToString()=="连接屏幕","known screen requires no typed configuration");
            click("Connect");Wait(()=>btn("Choose").IsEnabled);
            Check(fake.Pairs==1 && fake.Connections==0,"return already paired without new code");
            fake.ApActive=false;
            click("Retry");
            Wait(()=>!btn("Connect").IsEnabled);
            Check(!btn("Install").IsEnabled && !btn("Start").IsEnabled,"changing target clears install and launch");
            fake.Shared=true;fake.ApActive=true;fake.Installed=false;
            click("LanMode");Wait(()=>btn("Connect").IsEnabled);
            Check(btn("Settings").Content.ToString().Contains("Wi-Fi"),"phone hotspot does not ask PC to host");
            Snap(w,"phone-connect",754,793);
            fake.Services=FakeWifi.Both;click("Retry");
            Wait(()=>pin.IsVisible);
            Check(!input.IsVisible && !btn("PairToggle").IsVisible && input.Text=="","phone hotspot hides IP, ports and pair toggle");
            Snap(w,"phone-pair",754,793);
            pin.Password=new string('0',6);
            Snap(w,"phone-code",754,793);
            click("Connect");Wait(()=>btn("Choose").IsEnabled);
            Check(fake.Pairs==2 && fake.Connections==0,"pair over shared mobile hotspot");
            ui.SelectFile(sample);
            Wait(()=>btn("Install").IsEnabled);
            click("Install");Wait(()=>btn("Choose").IsEnabled);
            Check(btn("Start").IsEnabled && fake.Installs==2 && fake.Starts==1,"phone hotspot verified install without auto launch");
            click("Start");Wait(()=>btn("Choose").IsEnabled);
            Check(fake.Starts==2,"launch manually on phone hotspot");
            click("WifiMode");click("Advanced");input.Text=FakeWifi.Address;
            Check(input.IsVisible && btn("PairToggle").IsVisible,"manual entry only under advanced");
            click("Connect");Wait(()=>btn("Choose").IsEnabled);
            Check(fake.Connections==0 && !btn("Start").IsEnabled,"reject upstream target in computer hotspot mode");
            fake.Services="";fake.ListedDevices="";
            click("LanMode");click("Help");
            Wait(()=>label("Connection").Contains("自动查找"));
            Snap(w,"phone-help",644,625);
            click("Help");
            Snap(w,"phone-search",754,793);
            click("Advanced");click("PairToggle");
            input.Text=FakeWifi.PairAddress;
            pin.Password=new string('1',6);
            Check(btn("Connect").IsEnabled && input.IsVisible && pin.IsVisible,"advanced pairing when discovery unavailable");
            click("Advanced");
            Check(pin.Password.Length==0 && input.Text=="" && !input.IsVisible && !pin.IsVisible,"leaving manual clears entered details");
            fake.ListedDevices=FakeWifi.Address+" device transport_id:42\n"+FakeWifi.Client(4)+":35555 device transport_id:300";
            click("Retry");Wait(()=>label("Connection").Contains("仅检测到 IP"));
            Check(!btn("Connect").IsEnabled,"two existing IP devices do not enable automatic target selection");
            fake.ListedDevices="";
            click("Advanced");input.Text=FakeWifi.Address;click("Connect");
            Wait(()=>btn("Choose").IsEnabled);
            Check(fake.Connections==1 && label("Connection").Contains("已授权"),"manual connect fallback on phone hotspot");
            fake.Offline=true;click("Retry");
            Wait(()=>label("Connection").Contains("自动查找"));
            Check(!input.IsVisible && !btn("Install").IsEnabled && !btn("Start").IsEnabled,"disconnect returns to automatic discovery");
            fake.Offline=false;fake.Id="75";click("Retry");
            Wait(()=>label("Connection").Contains("仅检测到 IP"));
            Check(!btn("Connect").IsEnabled && !btn("Install").IsEnabled,"direct connection shows recovery instructions only");
            Snap(w,"ip-wait",754,793);
            fake.AsAlias=true;click("Retry");
            Wait(()=>btn("Connect").IsEnabled && label("Connection").Contains("授权过"));
            Check(label("Hint").Contains(FakeWifi.Address) && !input.IsVisible && !pin.IsVisible,"rediscover paired session on phone hotspot without mDNS or pairing");
            Snap(w,"phone-authorized",754,793);
            click("Connect");Wait(()=>label("Connection").Contains("无线已连接") && btn("Choose").IsEnabled);
            Check(fake.Connections==1 && fake.Pairs==2 && !btn("Install").IsEnabled && !btn("Start").IsEnabled,
                "rebind existing paired route without reconnecting or inheriting install state");
            fake.Id="76";click("Retry");
            Wait(()=>!label("Connection").Contains("无线已连接"));
            Check(!btn("Install").IsEnabled && !btn("Start").IsEnabled,"changed paired route invalidates the active UI session");
            w.Close();
        }
    }
}
