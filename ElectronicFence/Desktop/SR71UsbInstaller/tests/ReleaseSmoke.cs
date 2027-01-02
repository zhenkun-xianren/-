using System;
using System.Diagnostics;
using System.IO;
using System.Reflection;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;

static class ReleaseSmoke
{
    static void Capture(FrameworkElement body,string file)
    {
        body.UpdateLayout();
        var img=new RenderTargetBitmap((int)body.ActualWidth,(int)body.ActualHeight,96,96,PixelFormats.Pbgra32);
        img.Render(body);
        var png=new PngBitmapEncoder();
        png.Frames.Add(BitmapFrame.Create(img));
        using(var stream=File.Create(Path.Combine("work",file+".png")))png.Save(stream);
    }

    [STAThread]
    static int Main(string[] args)
    {
        // Run the release entry point unchanged. Do not invoke install or start.
        var exe=Assembly.LoadFile(Path.GetFullPath("SR71Radar-USB.exe"));
        var clock=Stopwatch.StartNew();
        var tick=new DispatcherTimer{Interval=TimeSpan.FromMilliseconds(150)};
        var panel=exe.GetType("RadarUsb.Panel");
        bool passed=false, wifi=false, shared=false;
        bool checkLan=Array.IndexOf(args,"--check-lan-session")>=0, binding=false;
        TimeSpan switched=TimeSpan.Zero;
        EventManager.RegisterClassHandler(typeof(Window), FrameworkElement.LoadedEvent, new RoutedEventHandler((sender,e)=>{
            var win=sender as Window;
            if(win==null)return;
            win.ShowActivated=false; win.ShowInTaskbar=false; win.Opacity=0;
        }));
        tick.Tick+=delegate {
            if(clock.Elapsed.TotalSeconds>40){Console.Error.WriteLine("Launch timeout");Environment.Exit(4);}
            Window window=Application.Current==null?null:Application.Current.MainWindow;
            if(window==null || clock.ElapsedMilliseconds<3000)return;
            if(binding)
            {
                if(!((Button)window.FindName("Choose")).IsEnabled ||
                    ((TextBlock)window.FindName("DirectionHint")).Text=="正在读取屏幕方向…")return;
                tick.Stop();
                string connected=((TextBlock)window.FindName("Connection")).Text;
                string version=((TextBlock)window.FindName("Installed")).Text;
                passed=passed && connected=="无线已连接 · 已授权" && !((Button)window.FindName("Install")).IsEnabled
                    && !((Button)window.FindName("Start")).IsEnabled && !((Button)window.FindName("RestoreDirection")).IsEnabled;
                Console.WriteLine("Existing LAN transport: "+connected+" / "+version);
                var angle=((TextBlock)window.FindName("Angle")).Text;
                bool ready=((Button)window.FindName("RotateLeft")).IsEnabled && ((Button)window.FindName("RotateRight")).IsEnabled
                    && ((Button)window.FindName("Rotate")).IsEnabled && Array.IndexOf(new[]{"0°","90°","180°","270°"},angle)>=0;
                Console.WriteLine("Connected rotation controls (read only): "+ready+" / "+angle);
                passed=passed && ready;
                if(passed) Capture((FrameworkElement)window.Content,"lan-connected");
                window.Close();
                return;
            }
            if(wifi)
            {
                if((clock.Elapsed-switched).TotalSeconds<3)return;
                tick.Stop();
                bool wireless=((Button)window.FindName("Settings")).IsVisible &&
                    !((TextBox)window.FindName("Address")).IsVisible &&
                    ((Button)window.FindName("Advanced")).IsEnabled &&
                    ((Button)window.FindName("Advanced")).IsVisible &&
                    !((Button)window.FindName("PairToggle")).IsVisible &&
                    !((Button)window.FindName("Install")).IsEnabled;
                Console.WriteLine((shared?"Shared LAN UI: ":"Hotspot settings and pairing UI: ")+wireless);
                passed=passed&&wireless;
                if(!shared)
                {
                    shared=true;switched=clock.Elapsed;
                    ((Button)window.FindName("LanMode")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
                    tick.Start();return;
                }
                if(checkLan && passed)
                {
                    // Only reuse an already authorized ADB route. Never initiate pairing or a new network transport.
                    string found=((TextBlock)window.FindName("Connection")).Text;
                    var connect=(Button)window.FindName("Connect");
                    if(found!="已找到授权过的屏幕" || !connect.IsEnabled || ((PasswordBox)window.FindName("Pin")).IsVisible)
                    {
                        Console.Error.WriteLine("No unique existing session: "+found);
                        passed=false;window.Close();return;
                    }
                    Capture((FrameworkElement)window.Content,"lan-found");
                    binding=true;
                    connect.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
                    tick.Start();return;
                }
                window.Close();
                return;
            }
            var status=((TextBlock)window.FindName("Connection")).Text;
            var body=(FrameworkElement)window.Content;
            if(status.Contains("正在检测"))return;
            tick.Stop();
            bool loaded=((Button)window.FindName("Choose")).IsEnabled;
            bool idle=!((Button)window.FindName("Install")).IsEnabled &&
                ((Button)window.FindName("Start")).Visibility==Visibility.Collapsed;
            var rotate=(Button)window.FindName("Rotate");
            var left=(Button)window.FindName("RotateLeft");
            var right=(Button)window.FindName("RotateRight");
            var restore=(Button)window.FindName("RestoreDirection");
            bool safe=rotate.IsVisible && left.IsVisible && right.IsVisible && !restore.IsEnabled &&
                (status.Contains("已授权") || (!rotate.IsEnabled && !left.IsEnabled && !right.IsEnabled));
            Console.WriteLine("Screen rotation controls / idle safety: "+safe);
            idle=idle && safe;
            Console.WriteLine("Shipped EXE: "+(loaded?"ready":"load failed")+" / "+status);
            Console.WriteLine("Initial download disabled + start hidden: "+idle);
            if(!loaded)Console.WriteLine(((TextBlock)window.FindName("Detail")).Text);
            if(status=="请连接安卓板")
            {
                Capture(body,"release");
            }
            var pairingButton=(Button)window.FindName("PairByCode");
            var quickCode=(PasswordBox)window.FindName("QuickPin");
            bool popup=pairingButton.IsEnabled && pairingButton.IsVisible;
            pairingButton.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            window.UpdateLayout();
            popup=popup && quickCode.IsVisible && quickCode.IsEnabled && quickCode.MaxLength==6
                && !((TextBox)window.FindName("Address")).IsVisible && !((Button)window.FindName("QuickConnect")).IsEnabled;
            Capture(body,"quick-launch");
            ((Button)window.FindName("QuickCancel")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
            popup=popup && !quickCode.IsVisible;
            Console.WriteLine("Fixed code-only pairing popup and cancellation: "+popup);
            passed=loaded && idle && status!="连接检测未完成" && panel!=null && popup;
            if(passed)
            {
                wifi=true;switched=clock.Elapsed;
                ((Button)window.FindName("WifiMode")).RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
                tick.Start();return;
            }
            window.Close();
        };
        tick.Start();
        exe.EntryPoint.Invoke(null,null);
        if (!passed) return 1;

        // Inspect APKs with the embedded tools from the actual WinExe, without sending anything to the device.
        object tools=exe.GetType("RadarUsb.Tools").GetMethod("Prepare").Invoke(null,null);
        var type=exe.GetType("RadarUsb.Selection");
        bool requireApproved=Array.IndexOf(args,"--require-approved")>=0;
        foreach(string file in args)
        {
            if(file=="--check-lan-session" || file=="--require-approved")continue;
            using (IDisposable selection=(IDisposable)Activator.CreateInstance(type,new object[]{Path.GetFullPath(file),tools}))
            {
                var version=type.GetField("Version").GetValue(selection);
                var name=version.GetType().GetField("Name").GetValue(version);
                var code=version.GetType().GetField("Code").GetValue(version);
                var package=(string)version.GetType().GetField("PackageName").GetValue(version);
                Console.WriteLine("Read-only package check: "+Path.GetFileName(file)+" -> "+package+" "+name+" ("+code+")"+version.GetType().GetProperty("Badge").GetValue(version,null));
                if(requireApproved && String.IsNullOrEmpty((string)version.GetType().GetProperty("Certificate").GetValue(version,null)))
                {
                    Console.Error.WriteLine("Release missing from embedded catalogue: "+Path.GetFileName(file));
                    return 1;
                }
            }
        }
        return 0;
    }
}
