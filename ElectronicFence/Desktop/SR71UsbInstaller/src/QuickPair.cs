using System;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Shapes;

namespace RadarUsb
{
    internal sealed partial class Panel
    {
        bool quickOpen, quickShared;
        string quickState;
        Wireless quickWireless;
        Endpoint quickTarget;
        Button pairByCode, quickConnect, quickCancel;
        PasswordBox quickPin;

        void SetupQuickPair()
        {
            pairByCode=Get<Button>("PairByCode");
            quickPin=Get<PasswordBox>("QuickPin");
            quickConnect=Get<Button>("QuickConnect");
            quickCancel=Get<Button>("QuickCancel");
            pairByCode.Click+=(s,e)=>OpenQuickPair();
            quickCancel.Click+=(s,e)=>CloseQuickPair(true);
            quickConnect.Click+=(s,e)=>LinkWifi(true);
            quickPin.PasswordChanged+=(s,e)=>{
                QuickButtons();
                if(quickOpen && !busy && quickTarget!=null && Label("QuickPlaceholder").Visibility==Visibility.Collapsed)
                    QuickMessage(quickConnect.IsEnabled?"已输入 6 位配对码。按回车或点「配对并连接」。":"已找到一台正在配对的屏幕，请输入完整的 6 位配对码。");
            };
            quickPin.PreviewTextInput+=(s,e)=>e.Handled=e.Text.Any(c=>c<'0'||c>'9');
            DataObject.AddPastingHandler(quickPin,(s,e)=>{
                var value=e.DataObject.GetData(DataFormats.UnicodeText) as string;
                if(value==null || value.Length>6 || value.Any(c=>c<'0'||c>'9')) e.CancelCommand();
            });
            View.PreviewKeyDown+=(s,e)=>{
                if(!quickOpen || busy) return;
                if(e.Key==Key.Escape) { e.Handled=true; CloseQuickPair(true); }
                else if(e.Key==Key.Enter && quickPin.IsKeyboardFocusWithin)
                { e.Handled=true; if(quickConnect.IsEnabled) LinkWifi(true); }
            };
        }

        void QuickButtons()
        {
            pairByCode.IsEnabled=tools!=null && !busy && !quickOpen;
            quickCancel.IsEnabled=quickPin.IsEnabled=quickOpen && !busy;
            using(var secret=quickPin.SecurePassword)
            {
                Label("QuickPlaceholder").Visibility=VisibleWhen(secret.Length==0);
                quickConnect.IsEnabled=quickOpen && !busy && quickTarget!=null && secret.Length==6;
            }
        }

        void OpenQuickPair()
        {
            if(busy || quickOpen || tools==null) return;
            ++epoch;
            quickOpen=true;
            // USB is the startup tab. From there use the shared LAN without
            // changing the current selection until pairing actually succeeds.
            quickShared=!wirelessMode || shared;
            quickWireless=new Wireless(tools,()=>readNetworks().Where(n=>n.Hotspot!=quickShared).ToArray());
            quickState=null;
            quickTarget=null;
            pin.Clear();
            quickPin.Clear();
            Label("PairNetwork").Text=quickShared?"手机热点 / 局域网":"电脑热点";
            Get<DockPanel>("MainPane").IsEnabled=false;
            Get<Grid>("PairOverlay").Visibility=Visibility.Visible;
            QuickMessage("正在查找配对窗口，可先输入配对码。");
            QuickButtons();
            quickPin.Focus();
            Poll(true);
        }

        void CloseQuickPair(bool cancel)
        {
            if(!quickOpen || (busy && cancel)) return;
            ++epoch;
            quickOpen=false;
            quickPin.Clear();
            quickTarget=null;
            quickWireless=null;
            quickState=null;
            Get<Grid>("PairOverlay").Visibility=Visibility.Collapsed;
            Get<DockPanel>("MainPane").IsEnabled=true;
            QuickButtons();
            if(cancel)
            {
                pairByCode.Focus();
                Poll(true);
            }
        }

        void QuickMessage(string message,bool error=false)
        {
            Label("QuickStatus").Text=message;
            Label("QuickStatus").Foreground=Ink(error?"#A33E24":"#415D72");
            Get<Ellipse>("QuickDot").Fill=Ink(error?"#C85D36":quickTarget!=null?"#008568":"#C88116");
        }

        void ShowQuickDiscovery(Discovery result)
        {
            var next=result==null ? null : result.Unique(true);
            bool many=result!=null && (result.AmbiguousSessions || result.Services.Count(s=>s.Pairing)>1);
            string state=result==null?"error":many?"multiple":result.Networks.Length==0?"network":
                next==null?"waiting":next.Alias+"|"+next.Address;
            if(quickState==state) return;
            // Preserve early input on first discovery. Do not transfer it to a
            // different service or submit it automatically when a device appears.
            bool changed=quickTarget!=null;
            if(changed || many || result==null || quickState=="multiple" || quickState=="error") quickPin.Clear();
            quickState=state;
            quickTarget=next;
            QuickButtons();
            if(next!=null) QuickMessage(changed?"配对窗口已更换，请输入新的配对码。":
                "已找到一台正在配对的屏幕。输入后按回车或点「配对并连接」。");
            else if(many) QuickMessage("发现多台设备，请只保留目标屏幕的配对窗口。",true);
            else if(result==null) QuickMessage("读取配对服务失败，正在重新查找。",true);
            else if(state=="network") QuickMessage(quickShared?"请让电脑和安卓板连接同一个手机热点或路由器。":
                "请开启电脑移动热点，并让安卓板连接该热点。",true);
            else QuickMessage("正在查找配对窗口。请保持两端联网，若一直找不到，请在板上重新打开无线调试和配对弹窗。");
        }
    }
}
