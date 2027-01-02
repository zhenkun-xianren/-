using System;
using System.IO;
using System.Windows;
using System.Windows.Controls;

namespace RadarUsb
{
    // Two coexisting packages on one simulated Android board. No real ADB or installs.
    sealed class DualFixture : FakeWifi
    {
        public const string CameraHash="D9B874D1E553F0EB7A54DE3B587ACAB59E6534A75C9D640AAE7780EE7112C66C";
        const string PathOnBoard="/data/app/~~ab-d=/com.sr71.camerabench-Q==/base.apk";
        public bool Usb, OmitCamera, RejectReadback;
        public int RadarQueries, CameraQueries, LaunchedCamera;
        public string LastHash=CameraHash;
        public Release Prior=null;
        public DualFixture(bool usb)
        {
            Usb=usb; AsAlias=true; Services=ConnectLine;
            ManifestId=Release.CameraId; TestDigest=CameraHash;
            Package=new Release("0.1.0",1,packageName:Release.CameraId);
        }
        public Bridge Connect()
        {
            if(Usb) return new Bridge(this);
            var wireless=new Wireless(this,Nets);
            return new Bridge(this,wireless,wireless.Discover().Unique(false));
        }
        public static string Dump(Release app)
        {
            return "  Package ["+app.PackageName+"] (demo):\n    versionCode="+app.Code+" minSdk=26\n    versionName="+app.Name+"\n";
        }
        public override Reply Adb(string args,int seconds)
        {
            if(args.Contains("uninstall") || args.Contains("pm clear"))throw new Exception("Unexpected destructive action");
            if(Usb && args=="-d get-serialno") return new Reply(0,Serial);
            if(Usb && args=="devices -l") return new Reply(0,Serial+" device model:Test_USB transport_id:"+Id);
            var prefix="-t "+Id+" shell ";
            if(args==prefix+"pm path "+Release.Id){RadarQueries++;return new Reply(0,"package:/x/base.apk");}
            if(args==prefix+"dumpsys package "+Release.Id)return new Reply(0,"Packages:\n"+Dump(Before));
            Release app=Installed?Package:Prior;
            if(args==prefix+"pm path "+Release.CameraId)
            {
                CameraQueries++;
                return app==null || OmitCamera ? new Reply(1,"") : new Reply(0,"package:"+PathOnBoard);
            }
            if(args==prefix+"dumpsys package "+Release.CameraId)
                return new Reply(0,"Packages:\n"+Dump(Before)+(RejectReadback?"":Dump(app)));
            if(args==prefix+"sha256sum "+PathOnBoard)
                return new Reply(0,(Installed?LastHash:new string('0',64))+"  "+PathOnBoard);
            if(args==prefix+"am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p "+Release.CameraId)
            { LaunchedCamera++;return new Reply(0,"Status: ok"); }
            return base.Adb(args,seconds);
        }
    }

    static partial class Tests
    {
        static void DualTests(string sample)
        {
            var camera=new Release("0.1.0",1,DualFixture.CameraHash,packageName:Release.CameraId);
            var radar=new Release("0.1.0",1,DualFixture.CameraHash);
            Check(!camera.Same(radar) && !camera.IsOlderThan(new Release("1.5.18",28)) &&
                  !radar.IsOlderThan(new Release("1.0",2,packageName:Release.CameraId)),"versions never cross package boundaries");
            Check(camera.Certificate==Approved.Local && radar.Certificate=="" &&
                new Release("1.5.1",11,SwapFixture.Factory151,packageName:Release.CameraId).Certificate=="",
                "approved signatures bound to package");
            Check(!Approved.Different(new Release("1.5.1",11,SwapFixture.Factory151),camera),
                "a camera release cannot authorize removal of radar");
            Check(Release.FromDevice(DualFixture.Dump(radar),Release.CameraId)==null &&
                Release.FromDevice(DualFixture.Dump(camera))==null,"other package cannot verify installation");
            foreach(string bad in new[]{"com.sr71.camerabench.debug","COM.sr71.radar","com.sr71.camera","com.sr71.radar.evil"})
                Check(Reject(()=>Release.FromApk(new Reply(0,"package: name='"+bad+"' versionCode='1' versionName='0.1.0'"))),
                    "reject non-exact package "+bad);
            foreach(bool usb in new[]{true,false})
            {
                var fake=new DualFixture(usb);
                var bridge=fake.Connect();
                using(var selection=new Selection(sample,fake))
                {
                    var radarBoard=bridge.Detect(true);
                    Check(!bridge.Install(radarBoard,selection,s=>{}).Ok && fake.Installs==0,
                        "stale radar snapshot cannot install camera");
                    var device=bridge.Detect(true,packageName:Release.CameraId);
                    Check(device.Ready && device.Current==null && device.PackageName==Release.CameraId,
                          "new camera install when radar is present");
                    int radarReads=fake.RadarQueries;
                    var result=bridge.Install(device,selection,s=>{});
                    Check(result.Ok && result.Device.Current.Same(camera) && result.Device.Current.Certificate==Approved.Local &&
                          fake.Installs==1 && !fake.LastDowngrade && fake.LaunchedCamera==0 &&
                          fake.RadarQueries==radarReads && (usb || fake.Blocks>0),"camera only install and verification "+(usb?"USB":"WiFi"));
                    Check(bridge.Start(result.Device).Ok && fake.LaunchedCamera==1 && fake.Starts==0 &&
                          fake.RadarQueries==radarReads,"start camera only");
                    fake.OmitCamera=true;
                    Check(!bridge.Start(result.Device).Ok && fake.LaunchedCamera==1,"never launch radar on missing camera");
                    fake.OmitCamera=false;fake.LastHash=new string('F',64);
                    Check(!bridge.Start(result.Device).Ok && fake.LaunchedCamera==1,"refuse changed camera after download");
                    fake.RejectReadback=true;fake.Before=radar;
                    Check(!bridge.Install(device,selection,s=>{}).Ok,"same radar version does not verify camera");
                }
            }
            var down=new DualFixture(true){Prior=new Release("0.2.0",2,packageName:Release.CameraId)};
            using(var s=new Selection(sample,down)){
                var bridge=down.Connect();
                var board=bridge.Detect(true,packageName:Release.CameraId);
                Check(!bridge.Install(board,s,p=>{}).Ok && down.Installs==0,"camera downgrade needs own confirmation");
                Check(bridge.Install(board,s,p=>{},null,true).Ok && down.LastDowngrade,"camera downgrade only after confirmation");
                down.InstallReply=new Reply(1,"Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]");
                var result=bridge.Install(board,s,p=>{},null,true);
                Check(!result.Ok && !result.Detail.Contains("准备换装"),"no swap path on camera signature conflict");
            }
            DualUi(sample);
        }

        static void DualUi(string sample)
        {
            var fake=new DualFixture(true);
            var panel=new Panel(()=>fake);
            var window=panel.View;
            window.Opacity=0;window.ShowActivated=false;window.ShowInTaskbar=false;
            Func<string,Button> btn=id=>(Button)window.FindName(id);
            Func<string,string> label=id=>((TextBlock)window.FindName(id)).Text;
            window.Show();
            Wait(()=>btn("Choose").IsEnabled && label("Installed")=="1.4.0");
            panel.SelectFile(sample);
            Wait(()=>btn("Install").IsEnabled && label("Target")=="0.1.0");
            Check(label("AppTarget").Contains("CameraBench") && label("Installed")=="未安装或未读到" &&
                (string)btn("Install").Content=="一键下载","select camera switches displayed app and clears radar version");
            Snap(window,"camera-ready");
            panel.InstallSelected();
            Wait(()=>btn("Start").IsEnabled);
            Check(label("Installed")=="0.1.0" && (string)btn("Start").Content=="启动后摄试验" && fake.Starts==0,
                "camera verified button names correct target");
            Snap(window,"camera-installed");
            panel.RunInstalled();Wait(()=>btn("Choose").IsEnabled);
            Check(fake.LaunchedCamera==1 && fake.Starts==0,"UI starts only the verified camera");
            fake.ManifestId=Release.Id;fake.Package=new Release("1.5.1",11);fake.TestDigest="";
            panel.SelectFile(sample);Wait(()=>btn("Install").IsEnabled);
            Check(label("AppTarget").Contains("SR71Radar") && label("Installed")=="1.4.0" &&
                label("Target")=="1.5.1" && !btn("Start").IsEnabled,"reselect radar without disconnecting");
            window.Close();
        }
    }
}
