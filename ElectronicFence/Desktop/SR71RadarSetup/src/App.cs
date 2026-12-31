using System;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Markup;
using System.Windows.Shapes;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using System.Reflection;
using System.IO;
using System.ComponentModel;
using System.Runtime.InteropServices;

[assembly: AssemblyTitle("SR71 雷达配置助手")]
[assembly: AssemblyProduct("SR71 雷达配置助手")]
[assembly: AssemblyVersion("1.1.2.0")]
namespace SR71 {
    static class App {
        [DllImport("kernel32.dll",CharSet=CharSet.Unicode)] static extern bool SetDllDirectory(string path);
        [STAThread] public static int Main(string[] args) {
            SetDllDirectory("");
            if(args.Length==1 && (args[0].StartsWith("--local-driver-") || args[0].StartsWith("--windows-update-")))
                return Drivers.Elevated(args[0]);
            if(args.Length!=0) return 2;
            bool first;
            using(var mutex=new Mutex(true,@"Local\SR71.Config.Wizard.1",out first)) {
                if(!first) {MessageBox.Show("雷达配置助手已打开，请切换到原窗口。","SR71");return 1;}
                try {
                    var app=new Application();
                    var panel=new PanelUi();
                    panel.Win.ContentRendered+=(s,e)=>panel.Begin();
                    return app.Run(panel.Win);
                } catch(Exception e) {
                    MessageBox.Show("程序无法启动。请确认电脑运行 Windows 10/11 并启用了 .NET Framework 4.8。\n"+e.GetBaseException().Message,"SR71");return 1;
                }
            }
        }
    }
    enum Stage { Find,Missing,Driver,Online,Reboot,Stopped,Guard,Detecting,Choose,Pre,Write,Off,On,Confirm,Done,Fault }
    sealed class PanelUi {
        internal readonly Window Win;
        readonly Button primary,secondary;
        readonly TextBlock heading,hint,reading,title;
        readonly Border note;
        readonly ProgressBar busy;
        readonly Grid directions;
        readonly TextBlock[] values=new TextBlock[3];
        readonly Ellipse[] marks=new Ellipse[3];
        readonly RadioButton[] radios=new RadioButton[4];
        readonly string[] names={"前","后","左","右"};
        readonly DispatcherTimer timer=new DispatcherTimer();
        int goal;
        bool started,closed,installTried;
        Stage phase;
        Box box;
        Prerequisites checks;
        Radar current;
        CancellationTokenSource cancel;
        IBus bus;
        readonly System.Diagnostics.Stopwatch live=new System.Diagnostics.Stopwatch();
        long lastState,lastBoxCheck;
        bool quitPending;
#if TEST
        internal IBus FakeBus;
        internal IClock TestClock;
#endif
        IBus OpenAdapter(){
#if TEST
            if(FakeBus!=null)return FakeBus;
#endif
            return new CanBus(box,false);
        }
        IClock Clock(){
#if TEST
            if(TestClock!=null)return TestClock;
#endif
            return new WallClock();
        }
        bool running;

        static SolidColorBrush ColorOf(string s) {
            var b=(SolidColorBrush)new BrushConverter().ConvertFromString(s);b.Freeze();return b;
        }
        T Get<T>(string name) where T:class {return (T)Win.FindName(name);}
        public PanelUi() {
            using(var s=Assembly.GetExecutingAssembly().GetManifestResourceStream("view")) Win=(Window)XamlReader.Load(s);
            var work=SystemParameters.WorkArea;
            if(work.Height>100 && work.Width>100){
                double k=Math.Min(1,Math.Min((work.Height-18)/Win.Height,(work.Width-14)/Win.Width));
                Win.MinWidth=Math.Min(Win.MinWidth,Win.Width*k);Win.MinHeight=Math.Min(Win.MinHeight,Win.Height*k);
                Win.Width*=k;Win.Height*=k;
            }
            primary=Get<Button>("Action");secondary=Get<Button>("Retry");heading=Get<TextBlock>("Heading");
            hint=Get<TextBlock>("Hint");reading=Get<TextBlock>("Reading");title=Get<TextBlock>("ConnectTitle");
            note=Get<Border>("Note");busy=Get<ProgressBar>("Busy");directions=Get<Grid>("Directions");
            using(var s=Assembly.GetExecutingAssembly().GetManifestResourceStream("icon"))
                Win.Icon=BitmapFrame.Create(s,BitmapCreateOptions.PreservePixelFormat,BitmapCacheOption.OnLoad);
            DrawControls();
            Get<Button>("Help").Click+=(s,e)=>MessageBox.Show(Win,
              "1. 先断电接线。只接一个 USB-CAN 盒子和一台单独供电的 SR71，CANH 接 CANH，CANL 接 CANL。不要接入整车总线。\n\n"+
              "2. 给雷达供电并接入 USB。请关闭其他 CAN 软件。若提示缺少驱动，先按提示安装，必要时再联网查找。\n\n"+
              "3. 确认只接一台，选择实际安装方向，再点配置。提示断电时，只关雷达电源，别拔 USB。等软件提示后给原雷达重新上电。\n\n"+
              "4. 确认实际完成断电操作，看到“配置已验证”后再断电换下一台。结果仅表示编号和输出模式已通过核对。\n\n"+
              "适配范围：致远 USBCAN（0471:1200）和创芯 WinUSB（04D8:0053）系列。若始终未识别，请核对盒子铭牌及 USB 接口。","接线与操作帮助",MessageBoxButton.OK,MessageBoxImage.Information);
            timer.Interval=TimeSpan.FromMilliseconds(1450);
            timer.Tick+=(s,e)=>AutoFind();
            primary.Click+=(s,e)=>Next();
            secondary.Click+=(s,e)=>Restart();
            Win.Closing+=Closing;
            Show(Stage.Find,null);
        }
        void DrawControls(){
            var g=Get<Grid>("StatusGrid");
            string[] labels={"USB-CAN 盒子","驱动服务","SR71 雷达"};
            for(int i=0;i<3;i++){
                g.RowDefinitions.Add(new RowDefinition());
                marks[i]=new Ellipse{Width=10,Height=10,VerticalAlignment=VerticalAlignment.Top,HorizontalAlignment=HorizontalAlignment.Left,Margin=new Thickness(0,7,0,0)};
                Grid.SetRow(marks[i],i);g.Children.Add(marks[i]);
                var group=new StackPanel{Margin=new Thickness(23,0,0,0)};
                group.Children.Add(new TextBlock{Text=labels[i],FontSize=15,FontWeight=FontWeights.DemiBold,Foreground=Brushes.White});
                values[i]=new TextBlock{Margin=new Thickness(0,6,0,0),FontSize=13,TextWrapping=TextWrapping.Wrap};
                group.Children.Add(values[i]);Grid.SetRow(group,i);g.Children.Add(group);
            }
            for(int i=0;i<2;i++){directions.RowDefinitions.Add(new RowDefinition()); directions.ColumnDefinitions.Add(new ColumnDefinition());}
            for(int i=0;i<4;i++){
                var r=radios[i]=new RadioButton{GroupName="side",Style=(Style)Win.FindResource("choice"),Tag=i+1,
                   Margin=new Thickness(i%2*6,i/2*6,(1-i%2)*6,(1-i/2)*6)};
                r.Checked+=(s,e)=>{goal=(int)((RadioButton)s).Tag; if(phase==Stage.Choose) Show(phase,null);};
                var line=new StackPanel{Orientation=Orientation.Horizontal};
                var path=new System.Windows.Shapes.Path{Data=Geometry.Parse("M 0 9 L 9 0 L 18 9 M 9 0 L 9 19"),Stroke=ColorOf("#00796B"),StrokeThickness=2.3,
                    StrokeStartLineCap=PenLineCap.Round,StrokeEndLineCap=PenLineCap.Round,StrokeLineJoin=PenLineJoin.Round,
                    RenderTransformOrigin=new Point(.5,.5),RenderTransform=new RotateTransform(new double[]{0,180,270,90}[i]),VerticalAlignment=VerticalAlignment.Center};
                line.Children.Add(path);
                line.Children.Add(new TextBlock{Text=names[i]+"雷达",FontSize=17,FontWeight=FontWeights.DemiBold,Margin=new Thickness(14,0,12,0),VerticalAlignment=VerticalAlignment.Center});
                line.Children.Add(new TextBlock{Text="ID "+(i+1),FontSize=13,Foreground=ColorOf("#506E79"),VerticalAlignment=VerticalAlignment.Center});
                r.Content=line;Grid.SetRow(r,i/2);Grid.SetColumn(r,i%2);directions.Children.Add(r);
            }
        }
        void Lamp(int i,int kind,string text){
            marks[i].Fill=ColorOf(new[]{"#74939C","#51DBAD","#FFC573","#8DCBFA"}[kind]);
            values[i].Foreground=ColorOf(new[]{"#B3CDD2","#AFF2D9","#FFDAA5","#C6E5FA"}[kind]);values[i].Text=text;
        }
        void Status(string name,string value,string color) {
            var label=Get<TextBlock>(name);
            label.Text=value;label.Foreground=ColorOf(color);
        }
        void ShowEnvironment(bool installing) {
            const string ok="#006E58",wait="#296489",bad="#AB4806";
            bool pending=checks==null;
            bool net=!pending && checks.NetReady,lib=!pending && checks.LibraryReady(box);
            bool reboot=phase==Stage.Reboot;
            bool unknown=box==null && (phase==Stage.Stopped || phase==Stage.Fault);
            bool ready=box!=null && box.Ready && !reboot;
            bool warning=!pending && (!net || !lib || unknown || (box!=null && !ready && !installing));
            bool all=net && lib && ready;
            string summary=pending?"正在检查":!net?"检查 .NET":!lib?"通信库异常":
                installing?"正在安装":reboot?"需要重启":unknown?"检查未完成":box==null?"等待接入":ready?"环境已就绪":box.Error==28?"缺少驱动":"检查驱动";
            string color=warning?bad:all?ok:wait;
            Status("EnvSummary",summary,color);
            var glyph=Get<System.Windows.Shapes.Path>("EnvGlyph");
            glyph.Stroke=ColorOf(color);
            glyph.Data=Geometry.Parse(warning?"M 0,0 L 0,9 M 0,14 L 0,15":all?"M 0,8 L 6,14 L 17,2":
                "M 9,0 A 9,9 0 1 1 8.99,0 M 9,4 L 9,9 L 13,11");
            Get<Border>("EnvBadge").Background=ColorOf(warning?"#FFF0DB":all?"#D9F5EB":"#E5EFF8");
            Status("NetStatus",pending?"检查中…":checks.NetText,pending?wait:net?ok:bad);
            Status("LibraryStatus",pending?"检查中…":checks.LibraryText(box),pending?wait:lib?ok:bad);
            Status("DriverStatus",pending?"检查中…":reboot?"需重启电脑":unknown?"无法确认":Prerequisites.DriverText(box,installing),
                reboot||unknown?bad:box==null||installing?wait:ready?ok:bad);
        }
        string Selected {get{return goal==0?"":names[goal-1]+"雷达";}}
        void Show(Stage s,string issue) {
            phase=s;
            timer.Interval=TimeSpan.FromMilliseconds(s==Stage.Choose?50:1450);
            bool has=box!=null,driver=has && box.Ready;
            bool waiting=s==Stage.Find||s==Stage.Detecting||s==Stage.Pre||s==Stage.Write||s==Stage.Off||s==Stage.On;
            Get<Button>("Help").IsEnabled=!waiting;
            bool failed=s==Stage.Stopped||s==Stage.Fault||s==Stage.Reboot;
            bool install=s==Stage.Driver||s==Stage.Online;
            bool installing=s==Stage.Find && installTried && has;
            ShowEnvironment(installing);
            bool successful=s==Stage.Done;
            title.Text=successful?"复验通过":failed?"请检查提示":!has?"等待接入":installing?"正在安装驱动":!driver?"驱动待安装":s==Stage.Off||s==Stage.On?"等待复验":current!=null?"设备已连接":"盒子已就绪";
            Lamp(0,has?1:0,has?box.Title:"未识别到支持的设备");
            if(s==Stage.Reboot)Lamp(1,2,"等待电脑重启");
            else Lamp(1,driver?1:installing?3:has?2:0,driver?box.Service+" · 已启动":installing?"正在安装…":install?"尚未就绪":has?"请检查驱动":"等待盒子连接");
            Lamp(2,failed?2:s==Stage.On?3:current!=null?1:s==Stage.Detecting?3:0,failed?"检测已停止":s==Stage.On?"等待重新上电":s==Stage.Off?"等待断电":current!=null?"CAN"+(current.Port+1)+"   ·   固件 "+current.Version:s==Stage.Detecting?"正在读取状态…":"待检测");
            reading.Text=current==null?"—":s==Stage.On?"等待重新读取…":current.Label;
            string action="等待设备连接",head="",body="";
            bool allow=false;
            switch(s){
                case Stage.Find: head="正在检查运行环境";body="请将 USB-CAN 盒子插入电脑。";break;
                case Stage.Missing:head="请插入 USB-CAN 盒子";body="接入后会自动检测。若已插入仍无反应，请换一个 USB 口，或检查盒子型号是否支持。";break;
                case Stage.Driver: head="需要安装设备驱动";body="请确认插入的是 "+box.Title+" 对应的 CAN 盒子。点下方按钮安装随包驱动，Windows 询问时选择“是”。";action="安装驱动";allow=true;break;
                case Stage.Online:head="本地驱动未就绪";body=issue??"请先确认网络已连接。将从 Windows 更新查找匹配此盒子的驱动，也可重新检测。";action="联网查找并安装驱动";allow=true;break;
                case Stage.Reboot:head="驱动需要重启电脑";body="请保存工作并手动重启电脑，再打开配置助手检查驱动。";action="关闭助手";allow=true;break;
                case Stage.Guard: head="请确认只接了一台雷达";body="请将一台 SR71 单独接到盒子上并供电。相同编号的雷达可能无法区分，确认只有一台后再继续。";action="已确认单台，检测雷达";allow=true;break;
                case Stage.Detecting:head="正在读取雷达";body="正在核对雷达编号、输出模式和通信通道。请保持供电。";action="检测中…";break;
                case Stage.Choose:
                    if(goal==0){head="雷达已连接，请选安装方向";body="选好方向后会先显示需要修改的参数。";action="请选择安装方向";}
                    else {
                        bool same=current.Matches(goal);
                        head=same?"当前设置符合要求":Selected+"   ·   ID "+goal+"   ·   Object";
                        body=same?"将跳过写入，直接进入断电保存验证。":"本次只修改"+(current.Id!=goal?(current.Output==1?"雷达编号":"雷达编号和输出模式"):"输出模式")+"。写入期间请保持供电。";
                        action=same?"开始保存验证":"一键配置"+Selected;allow=true;
                    }break;
                case Stage.Pre:head="正在核对设备";body=issue;action="正在核对…";break;
                case Stage.Write:head="正在等待雷达确认";body=issue;action="正在配置，请勿断电";break;
                case Stage.Off:head="请给雷达断电";body=issue+"请保持 USB 连接，关闭雷达电源，等本页提示再上电（约 4 秒）。";action="等待雷达断电…";break;
                case Stage.On:head="请给同一台雷达重新上电";body="保持 USB 盒子连接，给原雷达供电。将自动读取新参数，请勿换雷达。";action="等待雷达回复…";break;
                case Stage.Confirm:head="读回参数一致，请确认断电操作";body=(issue??"")+"请确认同一台雷达实际断电后又上电。如果只是通信中断，请重新检测。";action="我已给原雷达断电并重新上电";allow=true;break;
                case Stage.Done:head=Selected+"配置已验证";body="重新上电后读回 ID "+goal+"、Object 模式，存储状态正常。请先断电再更换下一台雷达。";action="配置下一台";allow=true;break;
                case Stage.Stopped:case Stage.Fault:head=s==Stage.Fault?"配置尚未验证":checks!=null && checks.BlockReason(box)!=null?"运行环境未就绪":"设备未就绪";body=issue;action="检查后重新检测";allow=true;break;
            }
            hint.Text=body;heading.Text=head;primary.Content=action;primary.IsEnabled=allow;
            directions.IsEnabled=s==Stage.Choose;
            secondary.Content=waiting?"停止检测":"重新检测";secondary.IsEnabled=s!=Stage.Write && s!=Stage.Pre && s!=Stage.Find;
            secondary.Visibility=failed||successful?Visibility.Collapsed:Visibility.Visible;
            Grid.SetColumn(primary,failed||successful?0:2);Grid.SetColumnSpan(primary,failed||successful?3:1);
            bool warning=failed||install||s==Stage.Off||s==Stage.Guard;
            note.Background=ColorOf(warning?"#FFF4E3":successful||s==Stage.Confirm?"#E1F6EE":"#EEF5FA");
            heading.Foreground=ColorOf(warning?"#874507":successful||s==Stage.Confirm?"#006952":"#183F59");
            busy.Visibility=waiting?Visibility.Visible:Visibility.Collapsed;
        }
        internal void Begin() {
            if(started)return;started=true;timer.Start();CheckEnvironment();
        }
        void CheckEnvironment(){
            checks=null;Show(Stage.Find,null);
            Prerequisites result=null;
            Work(token=>{result=Prerequisites.Scan();},()=>{checks=result;AutoFind();},false);
        }
        void AutoFind() {
            if(!running && !closed && phase==Stage.Choose) {
                try {
                    if(live.ElapsedMilliseconds-lastBoxCheck>1000) {
                        bus.EnsurePresent();lastBoxCheck=live.ElapsedMilliseconds;
                    }
                    foreach(Frame f in bus.Poll()) {
                        if(Protocol.Sensor(f.Id)<0) continue;
                        if(Protocol.IsPowerOn(f))
                            throw new CheckFailed("检测到雷达重新上电。请检查供电，等雷达稳定后重新检测。");
                        if(f.Port!=current.Port || Protocol.Sensor(f.Id)!=current.Id)
                            throw new CheckFailed("原为 CAN"+(current.Port+1)+" / ID "+current.Id+"，又收到 "+f.Source+"。请断电后只接一台雷达和一个通道，再重新检测。");
                        if(f.Id==0x201+current.Id*16) {
                            var check=Protocol.Decode(f);
                            if(check.Output!=current.Output)throw new CheckFailed("输出模式发生变化，请重新检测。");
                            lastState=live.ElapsedMilliseconds;
                        }
                    }
                    if(live.ElapsedMilliseconds-lastState>4500) throw new CheckFailed("雷达状态已过期。请检查供电和 CAN 线，再重新检测。");
                } catch(Exception ex) { Fault(ex); }
                return;
            }
            if(running||closed||!(phase==Stage.Find||phase==Stage.Guard||phase==Stage.Missing||phase==Stage.Driver||phase==Stage.Online))return;
            try{
                var next=Box.Find();
                if(phase!=Stage.Find && (next==null && box==null || (next!=null && box!=null && next.Instance==box.Instance && next.Ready==box.Ready && next.Error==box.Error && next.Service==box.Service))) return;
                if(next==null||box==null||next.Instance!=box.Instance)installTried=false;
                box=next; UpdateBox();
            }catch(Exception ex){box=null;Show(Stage.Stopped,Message(ex));}
        }
        void UpdateBox(string driverIssue=null){
            var blocked=checks.BlockReason(box);
            if(blocked!=null)Show(Stage.Stopped,blocked);
            else if(box==null) Show(Stage.Missing,null);
            else if(box.Ready)Show(Stage.Guard,null);
            else if(box.Error==28||box.Error==1||box.Error==0 && String.IsNullOrEmpty(box.Service))
                Show(installTried?Stage.Online:Stage.Driver,driverIssue);
            else Show(Stage.Stopped,"USB 驱动异常或类型不匹配（代码 "+box.Error+"）。请检查设备管理器中的驱动状态，重新插入盒子。");
        }
        void Restart(){
            if(running) {
                if(phase!=Stage.Write && phase!=Stage.Pre && phase!=Stage.Find) {
                    cancel.Cancel();hint.Text="正在停止并关闭 CAN 通道…";secondary.IsEnabled=false;
                }
                return;
            }
            Release();
            if(phase==Stage.Done){goal=0;foreach(var r in radios) r.IsChecked=false;}
            box=null; current=null;installTried=false;CheckEnvironment();
        }
        void Release(){if(bus!=null){bus.Dispose();bus=null;}}
        void Fault(Exception ex){
            Release();current=null;
            try{box=Box.Find();}catch{box=null;}
            Show(Stage.Fault,Message(ex));
        }
        string Message(Exception ex){
            ex=ex.GetBaseException();
            if(ex is CheckFailed)return ex.Message;
            if(ex is UnauthorizedAccessException)return "程序无法访问临时目录，请检查 Windows 权限。";
            return "设备操作未完成，请检查连接后重新检测。错误代码 "+ex.HResult.ToString("X8")+"。";
        }
        void Work(Action<CancellationToken> run,Action finish,bool driver) {
            if(running)return;
            running=true;cancel=new CancellationTokenSource();
            var token=cancel.Token;
            Task.Run(()=>run(token)).ContinueWith(t=>{
                if(closed)return;
                running=false;
                cancel.Dispose();cancel=null;
                if(quitPending){Release();Win.Close();return;}
                if(token.IsCancellationRequested){Restart();return;}
                if(t.IsFaulted){
                    var err=t.Exception.GetBaseException();
                    if(!driver){Fault(err);return;}
                    Release();current=null;
                    box=null;
                    try{box=Box.Find();}catch(Exception ex){Show(Stage.Stopped,Message(ex));return;}
                    Show(Stage.Stopped,Message(err));return;
                }
                try {finish();}catch(Exception ex){Release();Show(Stage.Stopped,Message(ex));}
            },TaskScheduler.FromCurrentSynchronizationContext());
        }
        void AfterInstall(Box detected,DriverResult result,bool web){
            if(detected==null || box.Instance!=detected.Instance)installTried=false;
            box=detected;
            if(result==DriverResult.RestartRequired)Show(Stage.Reboot,null);
            else if(web && installTried && !box.Ready)Show(Stage.Stopped,"未找到可用驱动，请核对盒子型号和系统兼容性。");
            else UpdateBox(result==DriverResult.TryOnline?"Windows 未完成本地驱动安装。请接入网络后点下方按钮，查找匹配的驱动。":null);
        }
        void Next(){
            if(running)return;
            switch(phase){
                case Stage.Stopped:case Stage.Fault:case Stage.Done:Restart();break;
                case Stage.Reboot:Win.Close();break;
                case Stage.Driver:case Stage.Online:
                    bool web=phase==Stage.Online;installTried=true;
                    Show(Stage.Find,null);heading.Text=web?"正在通过 Windows 更新查找驱动":"正在安装随包驱动";
                    hint.Text="请在 Windows 授权窗口选择“是”。安装完成后会重新检测盒子。";primary.Content="请稍候…";
                    var outcome=DriverResult.Finished;
                    Work(token=>{outcome=Drivers.Install(box,web);},()=>{
                        Box detected;
                        try{detected=Box.Find();}catch{box=null;throw;}
                        AfterInstall(detected,outcome,web);
                    },true);break;
                case Stage.Guard:
                    Show(Stage.Detecting,null);
                    Radar result=null;
                    Work(token=>{bus=OpenAdapter();result=new ConfigSession(bus,Clock(),token,(k,m)=>{}).Detect();},
                        ()=>{current=result;live.Restart();lastBoxCheck=lastState=0;Show(Stage.Choose,null);},false);break;
                case Stage.Choose:
                    if(goal==0)return;
                    Show(Stage.Pre,"正在重新核对当前设备…");
                    Radar preview=current, returned=null;int target=goal;string bootNote=null;
                    Work(token=>{
                        var session=new ConfigSession(bus,Clock(),token,(k,m)=>Win.Dispatcher.Invoke(()=>{
                            if(k=="writing")Show(Stage.Write,m);
                            if(k=="on") Show(Stage.On,null);
                        }));
                        var after=session.Configure(preview,target,true);
                        Win.Dispatcher.Invoke(()=>{current=after;Show(Stage.Off,preview.Matches(target)?"参数已正确，未重复写入。":"已读到目标参数。");});
                        returned=session.PowerCycle(after,target,preview.Id);
                        bootNote=session.BootNote;
                    },()=>{Release();current=returned;Show(Stage.Confirm,bootNote);},false);break;
                case Stage.Confirm:Show(Stage.Done,null);break;
            }
        }
        void Closing(object sender,CancelEventArgs e){
            if(running){e.Cancel=true;
                if(phase==Stage.Write||phase==Stage.Pre||phase==Stage.Find){
                    hint.Text="操作正在进行，请等待结果后再关闭窗口。";return;
                }
                quitPending=true;cancel.Cancel();return;
            }
            closed=true;timer.Stop();Release();
        }
#if TEST
        internal void ExerciseFlow(IBus testBus, IClock clock, int direction,bool success) {
            checks=new Prerequisites(528040,true,true);
            box=new Box{Brand="zlg",Ready=true,Service="ZLGCAN"};FakeBus=testBus;TestClock=clock;
            UpdateBox();
            if(phase!=Stage.Guard)throw new Exception("Missing one-radar confirmation");
            ClickAndWait();
            if(phase!=Stage.Choose || primary.IsEnabled)throw new Exception("No selection gate");
            radios[direction-1].IsChecked=true;
            ClickAndWait();
            if(!success) {
                if(phase!=Stage.Fault)throw new Exception("Failure did not stop the wizard");
                return;
            }
            if(phase!=Stage.Confirm) throw new Exception("Expected reboot confirmation: "+phase+" "+hint.Text);
            ClickAndWait();
            if(phase!=Stage.Done)throw new Exception("No final status");
            ClickAndWait();
            if(goal!=0 || current!=null)throw new Exception("Stale previous direction");
        }
        void ClickAndWait(){
            if(!primary.IsEnabled) throw new Exception("Expected enabled button");
            primary.RaiseEvent(new RoutedEventArgs(Button.ClickEvent,primary));
            if(!running)return;
            var frame=new DispatcherFrame();
            var time=System.Diagnostics.Stopwatch.StartNew();
            var wait=new DispatcherTimer{Interval=TimeSpan.FromMilliseconds(5)};
            wait.Tick+=(s,e)=>{if(!running||time.ElapsedMilliseconds>5000)frame.Continue=false;};
            wait.Start();Dispatcher.PushFrame(frame);wait.Stop();
            if(running)throw new Exception("UI operation timed out");
        }
        public void Preview(string kind,string destination) {
            checks=new Prerequisites(533320,true,true);
            phase=Stage.Find;box=null;current=null;goal=0;installTried=false;
            foreach(var r in radios)r.IsChecked=false;
            if(kind!="missing") {
                box=new Box{Brand="cx",Ready=true,Service="WinUSB"};
                if(kind=="choose"||kind=="off"||kind=="done"||kind=="fail"||kind=="confirm")radios[2].IsChecked=true;
                current=new Radar{Id=3,Output=1,Port=0,Version="1.2.3"};
                if(kind=="choose") {current.Id=0;current.Output=0;Show(Stage.Choose,null);}
                if(kind=="done") Show(Stage.Done,null);
                if(kind=="off") Show(Stage.Off,"已读到目标参数。");
                if(kind=="fail") {current=null; Show(Stage.Fault,"上电后读到 ID 3  ·  已关闭  ·  CAN1，与预期 ID 3 / Object 不符，请重新检测。");}
                if(kind=="guard") {current=null;Show(Stage.Guard,null);}
                if(kind=="driver"||kind=="online"||kind=="installing"||kind=="broken"||kind=="reboot"||kind=="installed"||kind=="unplugged"||kind=="unusable"){
                    current=null;box.Ready=false;box.Error=kind=="broken"?10u:28u;box.Service="";
                    box.Instance="adapter";
                    installTried=kind!="driver"&&kind!="broken";
                    var fresh=new Box{Instance="adapter",Brand="cx",Ready=true,Service="WinUSB"};
                    if(kind=="installing")Show(Stage.Find,null);
                    else if(kind=="online")AfterInstall(box,DriverResult.TryOnline,false);
                    else if(kind=="unusable")AfterInstall(box,DriverResult.Finished,true);
                    else if(kind=="installed")AfterInstall(fresh,DriverResult.Finished,false);
                    else if(kind=="reboot")AfterInstall(fresh,DriverResult.RestartRequired,false);
                    else if(kind=="unplugged")AfterInstall(null,DriverResult.Finished,false);
                    else UpdateBox();
                }
                if(kind=="confirm") Show(Stage.Confirm,null);
                if(kind=="startup") {radios[2].IsChecked=true;Show(Stage.Confirm,"启动时先收到 CAN1 / ID 0 (0x700)，随后稳定为 ID 3。");}
                if(kind=="conflict") {
                    current=null;
                    var read=new WindowRead();
                    read.Push(new Frame(0,0x740,1,3,7),0);
                    try{read.Push(new Frame(0,0x700,1,3,7),500);}
                    catch(CheckFailed e){Show(Stage.Fault,e.Message);}
                }
                if(kind=="libfail") {current=null;checks=new Prerequisites(528040,false,true);UpdateBox();}
            } else UpdateBox();
            var surface=Get<Grid>("Surface");
            int w=(int)surface.Width,h=(int)surface.Height;
            surface.Measure(new Size(w,h));surface.Arrange(new Rect(0,0,w,h));surface.UpdateLayout();
            var img=new RenderTargetBitmap(w,h,96,96,PixelFormats.Pbgra32);img.Render(surface);
            var enc=new PngBitmapEncoder();enc.Frames.Add(BitmapFrame.Create(img));
            using(var fs=File.Create(destination))enc.Save(fs);
        }
#endif
    }
}
