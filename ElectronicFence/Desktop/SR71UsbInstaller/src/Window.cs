using System;
using System.IO;
using System.Reflection;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Markup;
using System.Windows.Media;
using System.Windows.Threading;
using Microsoft.Win32;

namespace RadarUsb
{
    internal sealed partial class Panel
    {
        public readonly Window View;
        readonly DispatcherTimer timer = new DispatcherTimer();
        readonly object wire = new object();
        readonly Button choose, install, start, retry;
        readonly ProgressBar progress;
        readonly Func<ICommands> factory;
        ICommands tools;
        Bridge bridge;
        Board board = new Board(Link.Missing), verified, selectedFor;
        Selection selected;
        string TargetPackage
        {
            get { return selected!=null ? selected.Version.PackageName :
                verified!=null ? verified.Current.PackageName : Release.Id; }
        }
        bool busy, polling, closed, showResult;
        int epoch, ticks;

        T Get<T>(string name) where T : class { return (T)View.FindName(name); }
        TextBlock Label(string name) { return Get<TextBlock>(name); }
        static Brush Ink(string hex) { return (Brush)new BrushConverter().ConvertFromString(hex); }

        public Panel(Func<ICommands> create, Func<WifiNetwork[]> networkReader=null)
        {
            factory = create;
            ConfirmDowngrade = AskDowngrade;
            ConfirmSwap = AskSwap;
            var asm = Assembly.GetExecutingAssembly();
            using (var stream = asm.GetManifestResourceStream("view"))
                View = (Window)XamlReader.Load(stream);
            using (var icon = System.Drawing.Icon.ExtractAssociatedIcon(asm.Location))
                if (icon != null) View.Icon = System.Windows.Interop.Imaging.CreateBitmapSourceFromHIcon(
                    icon.Handle, Int32Rect.Empty, System.Windows.Media.Imaging.BitmapSizeOptions.FromEmptyOptions());
            View.MaxHeight = Math.Max(465, SystemParameters.WorkArea.Height);
            choose = Get<Button>("Choose"); install = Get<Button>("Install");
            start = Get<Button>("Start"); retry = Get<Button>("Retry");
            progress = Get<ProgressBar>("Progress");
            readNetworks=networkReader??WifiNetwork.Active;
            SetupNetworkControls();
            SetupQuickPair();
            SetupRotation();
            Get<Button>("Help").Click += (s,e) => {
                var help = Get<Border>(wirelessMode?"WifiGuide":"Guide");
                help.Visibility = help.Visibility == Visibility.Visible ? Visibility.Collapsed : Visibility.Visible;
                Get<Button>("Help").Content = help.Visibility == Visibility.Visible ? "收起帮助" : "连接帮助";
                Get<ScrollViewer>("Scroll").ScrollToHome();
            };
            choose.Click += (s,e) => {
                var picker = new OpenFileDialog {
                    Title = "选择雷达主程序或后摄识别试验 APK",
                    Filter = "安卓安装包 (*.apk;*.apk.1.1)|*.apk;*.apk.1.1",
                    Multiselect = false, CheckFileExists = true, RestoreDirectory = true
                };
                if (picker.ShowDialog(View) == true) SelectFile(picker.FileName);
            };
            install.Click += (s,e) => InstallSelected();
            start.Click += (s,e) => RunInstalled();
            retry.Click += (s,e) => {
                if (bridge == null) Initialize();
                else if(wirelessMode && board.Ready) SetMode(true,shared);
                else Poll(true);
            };
            timer.Interval = TimeSpan.FromSeconds(2.5);
            timer.Tick += (s,e) => Poll(false);
            View.Loaded += (s,e) => Initialize();
            View.Closing += (s,e) => {
                if (busy) { e.Cancel = true; Label("Note").Text = "请等待当前操作结束后关闭"; return; }
                closed = true;
                Get<PasswordBox>("Pin").Clear();
                quickPin.Clear();
                timer.Stop();
                if (selected != null) selected.Dispose();
            };
            Buttons();
        }

        internal Func<Board,Release,bool> ConfirmSwap;
        bool SwapSelected
        {
            get { return board.Ready && selected!=null && Approved.Different(board.Current,selected.Version); }
        }

        bool AskSwap(Board target, Release next)
        {
            var old=target.Current;
            string text = target.Hint+"\n\n"+old.Origin+" "+old.Display+"  →  "+next.Origin+" "+next.Display+
                "\n签名指纹前 8 位    "+old.Certificate.Substring(0,8)+"  →  "+next.Certificate.Substring(0,8)+
                "\n\n新包已传完并校验。继续会先卸载原程序，停止监测和报警，并删除应用数据。"+
                "区域设置、录像、报警记录和默认桌面可能丢失。\n\n若安装失败，板上可能没有雷达程序，无法自动还原。"+
                "\n\n请确认已独立驻车停机或在台架上，已备份并接受数据丢失。\n是否卸载原程序并安装所选版本？";
            return MessageBox.Show(View,text,"确认卸载并换装 SR71Radar",MessageBoxButton.YesNo,
                MessageBoxImage.Warning,MessageBoxResult.No)==MessageBoxResult.Yes;
        }

        internal Func<Release,Release,bool> ConfirmDowngrade;
        bool DowngradeSelected
        {
            get { return board.Ready && selected!=null && selected.Version.IsOlderThan(board.Current); }
        }

        bool AskDowngrade(Release from, Release to)
        {
            string text = String.Format("将 " + to.App + " 从 {0}（版本号 {1}）降至 {2}（版本号 {3}）。\n\n" +
                (to.Camera ? "仅降级后摄识别试验，雷达程序不变。\n" :
                "安装会中断监测和报警。仅在车辆停机并独立驻车或台架维护时操作。\n") +
                "助手不会卸载或清除数据。旧版可能无法读取新版配置和记录，请先备份。\n\n是否继续降级？",
                from.Display,from.Code,to.Display,to.Code);
            return MessageBox.Show(View,text,"确认降级安装",MessageBoxButton.YesNo,
                MessageBoxImage.Warning,MessageBoxResult.No)==MessageBoxResult.Yes;
        }

        void Buttons()
        {
            bool canStart = verified != null && verified.Same(board);
            Release picked=canStart ? verified.Current : selected==null ? null : selected.Version;
            Label("AppTarget").Text=picked==null ? "自动识别雷达或后摄 APK" : picked.App;
            Label("AppTarget").ToolTip=picked==null ? null : picked.PackageName;
            start.Content=picked!=null && picked.Camera ? "启动后摄试验" : "启动雷达程序";
            Label("InstalledCaption").Text=(picked==null ? (board.PackageName==Release.CameraId ? "板上后摄版本" : "板上雷达版本") : "板上版本")+(board.Current==null ? "" : board.Current.Badge);
            Label("TargetCaption").Text=(canStart ? "本次安装版本" : "待安装版本")+(picked==null ? "" : picked.Badge);
            Label("InstalledCaption").ToolTip=board.Current==null ? null : board.Current.Certificate;
            Label("TargetCaption").ToolTip=picked==null ? null : picked.Certificate;
            choose.IsEnabled = !busy && tools != null;
            install.IsEnabled = !busy && board.Ready && selected != null && board.PackageName==TargetPackage && !canStart;
            install.Content = selected!=null && selected.Transfer.Pending ? "继续下载" :
                SwapSelected ? "准备换装" : DowngradeSelected ? "降级安装" : "一键下载";
            install.Visibility = canStart ? Visibility.Collapsed : Visibility.Visible;
            start.Visibility = canStart ? Visibility.Visible : Visibility.Collapsed;
            start.IsEnabled = !busy && canStart;
            retry.IsEnabled = !busy;
            Label("Note").Text = canStart ? "确认现场条件后再启动" : wirelessMode ? "安装期间请保持网络连接" : "安装期间请保持 USB 连接";
            NetworkButtons();
            QuickButtons();
            RotationButtons();
        }

        void Message(string title, string detail, bool error, int percentage)
        {
            Label("Status").Text = title;
            Label("Status").Foreground = Ink(error ? "#AD4326" : percentage == 100 ? "#006E5C" : "#162F43");
            Label("Detail").Text = detail;
            progress.Foreground = Ink(error ? "#C85D36" : "#007A68");
            progress.Value = percentage;
        }

        void ReadyMessage()
        {
            if (showResult || busy) return;
            if (!board.Ready) Message("等待连接", wirelessMode ? "请先连接安卓板。首次使用可点击右上角「连接帮助」。" : "如未能识别设备，请点击右上角的「连接帮助」。", false, 0);
            else if (selected == null) Message("请选择安装包", "选择雷达或后摄 APK，助手会自动识别应用并读取对应版本。", false, 0);
            else if (SwapSelected) Message("签名不同，需卸载后换装", "先传包并校验，再单独确认卸载。换装会清除应用数据并中断监测，请停机备份。", true, 0);
            else if (DowngradeSelected) Message("已选择较低版本", "确认降级后保留数据覆盖安装。旧版可能无法读取新版数据，请先备份。", true, 0);
            else if (selected.Version.Camera) Message("后摄识别试验 · 准备就绪", "仅安装或更新后摄应用，保留雷达主程序。安装后可单独启动。", false, 0);
            else if (board.Current!=null && (selected.Version.Certificate=="" || board.Current.Certificate==""))
                Message("签名未核验，仅可尝试覆盖", "如需更换签名，请使用已收录两个版本的下载助手。普通覆盖失败不会卸载原程序。", true, 0);
            else Message("准备就绪", "请确认目标设备和安装包。点击「一键下载」后才会开始安装。", false, 0);
        }

        void Working(string title)
        {
            busy = true; ++epoch; showResult = false;
            progress.IsIndeterminate = true;
            Message(title, "请保持连接，操作完成后会在此显示结果。", false, 0);
            Buttons();
        }

        void Complete()
        {
            busy = false;
            progress.IsIndeterminate = false;
            Buttons();
            ReadyMessage();
            if(board.Ready && !directionChecked) RefreshDirection();
        }

        void Error(string title, string detail)
        {
            showResult = true;
            Message(title, detail, true, 0);
        }

        void ClearFile()
        {
            recoverDownload=false;
            if (selected != null) selected.Dispose();
            selected = null;
            selectedFor = null;
            Label("Filename").Text = "请手动选择 APK 文件";
            Label("Filename").ToolTip = null;
            Label("Target").Text = "—";
        }

        internal void Display(Board next)
        {
            if (selected != null && next.Ready)
            {
                if (selectedFor == null) selectedFor = next;
                else if (!selectedFor.Same(next))
                {
                    ClearFile();
                    Error("设备连接已更换", "为防止误装，请确认目标安卓板，再重新选择 APK。");
                }
            }
            if (verified != null && (!verified.Same(next) ||
                !verified.Current.Same(next.Current)))
            {
                verified = null;
                showResult = false;
                ClearFile();
            }
            if(!next.Same(board)) ResetDirection();
            board = next;
            Label("Connection").Text = next.Title;
            Label("Hint").Text = next.Hint;
            if(wirelessMode && !next.Ready) ConnectionPrompt(next.State);
            Get<System.Windows.Shapes.Ellipse>("Dot").Fill = Ink(next.Ready ? "#008568" :
                next.State == Link.Fault ? "#C85D36" : "#C88116");
            Label("Installed").Text = next.Current == null ? (next.Ready ? "未安装或未读到" : "—") : next.Current.Display;
            Buttons(); ReadyMessage();
            if(board.Ready && !busy && !readingDirection && !directionChecked) RefreshDirection();
        }

        async void Initialize()
        {
            if (busy || bridge != null) return;
            Working("正在准备安卓工具");
            try
            {
                tools = await Task.Run(factory);
                bridge = new Bridge(tools);
                timer.Start();
            }
            catch (Exception ex)
            {
                Display(new Board(Link.Fault));
                Error("安卓工具准备失败", "请检查磁盘空间和用户目录权限，点击「重新检测」。" + ex.Message);
            }
            finally { Complete(); }
            if (bridge != null) Poll(true);
        }

        async void Poll(bool full)
        {
            if (busy || closed || polling || bridge == null) return;
            polling = true;
            int stamp = epoch;
            var active = bridge;
            try
            {
                if(quickOpen)
                {
                    var discovery=quickWireless;
                    try
                    {
                        var result=await Task.Run(()=>{lock(wire)return discovery.Discover();});
                        if(!closed && stamp==epoch) ShowQuickDiscovery(result);
                    }
                    catch(Exception)
                    {
                        if(!closed && stamp==epoch) ShowQuickDiscovery(null);
                    }
                    return;
                }
                if (wirelessMode && !bound)
                {
                    if(manual) return;
                    var wireless=network;
                    var results=await Task.Run(()=>{lock(wire)return wireless.Discover();});
                    if(closed || stamp!=epoch) return;
                    var previousTarget=Recovering;
                    if(previousTarget!=null) await CheckRecovery(wireless,results,previousTarget,stamp);
                    else ShowDiscovered(results);
                    return;
                }
                Board previous = board;
                string packageName=TargetPackage;
                var next = await Task.Run(() => {
                    lock (wire)
                    {
                        var probe = active.Detect(false);
                        if (!probe.Ready) return probe;
                        if (full || previous.PackageName!=packageName || !probe.Same(previous) || (++ticks % 6 == 0))
                            return active.Detect(true,packageName:packageName);
                        return new Board(Link.Ready, probe.Serial, probe.Route, probe.Model, previous.Current,probe.Address,packageName);
                    }
                });
                if (!closed && stamp == epoch)
                {
                    Display(next);
                    if(next.Ready && !readingDirection && (full || ticks%6==0)) RefreshDirection();
                }
            }
            catch (Exception ex)
            {
                if (!closed && stamp == epoch)
                {
                    Display(new Board(Link.Fault));
                    Label("Hint").Text = wirelessMode ? "请检查网络连接和无线调试，或改用 USB。" : "请检查 USB 驱动和安卓工具。" + ex.Message;
                }
            }
            finally { polling = false; }
        }

        internal async void SelectFile(string file)
        {
            if (busy || tools == null) return;
            verified = null;
            Working("正在读取安装包");
            ClearFile();
            Label("Filename").Text = "正在读取…";
            try
            {
                selected = await Task.Run(() => new Selection(file, tools));
                selectedFor = board.Ready ? board : null;
                Label("Filename").Text = selected.FileName;
                Label("Filename").ToolTip = file;
                Label("Target").Text = selected.Version.Display;
                if (board.Ready && board.PackageName!=TargetPackage)
                {
                    // Keep the transport pinned while switching the package being inspected.
                    string packageName=TargetPackage;
                    var active=bridge;
                    var next=await Task.Run(()=>{lock(wire)return active.Detect(true,packageName:packageName);});
                    Display(next);
                }
            }
            catch (Exception ex)
            {
                ClearFile();
                Label("Filename").Text = "请重新选择 APK 文件";
                Error("无法使用这个文件", ex.Message);
            }
            finally { Complete(); }
        }

        internal async void InstallSelected()
        {
            if (busy || selected == null || !board.Same(selectedFor) || board.PackageName!=TargetPackage || verified != null) return;
            Board target = board;
            bool swap = SwapSelected;
            bool downgrade = !swap && DowngradeSelected;
            Working(downgrade ? "等待确认降级" : "正在准备下载");
            try
            {
                if (downgrade && !ConfirmDowngrade(target.Current,selected.Version))
                {
                    showResult=true;
                    Message("已取消降级","未提交安装，板上版本保持不变。",false,
                        selected.Transfer.Pending ? selected.Transfer.Percentage : 0);
                    return;
                }
                recoverDownload=target.Paired;
                var result = await Task.Run(() => {
                    lock (wire)
                        return bridge.Install(target, selected,
                            title => View.Dispatcher.Invoke(() => {
                                Label("Status").Text=title;
                                if(selected.Transfer.Pending && selected.Transfer.Size>0 && selected.Transfer.Sent==selected.Transfer.Size)
                                    Label("Detail").Text="请保持连接，等待安卓板返回结果。";
                            }),
                            (sent,size) => View.Dispatcher.Invoke(() => {
                                progress.IsIndeterminate=false;
                                Message((target.Wifi ? "正在无线传输 · " : "正在通过 USB 暂存 · ")+(sent*100/size)+"%",
                                    String.Format("已传 {0:0.0} / {1:0.0} MiB，"+(swap ? "校验完成后需单独确认卸载。" : "校验通过后才会安装。"),sent/1048576.0,size/1048576.0),
                                    false,(int)(sent*100/size));
                            }), downgrade, (from,to) => View.Dispatcher.Invoke(() => ConfirmSwap(from,to)));
                });
                showResult = true;
                if (result.Ok)
                {
                    verified = result.Device;
                    selected.Dispose();
                    selected = null;
                    selectedFor = null;
                    Display(verified);
                }
                Message(result.Title, result.Detail, !result.Ok, result.Ok ? 100 :
                    selected.Transfer.Pending ? selected.Transfer.Percentage : 0);
            }
            catch (Exception ex) { Error("未确认安装结果", "请核对设备和板上版本。" + ex.Message); }
            finally { Complete(); }
            Poll(true);
        }

        internal async void RunInstalled()
        {
            if (busy || verified == null || !verified.Same(board)) return;
            Board target = verified;
            Working("正在启动 " + target.Current.App);
            try
            {
                var result = await Task.Run(() => { lock (wire) return bridge.Start(target); });
                showResult = true;
                Message(result.Title, result.Detail, !result.Ok, 100);
            }
            catch (Exception ex) { Error("已安装，启动未确认", ex.Message); }
            finally { Complete(); }
            Poll(true);
        }
    }

    internal static class Program
    {
        [STAThread]
        public static void Main()
        {
            bool first;
            using (var mutex = new Mutex(true, @"Local\SR71Radar_Usb_Installer_1", out first))
            {
                if (!first) { MessageBox.Show("下载助手已打开，请切换到原窗口。", "安卓板下载助手"); return; }
                try
                {
                    var app = new Application();
                    var ui = new Panel(Tools.Prepare);
                    app.Run(ui.View);
                }
                catch (Exception ex) { MessageBox.Show("程序无法继续运行。\n" + ex.GetBaseException().Message, "安卓板下载助手"); }
                finally { mutex.ReleaseMutex(); }
            }
        }
    }
}
