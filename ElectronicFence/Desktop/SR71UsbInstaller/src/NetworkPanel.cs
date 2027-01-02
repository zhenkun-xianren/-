using System;
using System.Diagnostics;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;

namespace RadarUsb
{
    internal sealed partial class Panel
    {
        readonly Func<WifiNetwork[]> readNetworks;
        Wireless network;
        bool wirelessMode, shared, pairing, bound, manual;
        string pairedIp="", screenState="";
        Endpoint candidate;
        TextBox address;
        PasswordBox pin;
        Button usbMode, wifiMode, lanMode, togglePair, connect, settings, advanced;

        void SetupNetworkControls()
        {
            usbMode=Get<Button>("UsbMode"); wifiMode=Get<Button>("WifiMode");
            lanMode=Get<Button>("LanMode");
            address=Get<TextBox>("Address"); pin=Get<PasswordBox>("Pin");
            togglePair=Get<Button>("PairToggle"); connect=Get<Button>("Connect"); settings=Get<Button>("Settings");
            usbMode.Click+=(s,e)=>{ if(wirelessMode) SetMode(false); };
            wifiMode.Click+=(s,e)=>{ if(!wirelessMode || shared) SetMode(true); };
            lanMode.Click+=(s,e)=>{ if(!shared) SetMode(true,true); };
            settings.Click+=(s,e)=>{
                try { Process.Start(new ProcessStartInfo(shared?"ms-settings:network-wifi":"ms-settings:network-mobilehotspot"){ UseShellExecute=true }); }
                catch(Exception) { Tip(shared?"请在 Windows 的 Wi-Fi 设置里连接手机热点或路由器。":"请在 Windows「设置 → 网络和 Internet → 移动热点」里开启热点。",true); }
            };
            advanced=Get<Button>("Advanced");
            advanced.Click+=(s,e)=>{
                bool showManual=!manual;
                bool pair=pairing;
                Unbind();
                ResetForm(showManual,pair);
                Poll(true);
            };
            togglePair.Click+=(s,e)=>{ Unbind(); ResetForm(true,!pairing); Poll(true); };
            address.TextChanged+=(s,e)=>{
                Label("AddressHint").Visibility=VisibleWhen(address.Text.Length==0);
                pin.Clear();
                RefreshAction();
            };
            pin.PasswordChanged+=(s,e)=>{
                using(var value=pin.SecurePassword) Label("PinHint").Visibility=VisibleWhen(value.Length==0);
                RefreshAction();
            };
            pin.PreviewTextInput+=(s,e)=>e.Handled=e.Text.Any(c=>c<'0'||c>'9');
            pin.KeyDown+=(s,e)=>{
                if(e.Key==System.Windows.Input.Key.Enter && connect.IsEnabled)
                { e.Handled=true; LinkWifi(); }
            };
            connect.Click+=(s,e)=>LinkWifi();
            ModeButton(usbMode,true); ModeButton(wifiMode,false); ModeButton(lanMode,false);
        }

        static Visibility VisibleWhen(bool value) { return value ? Visibility.Visible : Visibility.Collapsed; }
        static void ModeButton(Button b,bool selected)
        {
            b.Background=Ink(selected?"#174560":"#FFFFFF");
            b.BorderBrush=Ink(selected?"#174560":"#D4DFE7");
            b.Foreground=Ink(selected?"#FFFFFF":"#365770");
        }

        void NetworkButtons()
        {
            usbMode.IsEnabled=wifiMode.IsEnabled=lanMode.IsEnabled=tools!=null&&!busy;
            settings.IsEnabled=!busy;
            Get<StackPanel>("NetworkForm").Visibility=VisibleWhen(wirelessMode&&!board.Ready);
            advanced.IsEnabled=togglePair.IsEnabled=address.IsEnabled=pin.IsEnabled=!busy && wirelessMode && !board.Ready;
            RefreshAction();
            retry.Content=wirelessMode && board.Ready ? "更换设备" : "重新检测";
        }

        void RefreshAction()
        {
            using(var value=pin.SecurePassword)
                connect.IsEnabled=!busy && wirelessMode && !board.Ready && (!pairing || value.Length==6) &&
                    (manual ? !String.IsNullOrWhiteSpace(address.Text) : candidate!=null);
        }

        int reconnectAttempts;
        bool recoverDownload;
        DateTime nextReconnect;

        Board Recovering
        {
            get
            {
                return recoverDownload && selected!=null &&
                    selectedFor!=null && selectedFor.Paired ? selectedFor : null;
            }
        }

        internal static Endpoint OriginalService(Discovery result,Board previous)
        {
            if(previous==null || !previous.Paired || result.Services.Any(s=>s.Pairing)) return null;
            var endpoint=result.Unique(false);
            if(endpoint==null || endpoint.Address!=previous.Address || !endpoint.Matches(previous.Serial)) return null;
            return endpoint;
        }

        async Task CheckRecovery(Wireless wireless,Discovery result,Board previous,int stamp)
        {
            var service=OriginalService(result,previous);
            bool request=service!=null && service.LiveRoute==null && reconnectAttempts<3 && DateTime.UtcNow>=nextReconnect;
            if(request)
            {
                reconnectAttempts++;
                nextReconnect=DateTime.UtcNow.AddSeconds(10);
            }
            if(service!=null && (request || service.LiveRoute!=null))
            {
                Bridge recovered=null;
                string packageName=TargetPackage;
                var found=await Task.Run(()=>{
                    lock(wire)
                    {
                        if(request)
                        {
                            // Only the original, still-advertised paired service. Never dial a numeric IP.
                            tools.Adb("connect "+previous.Serial.TrimEnd('.'),10);
                            result=wireless.Discover();
                            service=OriginalService(result,previous);
                        }
                        if(service==null || service.LiveRoute==null) return null;
                        recovered=new Bridge(tools,wireless,service);
                        return recovered.Detect(true,packageName:packageName);
                    }
                });
                if(closed || stamp!=epoch) return;
                if(previous.SamePair(found))
                {
                    bridge=recovered;
                    bound=true;
                    selectedFor=found;
                    selected.Transfer.Rebind(found);
                    Display(found);
                    if(selected.Transfer.Pending)
                        Message("已重新连接 · "+selected.Transfer.Percentage+"%","点击「继续下载」核对已传内容，再从断点继续。",false,selected.Transfer.Percentage);
                    return;
                }
            }
            Label("Connection").Text="无线中断，正在找回原屏幕";
            Label("Hint").Text="保持同一热点和无线调试开启。不会自动安装或切换设备。";
            Label("NetworkPrompt").Text="等待原屏幕恢复配对连接";
            Tip("若长时间未恢复，请在原屏幕关掉再打开无线调试，保持此窗口打开。");
        }

        void Unbind()
        {
            ++epoch;
            bound=false;
            bridge=new Bridge(tools,network);
            verified=null;
            if(selectedFor!=null) ClearFile();
            showResult=false;
            Buttons();
            ReadyMessage();
        }

        void SetMode(bool wifi,bool lan=false,bool afterPair=false)
        {
            if((busy && !afterPair) || tools==null) return;
            ++epoch;
            ClearFile();
            verified=null; showResult=false; bound=false;
            wirelessMode=wifi;
            shared=lan;
            // The Windows hotspot adapter and an upstream Wi-Fi/LAN must never share a selection.
            network=wifi?new Wireless(tools,()=>readNetworks().Where(n=>n.Hotspot!=lan).ToArray()):null;
            bridge=wifi ? new Bridge(tools,network) : new Bridge(tools);
            ModeButton(usbMode,!wifi); ModeButton(wifiMode,wifi&&!lan); ModeButton(lanMode,lan);
            settings.Content=lan?"Wi-Fi 设置 ↗":"打开热点设置 ↗";
            settings.ToolTip=lan?"让电脑连接手机热点或同一路由器":"在 Windows 中开启移动热点";
            Label("NetworkHelp").Text=lan
                ?"① 用手机开启热点，让电脑和安卓屏幕都连接它。也可以使用同一路由器。请确认网络允许设备互相通信。"
                :"① 点「打开热点设置」，在 Windows 开启移动热点，选择通过 Wi-Fi 共享。用安卓板连接这个热点。";
            Get<FrameworkElement>("WifiIcon").Visibility=VisibleWhen(wifi);
            Get<FrameworkElement>("UsbIcon").Visibility=VisibleWhen(!wifi);
            settings.Visibility=VisibleWhen(wifi);
            Get<Border>("Guide").Visibility=Get<Border>("WifiGuide").Visibility=Visibility.Collapsed;
            Get<Button>("Help").Content="连接帮助";
            ResetForm(false);
            Display(new Board(Link.Missing));
            if(View.WindowState==WindowState.Normal)
            {
                double bottom=SystemParameters.WorkArea.Bottom;
                View.Height=Math.Min(wifi?832:786,View.MaxHeight);
                if(View.Top+View.Height>bottom) View.Top=Math.Max(SystemParameters.WorkArea.Top,bottom-View.Height);
            }
            Get<ScrollViewer>("Scroll").ScrollToHome();
            if(!afterPair) Poll(true);
        }

        void ResetForm(bool showManual,bool pair=false)
        {
            manual=showManual;
            candidate=null;
            screenState=pairedIp="";
            address.Clear();
            pin.Clear();
            advanced.Content=manual?"返回自动查找":"高级设置";
            togglePair.Visibility=Get<Grid>("AddressArea").Visibility=VisibleWhen(manual);
            SetAction(manual && pair);
            if(manual)
            {
                Label("Connection").Text="手动连接屏幕";
                Label("Hint").Text="如需免填地址，请点「返回自动查找」。";
                Label("NetworkPrompt").Text=pair?"填写屏幕配对弹窗中的地址和配对码":"填写屏幕「无线调试」主页的 IP 地址和端口";
                Tip(pair?"地址与配对码要来自同一个弹窗。":"首次使用请点「手动配对」。配对和连接使用的端口通常不同。");
            }
            else
            {
                Label("Connection").Text="正在自动查找屏幕…";
                Label("Hint").Text="请确认电脑和屏幕已连到同一网络。";
                Label("NetworkPrompt").Text="请在屏幕打开「开发者选项 → 无线调试」。";
                Tip("首次连接，请在屏幕点「使用配对码配对设备」，保持弹窗打开。");
            }
        }

        void SetAction(bool pair)
        {
            pairing=pair;
            togglePair.Content=pair?"手动连接":"手动配对";
            connect.Content=pair?"配对并连接":"连接屏幕";
            Get<DockPanel>("NetworkAction").Visibility=VisibleWhen(manual || candidate!=null);
            Get<Grid>("CodeArea").Visibility=VisibleWhen(pair);
            RefreshAction();
        }

        void Tip(string message, bool error=false)
        {
            Label("NetworkTip").Text=message;
            Label("NetworkTip").Foreground=Ink(error?"#A33E24":"#51687C");
        }

        void ConnectionPrompt(Link state)
        {
            string title=shared?"请连接同一网络":"请连接电脑热点";
            string hint=shared?"让电脑和安卓屏幕都连接同一个手机热点或路由器。":"在电脑开启移动热点，让安卓板连入，并打开板上的「无线调试」。";
            if(state==Link.Unauthorized)
            { title="等待无线授权"; hint="请核对板上的授权提示，或使用无线调试配对码完成首次配对。"; }
            else if(state==Link.Offline || bound)
            { title="屏幕已断开"; hint="请让电脑和屏幕连回同一网络，保持无线调试开启。"; }
            else if(state==Link.Fault)
            { title="暂未读到网络状态"; hint="请检查网络和板上无线调试，然后重新检测。"; }
            if(bound)
            {
                reconnectAttempts=0;
                nextReconnect=DateTime.MinValue;
                bound=false;
                bridge=new Bridge(tools,network);
                ResetForm(false);
                Tip("正在重新查找屏幕，连接后请核对目标设备。");
                if(Recovering!=null)
                {
                    title="无线中断，正在找回原屏幕";
                    hint="请保持热点和无线调试开启。";
                    Label("NetworkPrompt").Text="等待原屏幕恢复配对连接";
                    Tip("已保留文件和下载结果。恢复连接后不会自动安装。");
                }
            }
            Label("Connection").Text=title;
            Label("Hint").Text=hint;
        }

        void ShowDiscovered(Discovery result)
        {
            var next=result.Suggested(pairedIp);
            bool multiple=next==null && (result.AmbiguousSessions || result.Services.Count>0) && pairedIp.Length==0;
            bool dialog=result.Services.Any(x=>x.Pairing);
            string state=next!=null ? (next.Pairing?"pair":"connect")+next.Address+"|"+next.Alias+"|"+next.LiveRoute :
                pairedIp.Length!=0?"paired":multiple?(dialog?"manyPair":"many"):
                result.Networks.Length==0?"noNetwork":result.HasIpSession?"ipOnly":"search";
            if(screenState==state) return;
            screenState=state;
            candidate=next;
            pin.Clear();
            SetAction(next!=null && next.Pairing);
            string title, hint, prompt, tip;
            if(pairing)
            {
                title="已找到正在配对的屏幕";
                hint="请保持屏幕上的配对窗口打开。";
                prompt="输入屏幕上显示的 6 位配对码";
                tip="输入后按回车或点「配对并连接」。";
                if(View.IsActive) pin.Focus();
            }
            else if(next!=null && next.LiveRoute!=null)
            {
                title="已找到授权过的屏幕";
                hint="无线配对连接  ·  "+next.Address;
                prompt="点击「连接屏幕」，即可调整方向或下载程序。";
                tip="无需再次输入配对码。";
            }
            else if(next!=null)
            {
                title=pairedIp.Length!=0?"配对成功，已找到屏幕":"已找到一台屏幕";
                hint="这台电脑配对过的屏幕可以直接连接。";
                prompt=pairedIp.Length!=0?"请点击下方按钮完成连接。":"首次连接，请在屏幕点「使用配对码配对设备」。";
                tip=pairedIp.Length!=0?"无需再次输入配对码。":"打开配对窗口后，电脑会自动显示配对码输入框。";
            }
            else if(pairedIp.Length!=0)
            {
                title="配对成功，正在等待屏幕";
                hint="若一直未连接，请在屏幕上关掉再打开无线调试。";
                prompt="找到刚配对的屏幕后，请点「连接屏幕」。";
                tip="无需再次配对。长时间未找到时，请检查网络或改用 USB。";
            }
            else if(state=="ipOnly")
            {
                title="仅检测到 IP 连接，等待无线配对";
                hint="已配对过的屏幕，请关掉再打开「无线调试」。";
                prompt="首次使用，请在屏幕上点「使用配对码配对设备」。";
                tip="检测到配对连接后会显示「连接屏幕」。";
            }
            else if(multiple)
            {
                title=dialog?"有多台屏幕正在配对":"发现多台屏幕";
                hint="为避免连错，请一次只连接一台。";
                prompt=dialog?"请关闭其他屏幕的配对弹窗，只保留要下载的这一台。":"请暂时关闭其他屏幕的无线调试。";
                tip="可在「高级设置」手动指定屏幕地址。";
            }
            else
            {
                title=state=="noNetwork"?(shared?"请先连接网络":"请先开启电脑热点"):"正在自动查找屏幕…";
                hint=shared?"请让电脑和屏幕连接同一个手机热点或路由器。":"请在电脑开启移动热点，再让屏幕连接这个热点。";
                prompt="在屏幕打开「开发者选项 → 无线调试」，点「使用配对码配对设备」。";
                tip="请保持配对窗口打开。若始终找不到屏幕，可换用其他热点或 USB。";
            }
            Label("Connection").Text=title;
            Label("Hint").Text=hint;
            Label("NetworkPrompt").Text=prompt;
            Tip(tip);
        }

        async void LinkWifi(bool quick=false)
        {
            if(busy || quick!=quickOpen) return;
            if(quick ? (!quickConnect.IsEnabled || quickTarget==null) :
                (!wirelessMode || board.Ready || !connect.IsEnabled)) return;
            var selectedNetwork=quick ? quickWireless : network;
            var expected=quick ? quickTarget : candidate;
            string input=!quick && manual ? address.Text : expected.Address;
            string restriction=quick ? "" : pairedIp;
            var field=quick ? quickPin : pin;
            string code=field.Password;
            field.Clear();
            bool pair=quick || pairing;
            if(!quick) Unbind();
            string packageName=quick ? Release.Id : TargetPackage;
            Working(pair?"正在与安卓板配对":"正在连接安卓板");
            if(quick) QuickMessage("正在配对，请保持安卓板的配对弹窗打开。");
            else Tip(pair?"请勿关闭配对弹窗。":"正在核对无线连接，请稍候…");
            try
            {
                bool paired=false;
                string info="";
                Bridge request=null;
                var result=await Task.Run(()=>{
                    lock(wire)
                    {
                        var target=selectedNetwork.Open(input,pair,code,out info,out paired,expected,restriction);
                        if(target==null) return null;
                        request=new Bridge(tools,selectedNetwork,target);
                        Board found=null;
                        for(int i=0;i<4;++i)
                        {
                            if(i!=0) Thread.Sleep(400);
                            found=request.Detect(true,packageName:packageName);
                            if(found.Ready) break;
                        }
                        return found;
                    }
                });
                if(quick)
                {
                    if(!paired)
                    {
                        QuickMessage(info,true);
                        return;
                    }
                    CloseQuickPair(false);
                    SetMode(true,quickShared,true);
                }
                if(paired && result==null)
                {
                    ResetForm(false);
                    pairedIp=Endpoint.Parse(input,true).Ip;
                }
                if(result==null)
                {
                    Tip(info,!paired);
                    return;
                }
                bridge=request;
                bound=true;
                Display(result);
                if(!result.Ready) Tip("尚未取得安装授权，请核对板上状态或重新连接。",true);
                else
                {
                    pin.Clear();
                    Get<Border>("WifiGuide").Visibility=Visibility.Collapsed;
                    Get<Button>("Help").Content="连接帮助";
                }
            }
            catch(Exception)
            {
                if(quickOpen) QuickMessage("配对未完成。请确认安卓板上的弹窗仍然打开，再重试。",true);
                else Tip("未能完成无线连接。请检查网络和屏幕上的无线调试，然后重试。",true);
            }
            finally
            {
                code=null;
                Complete();
                if(quickOpen) quickPin.Focus();
            }
        }
    }
}
