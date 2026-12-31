using System;
using System.Windows;
using System.Windows.Controls;

namespace RadarUsb
{
    partial class Fake
    {
        public string UserMode="lock 0", FixedMode="default";
        public int Actual=1, AppDefault=1, Writes;
        public bool Unsupported, DenyOnce, SwapAfterWrite, IgnoreTurn;
        public Reply Screen(string command)
        {
            if(command=="shell dumpsys window displays")
                return new Reply(0,"Display: mDisplayId=2\n  mRotation=0\nDisplay: mDisplayId=0 rootTasks=1\n  mRotation="+
                    Actual+" mDeferredRotationPauseCount=0\n  mCurrentRotation=ROTATION_"+(Actual*90));
            if(Unsupported) return new Reply(0,"Unknown command: user-rotation");
            if(command=="shell wm user-rotation") return new Reply(0,UserMode);
            if(command=="shell wm fixed-to-user-rotation") return new Reply(0,FixedMode);
            Writes++;
            if(command.StartsWith("shell wm user-rotation "))
                UserMode=command.Substring("shell wm user-rotation ".Length);
            else if(command.StartsWith("shell wm fixed-to-user-rotation "))
            {
                if(DenyOnce) { DenyOnce=false; return new Reply(0,"Error: permission denied"); }
                FixedMode=command.Substring("shell wm fixed-to-user-rotation ".Length);
            }
            else throw new Exception("Unexpected rotation command");
            if(!IgnoreTurn) Actual=FixedMode=="enabled" && UserMode.StartsWith("lock ")?int.Parse(UserMode.Substring(5)):AppDefault;
            if(SwapAfterWrite) Id="57";
            return new Reply(0,"");
        }
    }

    static partial class Tests
    {
        static void RotationUnit()
        {
            var f=new Fake();
            var bridge=new Bridge(f);
            var b=bridge.Detect(false);
            var first=bridge.ReadDirection(b);
            Check(first.Quarter==1 && first.User=="lock 0" && first.Fixed=="default" && f.Writes==0,"read actual primary display, not old preference or second display");
            Check(ScreenDirection.Parse("Display: mDisplayId=1\n mRotation=1","lock 0","enabled")==null,"reject secondary display only");
            Check(ScreenDirection.Parse("Display: mDisplayId=0\n mRotation=1\n mCurrentRotation=ROTATION_270","lock 0","enabled")==null,"reject unstable rotation");
            Check(ScreenDirection.Parse("Display: mDisplayId=0\n mRotation=1","lock 0 extra","enabled")==null,"reject invalid wm response");
            for(int q=0;q<4;q++)
            {
                f.Actual=f.AppDefault=q;
                var r=bridge.Rotate(b,bridge.ReadDirection(b),null);
                Check(r.Ok && r.Undo.Quarter==q && r.Current.Quarter==(q+2)%4 && f.FixedMode=="enabled" && f.UserMode=="lock "+((q+2)%4),"flip from "+(90*q));
                var undo=bridge.Rotate(b,r.Current,r.Undo);
                Check(undo.Ok && undo.Undo==null && undo.Current.Quarter==q && f.FixedMode=="default" && f.UserMode=="lock 0","restore app policy "+q);
            }
            f.UserMode="free";f.FixedMode="disabled";
            var free=bridge.Rotate(b,bridge.ReadDirection(b),null);
            Check(bridge.Rotate(b,free.Current,free.Undo).Ok && f.UserMode=="free" && f.FixedMode=="disabled","restore automatic rotation");
            f.Actual=f.AppDefault=1;f.FixedMode="default";f.UserMode="lock 0";f.Writes=0;
            f.Unsupported=true;
            Check(!bridge.Rotate(b,first,null).Ok && f.Writes==0,"unsupported wm never writes");
            f.Unsupported=false;f.Actual=3;
            Check(!bridge.Rotate(b,first,null).Ok && f.Writes==0,"external change prevents stale click");
            f.Actual=1;f.Id="56";
            Check(!bridge.Rotate(b,first,null).Ok && f.Writes==0,"stale transport cannot rotate");
            f.Id="42";f.DenyOnce=true;
            var denied=bridge.Rotate(b,first,null);
            Check(!denied.Ok && first.Same(denied.Current) && f.Writes==4,"second step refused, rollback verified");
            f.IgnoreTurn=true;
            var ignored=bridge.Rotate(b,first,null);
            Check(!ignored.Ok && first.Same(ignored.Current),"unchanged actual angle cannot pass");
            f.IgnoreTurn=false;f.SwapAfterWrite=true;f.Writes=0;
            Check(!bridge.Rotate(b,first,null).Ok && f.Writes==1,"no second write or rollback on another screen");
            var wifi=new FakeWifi{AsAlias=true};
            var radio=new Wireless(wifi,wifi.Nets);
            var link=new Bridge(wifi,radio,radio.Discover().Unique(false));
            var connected=link.Detect(false);
            var result=link.Rotate(connected,link.ReadDirection(connected),null);
            Check(result.Ok && result.Current.Quarter==3 && wifi.Installs==0 && wifi.Starts==0,"hotspot screen control independent of APK");
            wifi.ApActive=false;
            Check(!link.Rotate(connected,result.Current,result.Undo).Ok && wifi.Writes==2,"lost hotspot blocks restore");
        }

        static void RotationUi(string sample)
        {
            var f=new Fake{Mode="no devices found"};
            var ui=new Panel(()=>f);
            var w=ui.View;
            w.Opacity=0;w.ShowActivated=false;w.ShowInTaskbar=false;
            Func<string,Button> btn=n=>(Button)w.FindName(n);
            Func<string,string> label=n=>((TextBlock)w.FindName(n)).Text;
            Action<string> click=n=>btn(n).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            w.Show();
            Wait(()=>btn("Choose").IsEnabled && label("Connection").Contains("请连接"));
            Check(!btn("Rotate").IsEnabled && !btn("RestoreDirection").IsEnabled,"disconnected direction controls disabled");
            f.Mode="device";click("Retry");
            Wait(()=>btn("Rotate").IsEnabled && label("Angle")=="90°");
            Check(!btn("Install").IsEnabled && f.Writes==0,"rotate before file selection without implicit change");
            Snap(w,"rotation-ready",754,747);
            click("Rotate");click("Rotate");
            Wait(()=>btn("RestoreDirection").IsEnabled);
            Check(f.Writes==2 && label("Angle")=="270°" && !btn("Rotate").IsEnabled,"block double flip");
            Snap(w,"rotation-flipped",754,747);
            ui.SelectFile(sample);Wait(()=>btn("Install").IsEnabled);
            click("RestoreDirection");
            Wait(()=>btn("Rotate").IsEnabled && label("Angle")=="90°");
            Check(btn("Install").IsEnabled && f.Installs==0 && f.Starts==0,"undo retains APK choice without install or launch");
            click("Install");Wait(()=>btn("Start").IsEnabled && btn("Rotate").IsEnabled);
            click("Rotate");Wait(()=>btn("RestoreDirection").IsEnabled);
            Check(btn("Start").IsEnabled && f.Starts==0 && label("Status")=="安装成功","rotation preserves verified manual launch");
            f.Id="79";click("Retry");
            Wait(()=>!btn("Start").IsEnabled && btn("Rotate").IsEnabled);
            Check(!btn("RestoreDirection").IsEnabled && f.Writes==6,"replacement clears undo");
            w.Close();

            var radio=new FakeWifi{Shared=true,Services="",AsAlias=true};
            ui=new Panel(()=>radio,radio.Nets);
            w=ui.View;w.Opacity=0;w.ShowActivated=false;w.ShowInTaskbar=false;
            w.Show();
            Wait(()=>btn("LanMode").IsEnabled);click("LanMode");
            Wait(()=>btn("Connect").IsEnabled);
            Check(label("Connection").Contains("授权过") && radio.Writes==0,"find existing TLS session without broadcasts");
            click("Connect");Wait(()=>btn("Rotate").IsEnabled && label("Angle")=="90°");
            Check(radio.Connections==0 && radio.Pairs==0,"reuse the active authorized transport");
            click("Rotate");Wait(()=>btn("RestoreDirection").IsEnabled);
            Check(radio.Writes==2 && label("Angle")=="270°" && radio.Installs==0,"shared Wi-Fi rotation without choosing APK");
            Snap(w,"rotation-wireless",754,793);
            click("UsbMode");Check(!btn("RestoreDirection").IsEnabled,"changing mode clears direction snapshot");
            w.Close();
        }
    }
}
