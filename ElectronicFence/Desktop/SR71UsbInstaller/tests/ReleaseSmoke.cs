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
    [STAThread]
    static int Main(string[] args)
    {
        // Run the release entry point unchanged. Do not invoke install or start.
        var exe=Assembly.LoadFile(Path.GetFullPath("SR71Radar-USB.exe"));
        var clock=Stopwatch.StartNew();
        var tick=new DispatcherTimer{Interval=TimeSpan.FromMilliseconds(150)};
        var panel=exe.GetType("RadarUsb.Panel");
        bool passed=false, wifi=false, shared=false;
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
            var restore=(Button)window.FindName("RestoreDirection");
            bool safe=rotate.IsVisible && !restore.IsEnabled &&
                (status.Contains("已授权") || !rotate.IsEnabled);
            Console.WriteLine("Screen rotation controls / idle safety: "+safe);
            idle=idle && safe;
            Console.WriteLine("Shipped EXE: "+(loaded?"ready":"load failed")+" / "+status);
            Console.WriteLine("Initial download disabled + start hidden: "+idle);
            if(!loaded)Console.WriteLine(((TextBlock)window.FindName("Detail")).Text);
            if(status=="请连接安卓板")
            {
                var img=new RenderTargetBitmap((int)body.ActualWidth,(int)body.ActualHeight,96,96,PixelFormats.Pbgra32);
                img.Render(body);
                var png=new PngBitmapEncoder();
                png.Frames.Add(BitmapFrame.Create(img));
                using(var file=File.Create(@"work\release.png"))png.Save(file);
            }
            passed=loaded && idle && status!="连接检测未完成" && panel!=null;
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
        foreach(string file in args)
        {
            using (IDisposable selection=(IDisposable)Activator.CreateInstance(type,new object[]{Path.GetFullPath(file),tools}))
            {
                var version=type.GetField("Version").GetValue(selection);
                var name=version.GetType().GetField("Name").GetValue(version);
                var code=version.GetType().GetField("Code").GetValue(version);
                Console.WriteLine("Read-only package check: "+Path.GetFileName(file)+" -> "+name+" ("+code+")");
            }
        }
        return 0;
    }
}
