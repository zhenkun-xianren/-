using System;
using System.Net;
using System.Windows;
using System.Windows.Controls;

namespace RadarUsb
{
    // Synthetic subnet and ADB responses. No real clients, credentials or network requests.
    sealed class FakeWifi : Fake
    {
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
        public string LiveIp=Ip, LivePort="39002";
        public WifiNetwork[] Nets()
        {
            return ApActive?new[]{new WifiNetwork(IPAddress.Parse(Host),IPAddress.Parse("255.255.255.0"),!Shared)}:new WifiNetwork[0];
        }
        public override Reply Pair(string address,string code)
        {
            if(address!=PairAddress || code.Length!=6)throw new Exception("Wrong pairing endpoint");
            Pairs++;
            return new Reply(0,PairOK ? "Enter pairing code: Successfully paired to "+address : "Failed: incorrect password");
        }
        public override Reply Adb(string args,int seconds)
        {
            if(args=="mdns services")return new Reply(0,"List of discovered mdns services\n"+Services);
            if(args=="-t "+Id+" shell ip -4 -o addr show wlan0")return new Reply(0,"8: wlan0   inet "+LiveIp+"/24");
            if(args=="-t "+Id+" shell getprop service.adb.tls.port")return new Reply(0,LivePort);
            if(args=="connect "+Address)
            {
                Connections++;
                return new Reply(0,ConnectOK?"already connected to "+Address:"not connected to "+Address);
            }
            if(args=="devices -l")
            {
                var usb="USB-OTHER   device model:USB transport_id:1";
                if(AnotherSession)usb+="\nother._adb-tls-connect._tcp device model:Other transport_id:900";
                string serial=AsAlias?Key+"._adb-tls-connect._tcp":Address;
                return new Reply(0,"List of devices attached\n"+usb+"\n"+Client(3)+":39000 device transport_id:7\n"+
                    serial+(Offline?" offline":" device")+" product:sim model:Demo_WiFi transport_id:"+Id);
            }
            if(args=="-d get-serialno")return new Reply(1,"","no devices found");
            return base.Adb(args,seconds);
        }
    }

    static partial class Tests
    {
        static void WirelessUnit(string sample)
        {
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
            Check(device.Ready && device.Wifi && device.Serial==FakeWifi.Address && device.Route==fake.Id,"ignore simultaneous USB and foreign Wi-Fi");
            Check(!device.Same(new Board(Link.Ready,device.Serial,device.Route)),"isolate USB and hotspot sessions");
            fake.AsAlias=true;
            Check(bridge.Detect(false).Ready,"name-based TLS transport");
            fake.AsAlias=false;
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
            fake.Services="";
            Check(wifi.Open(FakeWifi.PairAddress,true,pin,out msg,out paired)==null && paired && msg.Contains("主页"),"paired without mDNS gives manual instructions");
            Check(wifi.Open(FakeWifi.Address,false,"",out msg,out paired)!=null,"manual connect without mDNS");
            fake.AsAlias=true;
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

        static void WirelessUi(string sample)
        {
            var fake=new FakeWifi{Services=""};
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
            Check(fake.Pairs==1 && fake.Connections==1 && pin.Password.Length==0 && !pin.IsVisible,"pairing code cleared");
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
            Check(fake.Pairs==1 && fake.Connections==2,"return already paired without new code");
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
            Check(fake.Pairs==2 && fake.Connections==3,"pair over shared mobile hotspot");
            ui.SelectFile(sample);
            Wait(()=>btn("Install").IsEnabled);
            click("Install");Wait(()=>btn("Choose").IsEnabled);
            Check(btn("Start").IsEnabled && fake.Installs==2 && fake.Starts==1,"phone hotspot verified install without auto launch");
            click("Start");Wait(()=>btn("Choose").IsEnabled);
            Check(fake.Starts==2,"launch manually on phone hotspot");
            click("WifiMode");click("Advanced");input.Text=FakeWifi.Address;
            Check(input.IsVisible && btn("PairToggle").IsVisible,"manual entry only under advanced");
            click("Connect");Wait(()=>btn("Choose").IsEnabled);
            Check(fake.Connections==3 && !btn("Start").IsEnabled,"reject upstream target in computer hotspot mode");
            fake.Services="";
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
            click("Advanced");input.Text=FakeWifi.Address;click("Connect");
            Wait(()=>btn("Choose").IsEnabled);
            Check(fake.Connections==4 && label("Connection").Contains("已授权"),"manual connect fallback on phone hotspot");
            fake.Offline=true;click("Retry");
            Wait(()=>label("Connection").Contains("自动查找"));
            Check(!input.IsVisible && !btn("Install").IsEnabled && !btn("Start").IsEnabled,"disconnect returns to automatic discovery");
            w.Close();
        }
    }
}
