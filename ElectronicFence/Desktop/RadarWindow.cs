using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Windows.Forms;

internal sealed class RadarWindow:Form {
    readonly Color fg=Color.FromArgb(234,245,248),muted=Color.FromArgb(158,183,198);
    readonly Color cyan=Color.FromArgb(0,229,255),orange=Color.FromArgb(255,180,83);
    readonly Color panel=Color.FromArgb(13,31,44);
    ComboBox bind,source,scene;
    TextBox host,pin;
    Label address,readout,detail,code,labelScene,labelHost,labelPin,installHint;
    Button toggle,download;
    Bridge session;
    ApkShare share;
    readonly Timer timer=new Timer();
    private T Add<T>(T c,int x,int y,int w,int h) where T:Control {
        c.SetBounds(x,y,w,h);Controls.Add(c);return c;
    }
    Label TextLine(string text,int x,int y,int w,int h,Color color,float size) {
        return Add(new Label{Text=text,ForeColor=color,TextAlign=ContentAlignment.MiddleLeft,
            Font=new Font("Microsoft YaHei UI",size,FontStyle.Regular)},x,y,w,h);
    }
    Button Btn(string text,int x,int y,int w,int h,EventHandler go) {
        var c=Add(new Button{Text=text,FlatStyle=FlatStyle.Flat,BackColor=panel,ForeColor=cyan,Cursor=Cursors.Hand},x,y,w,h);
        c.FlatAppearance.BorderColor=Color.FromArgb(37,83,108);
        c.Click+=go;
        return c;
    }
    ComboBox Combo(int x,int y,int w,params string[] choices) {
        var c=Add(new ComboBox{DropDownStyle=ComboBoxStyle.DropDownList,FlatStyle=FlatStyle.Flat,BackColor=panel,ForeColor=fg},x,y,w,32);
        c.Items.AddRange(choices);
        if(choices.Length>0)c.SelectedIndex=0;
        return c;
    }
    void Interfaces() {
        if(session!=null || (share!=null && share.Active))return;
        bind.Items.Clear();
        var ips=NetworkInterface.GetAllNetworkInterfaces()
          .Where(n=>n.OperationalStatus==OperationalStatus.Up)
          .SelectMany(n=>n.GetIPProperties().UnicastAddresses.Where(x=>Wire.Private(x.Address))
            .Select(x=>x.Address+"    "+n.Name))
          .OrderBy(x=>x.StartsWith("192.168.137.1 ")?0:x.Contains("*")?1:2).ToArray();
        bind.Items.AddRange(ips);
        if(ips.Length>0)bind.SelectedIndex=0;
        detail.Text=ips.Length==0?"请先打开 Windows 移动热点，然后刷新。":"请选择移动热点对应的本机地址，再启动转发。";
    }
    IPAddress Address(){
        if(bind.SelectedIndex<0)throw new InvalidOperationException("请先打开移动热点，刷新后选择地址。");
        return IPAddress.Parse(bind.Text.Split(' ')[0]);
    }
    void SourceChanged(){
        labelScene.Visible=scene.Visible=source.SelectedIndex==0;
        labelHost.Visible=host.Visible=labelPin.Visible=pin.Visible=source.SelectedIndex==1;
        if(session==null){
            string[] hints={"模拟帧与真机走相同传输协议，手机将标记为模拟。","在板端设置里启用雷达共享，输入板端地址和连接码。","只听模式，不发送雷达命令。请使用已有正常通信的 CAN 总线。"};
            detail.Text=hints[Math.Min(source.SelectedIndex,2)];
        }
    }
    void Stop(){
        if(session!=null)session.Dispose();
        session=null;toggle.Text="启动转发";code.Text="— — — — — — — —";
        bind.Enabled=share==null || !share.Active;source.Enabled=host.Enabled=pin.Enabled=true;
        readout.Text="转发已停止";detail.Text="无正在共享的数据。";address.Text="手机连接码";
    }
    void Toggle(object sender,EventArgs e) {
        if(session!=null){Stop();return;}
        try {
            var ip=Address();
            IPAddress upstream;
            IPAddress.TryParse(host.Text.Trim(),out upstream);
            session=new Bridge(ip,source.SelectedIndex,scene.SelectedIndex,upstream,pin.Text.Trim());
            toggle.Text="停止转发";bind.Enabled=source.Enabled=host.Enabled=pin.Enabled=false;
            address.Text="手机填入  "+ip+"   /   连接码";code.Text=session.Code;
            RefreshStatus();
        } catch(Exception ex){MessageBox.Show(this,ex.Message,"启动失败");}
    }
    void Share(object sender,EventArgs e){
        if(share!=null && share.Active){share.Dispose();return;}
        try {
            share=new ApkShare(Address());
            installHint.Text=share.Url;
            bind.Enabled=false;download.Text="关闭下载";
        }catch(Exception ex){MessageBox.Show(this,ex.Message,"无法分享安装包");}
    }
    void RefreshStatus(){
        if(session!=null){
            var snapshot=session.Latest();
            readout.ForeColor=session.Failed?orange:fg;
            readout.Text=session.SourceState+"    /    "+session.PhoneState;
            detail.Text=(snapshot[0]==1?"模拟   ":"")+Wire.Summary(snapshot);
        }
        if(share!=null && !share.Active){
            installHint.Text=share.State;share=null;download.Text="手机取 APK";bind.Enabled=session==null;
        }
    }
    public RadarWindow(){
        Text="围栏雷达  |  SR71 热点转发";BackColor=Color.FromArgb(6,16,25);ForeColor=fg;
        Font=new Font("Microsoft YaHei UI",10);FormBorderStyle=FormBorderStyle.FixedSingle;
        MaximizeBox=false;StartPosition=FormStartPosition.CenterScreen;
        ClientSize=new Size(640,572);
        TextLine("SR71    /    围栏雷达",24,15,338,43,fg,19);
        Btn("打开模拟图",367,20,113,34,delegate{
            try{Process.Start(Path.Combine(AppDomain.CurrentDomain.BaseDirectory,"RadarDemo.html"));}
            catch(Exception ex){MessageBox.Show(this,ex.Message);}
        });
        Btn("移动热点设置",489,20,126,34,delegate{
            try{Process.Start("ms-settings:network-mobilehotspot");}catch{MessageBox.Show(this,"请在 Windows 设置中打开移动热点。");}
        });
        TextLine("01     选择电脑热点网卡，手机连入同一热点",26,71,580,28,muted,10);
        bind=Combo(27,106,483);
        Btn("刷新",522,103,93,32,delegate{Interfaces();});
        TextLine("02     数据来源",26,148,250,25,muted,10);
        source=Combo(27,180,233,"模拟数据 · 非实测","安卓板 · 局域网中继","USBCAN-II · CAN 1","USBCAN-II · CAN 2","USBCAN-I · CAN 1");
        labelScene=TextLine("模拟场景",278,148,235,25,muted,10);
        scene=Combo(279,180,335,"疑似行人移动","空场 · 雷达在线","多方向目标","雷达掉线");
        labelHost=TextLine("安卓板 IP",278,148,167,25,muted,10);
        labelPin=TextLine("板端连接码",464,148,144,25,muted,10);
        host=Add(new TextBox{BackColor=panel,ForeColor=fg},279,180,175,29);
        pin=Add(new TextBox{BackColor=panel,ForeColor=fg,MaxLength=8,UseSystemPasswordChar=true},465,180,150,29);
        source.SelectedIndexChanged+=delegate{SourceChanged();};
        scene.SelectedIndexChanged+=delegate{if(session!=null)session.Scene=scene.SelectedIndex;};
        address=TextLine("手机连接码",26,237,380,27,muted,10);
        code=TextLine("— — — — — — — —",23,263,370,55,cyan,23);
        toggle=Btn("启动转发",407,252,207,51,Toggle);
        toggle.Font=new Font("Microsoft YaHei UI",13,FontStyle.Bold);
        readout=TextLine("尚未启动",26,333,589,35,fg,12);
        detail=TextLine("",26,368,590,29,muted,10);
        TextLine("03     安装到手机（可选）",26,422,500,26,muted,10);
        download=Btn("手机取 APK",26,461,139,38,Share);
        installHint=TextLine("点击后，用手机浏览器打开临时网址。",179,461,445,36,orange,11);
        TextLine("限可信热点使用。安装包网址有效 5 分钟，成功发送一次后关闭。",26,518,590,30,muted,10);
        SourceChanged();Interfaces();timer.Interval=300;timer.Tick+=delegate{RefreshStatus();};timer.Start();
        FormClosing+=delegate{timer.Stop();Stop();if(share!=null)share.Dispose();};
    }
    [STAThread] public static void Main() {
        Directory.SetCurrentDirectory(AppDomain.CurrentDomain.BaseDirectory);
        Application.EnableVisualStyles();
        Application.SetCompatibleTextRenderingDefault(false);
        Application.Run(new RadarWindow());
    }
}
