using System;
using System.Linq;
using System.Text.RegularExpressions;

namespace RadarUsb
{
    internal enum Link { Missing, Unauthorized, Offline, Several, Fault, Ready }

    internal sealed class Board
    {
        public readonly Link State;
        public readonly string Serial, Route, Model, PackageName;
        public readonly Release Current;
        public readonly string Address;
        public Board(Link state, string serial = "", string route = "", string model = "", Release version = null, string address = "", string packageName = Release.Id)
        { PackageName = version == null ? packageName : version.PackageName; State = state; Serial = serial; Route = route; Model = model; Current = version; Address = address; }
        public bool Wifi { get { return Address.Length!=0; } }
        public bool Ready { get { return State == Link.Ready; } }
        public bool Same(Board other)
        { return Ready && other != null && other.Ready && Serial == other.Serial && Route == other.Route && Address == other.Address; }
        public bool Paired { get { return Ready && Wifi && Regex.IsMatch(Serial,@"\Aadb-[A-Za-z0-9_-]+\._adb-tls-connect\._tcp\.?\z"); } }
        public bool SamePair(Board other)
        {
            return Paired && other!=null && other.Paired && Address==other.Address && Model==other.Model &&
                String.Equals(Serial.TrimEnd('.'),other.Serial.TrimEnd('.'),StringComparison.OrdinalIgnoreCase);
        }
        public string Prefix { get { return "-t " + Route + " "; } }
        public string Title
        {
            get
            {
                switch (State)
                {
                    case Link.Unauthorized: return "等待安卓板授权";
                    case Link.Offline: return "安卓板暂时无响应";
                    case Link.Several: return "请只连接一台安卓板";
                    case Link.Fault: return "连接检测未完成";
                    case Link.Ready: return Wifi ? "无线已连接 · 已授权" : "USB 已连接 · 已授权";
                    default: return "请连接安卓板";
                }
            }
        }
        public string Hint
        {
            get
            {
                switch (State)
                {
                    case Link.Unauthorized: return "请解锁安卓板，核对电脑后，在 USB 调试提示中点「允许」。";
                    case Link.Offline: return "请等待安卓板启动完成。若仍无响应，请重新插拔 USB 数据线。";
                    case Link.Several: return "请拔掉其他安卓设备，只留下要安装程序的那一台。";
                    case Link.Fault: return "请检查 USB 驱动，关闭占用设备的调试工具后重新检测。";
                    case Link.Ready: return (Model == "" ? "安卓板" : Model) + "  ·  " + (Wifi ? Address : Serial);
                    default: return "请用 USB 数据线连接电脑和安卓板的调试口，保持安卓板开机。";
                }
            }
        }
    }

    internal sealed class Outcome
    {
        public readonly bool Ok;
        public readonly string Title, Detail;
        public readonly Board Device;
        public Outcome(string title, string detail, Board device = null)
        { Title = title; Detail = detail; Device = device; Ok = device != null; }
    }

    internal sealed partial class Bridge
    {
        readonly ICommands tools;
        readonly Wireless wifi;
        readonly Endpoint endpoint;
        public Bridge(ICommands tools, Wireless wifi = null, Endpoint endpoint = null)
        { this.tools = tools; this.wifi = wifi; this.endpoint = endpoint; }

        static Board FailedProbe(Reply reply)
        {
            if (reply.Has("more than one")) return new Board(Link.Several);
            if (reply.Has("unauthorized") || reply.Has("authorizing")) return new Board(Link.Unauthorized);
            if (reply.Has("offline")) return new Board(Link.Offline);
            if (reply.Has("no devices") || reply.Has("no device") || reply.Has("not found")) return new Board(Link.Missing);
            return new Board(Link.Fault);
        }

        public Board Detect(bool readVersion, bool fresh=false, string packageName=Release.Id)
        {
            Release.AppName(packageName);
            // Each mode has a distinct selector. Do not fall back to a different transport.
            string serial = "";
            if (wifi == null)
            {
                var usb = tools.Adb("-d get-serialno", 9);
                if (usb.Code != 0 || String.IsNullOrWhiteSpace(usb.Out)) return FailedProbe(usb);
                serial=usb.Out;
            }
            else if(endpoint==null || endpoint.Pairing || !wifi.IsLocal(endpoint))
                return new Board(Link.Missing);
            var list = tools.Adb("devices -l", 8);
            if (list.Code != 0) return FailedProbe(list);
            var matches = Regex.Matches(list.Out, @"(?m)^(\S+)[ \t]+(\S+)([^\r\n]*)")
                .Cast<Match>().Where(m => wifi==null ? m.Groups[1].Value==serial : endpoint.Matches(m.Groups[1].Value)).ToArray();
            if(wifi!=null && matches.Any(m=>m.Groups[1].Value==endpoint.Address))
                matches=matches.Where(m=>m.Groups[1].Value==endpoint.Address).ToArray();
            if (matches.Length == 0) return new Board(Link.Missing);
            if (matches.Length != 1) return new Board(Link.Several);
            var row = matches[0];
            serial=row.Groups[1].Value;
            string desc = row.Groups[3].Value;
            string route = Regex.Match(desc, @"\btransport_id:(\d+)\b").Groups[1].Value;
            if (row.Groups[2].Value != "device") return FailedProbe(new Reply(1, row.Groups[2].Value));
            if (route == "" || serial == "unknown") return new Board(Link.Fault);
            if (wifi!=null && endpoint.LiveRoute!=null && endpoint.LiveRoute!=route) return new Board(Link.Missing);
            string model = Regex.Match(desc, @"\bmodel:(\S+)").Groups[1].Value.Replace('_', ' ');
            string address=wifi==null ? "" : endpoint.Address;
            var board = new Board(Link.Ready, serial, route, model, null, address);
            if (!readVersion) return board;
            return new Board(Link.Ready, serial, route, model, ReadVersion(board,fresh,packageName), address, packageName);
        }

        Release ReadVersion(Board target,bool fresh,string packageName)
        {
            Reply path = tools.Adb(target.Prefix + "shell pm path " + packageName, 10);
            if (path.Code != 0 || !Regex.IsMatch(path.Out, @"(?m)^package:.+\.apk\s*$")) return null;
            Reply dump = tools.Adb(target.Prefix + "shell dumpsys package " + packageName, 12);
            return dump.Code == 0 ? Identify(target,Release.FromDevice(dump.Out,packageName),path.Out,fresh) : null;
        }

        static Outcome Changed()
        { return new Outcome("连接已改变", "请确认目标安卓板并重新检测。不会改用其他设备。"); }

        internal static Outcome Explain(Reply r, bool downgrade=false, bool camera=false)
        {
            if (r.Code == -1 || r.Has("offline") || r.Has("disconnect") || r.Has("closed") || r.Has("not found") || r.Has("no devices") ||
                r.Has("write failed") || r.Has("read failed") || r.Has("reset by peer") || r.Has("broken pipe") || r.Has("protocol fault"))
                return new Outcome("安装结果未确认", "连接中断或超时。请重新连接并核对板上版本，不要连续重复安装。");
            if (r.Has("UPDATE_INCOMPATIBLE") || r.Has("signatures do not match") || r.Has("SHARED_USER_INCOMPATIBLE"))
                return camera ? new Outcome("后摄应用签名不兼容", "旧版已保留。请选择同一签名的后摄安装包，不会卸载应用。") : new Outcome("签名不兼容，无法覆盖", "原程序已保留。请用已收录两版安装包的下载助手，确认显示「准备换装」后再操作。");
            if (r.Has("VERSION_DOWNGRADE")) return downgrade
                ? new Outcome("安卓系统不允许降级", "已请求保留数据降级，系统仍拒绝。请检查板上应用是否可调试，或选择同版及以上安装包。未卸载原程序。")
                : new Outcome("需要确认降级", "请重新检测板上版本，核对后点击「降级安装」。未卸载原程序。");
            if (r.Has("INSUFFICIENT_STORAGE")) return new Outcome("安卓板空间不足", "请检查安卓板剩余空间，腾出足够空间后重试。");
            if (r.Has("USER_RESTRICTED") || r.Has("CANCELED")) return new Outcome("未获安装许可", "请检查安卓板的安装确认窗口及调试安装权限。");
            if (r.Has("NO_MATCHING_ABIS") || r.Has("OLDER_SDK")) return new Outcome("安装包与安卓板不兼容", "请选择适用当前安卓版本和处理器的安装包。");
            if (r.Has("PARSE_FAILED") || r.Has("INVALID_APK")) return new Outcome("安卓系统无法解析安装包", "请重新获取完整、有效的安装包。");
            string tag = Regex.Match(r.All, @"\bINSTALL_[A-Z0-9_]+").Value;
            return new Outcome("安装未成功", "请检查安卓板提示、设备连接和安装包。" + (tag == "" ? "" : "  " + tag));
        }

        // Permission is limited to one click, the same transport and the same installed version.
        Outcome CheckBeforeSubmit(Board target, bool downgrade)
        {
            var current = Detect(downgrade,packageName:target.PackageName);
            if (!target.Same(current)) return Changed();
            if (downgrade && !target.Current.Same(current.Current))
                return new Outcome("请重新核对板上版本", "版本已变化或未能读取，未提交降级。请重新检测后再确认。");
            return null;
        }

        public Outcome Install(Board target, Selection selected, Action<string> phase, Action<long,long> progress=null,
            bool downgradeConfirmed=false, Func<Board,Release,bool> confirmSwap=null)
        {
            if (selected == null) return new Outcome("未选择安装包", "请先选择雷达或后摄 APK。");
            if (target==null || !target.Ready || target.PackageName!=selected.Version.PackageName)
                return new Outcome("请重新核对应用", "当前版本与所选安装包的应用不一致，请重新选择 APK。");
            if (Approved.Different(target.Current,selected.Version))
                return Swap(target,selected,phase,progress,confirmSwap);
            bool downgrade = selected.Version.IsOlderThan(target.Current);
            if (downgrade && !downgradeConfirmed)
                return new Outcome("需要确认降级", "请核对版本后再确认。未提交安装。");
            phase(target.Wifi ? "正在核对无线连接" : "正在核对 USB 连接");
            Reply reply;
            if (target.Wifi)
            {
                var transfer=selected.Transfer;
                if (!target.Same(Detect(false))) return Changed();
                var failed=transfer.Upload((IWifiFiles)tools,target,selected.Folder,phase,progress);
                if (failed!=null) return failed;
                var check = CheckBeforeSubmit(target, downgrade);
                if (check != null) return check;
                phase(downgrade ? "校验通过，正在降级" : "校验通过，正在安装");
                reply=transfer.Submit(selected.Folder, downgrade);
                if (!reply.Has("INSTALL_") && !reply.Has("Failure [") &&
                    (reply.Code!=0 || !Regex.IsMatch(reply.Out,@"(?m)^\s*Success\s*$")))
                    return new Outcome("安装结果未确认","已发送安装请求，但未收到明确结果。请核对板上状态，勿重复下载。");
            }
            else
            {
                var check = CheckBeforeSubmit(target, downgrade);
                if (check != null) return check;
                phase(downgrade ? "正在降级安装，请勿拔线" : "正在传输并安装，请勿拔线");
                reply=tools.Install(target.Prefix, selected.Folder, downgrade);
            }
            if (reply.Code != 0 || !Regex.IsMatch(reply.Out, @"(?m)^\s*Success\s*$") || reply.Has("Failure ["))
                return Explain(reply, downgrade,selected.Version.Camera);
            phase("正在核对板上版本");
            for (int attempt = 0; attempt < 3; ++attempt)
            {
                if (attempt != 0) System.Threading.Thread.Sleep(650);
                Board check = Detect(true,true,selected.Version.PackageName);
                if (!target.Same(check)) break;
                if (selected.Version.Same(check.Current) &&
                    (!selected.Version.Camera || check.Current.Digest=="" || selected.Version.Digest==check.Current.Digest))
                    return new Outcome("安装成功", "已核对 " + selected.Version.App + " " + check.Current.Display + "，可按需启动。", check);
            }
            return new Outcome("安装结果待核实", "安卓系统报告已安装，但未能核对目标设备和版本。请检查板上应用，暂不重复安装。");
        }

        public Outcome Start(Board installed)
        {
            if (installed == null || installed.Current == null) return Changed();
            Board check = Detect(true,true,installed.Current.PackageName);
            if (!installed.Same(check) || !installed.Current.Same(check.Current) ||
                (installed.Current.Certificate!="" && installed.Current.Digest!=check.Current.Digest)) return Changed();
            var reply = tools.Adb(check.Prefix + "shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p " + installed.Current.PackageName, 25);
            if (reply.Code == 0 && Regex.IsMatch(reply.Out, @"(?im)^\s*Status:\s*ok\s*$") && !reply.Has("Error:"))
                return new Outcome("启动成功", "安卓系统已响应启动请求，请在板上确认程序画面。", check);
            return new Outcome("已安装，启动未确认", "请在安卓板上查看或打开 " + installed.Current.App + "，无需重新安装。");
        }
    }
}
