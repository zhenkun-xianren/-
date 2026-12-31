using System;
using System.Collections.Generic;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text.RegularExpressions;
using System.Threading;

namespace RadarUsb
{
    // Only directly attached networks are eligible. No subnet probes.
    internal sealed class WifiNetwork
    {
        public readonly string Host;
        public readonly bool Hotspot;
        readonly uint address, mask;

        public WifiNetwork(IPAddress host, IPAddress subnet, bool hotspot)
        {
            Host=host.ToString(); address=Number(host); mask=Number(subnet); Hotspot=hotspot;
        }
        static uint Number(IPAddress ip)
        {
            byte[] b=ip.GetAddressBytes();
            return ((uint)b[0]<<24)|((uint)b[1]<<16)|((uint)b[2]<<8)|b[3];
        }
        public bool Includes(IPAddress ip)
        {
            uint n=Number(ip);
            return mask!=0 && n!=address && (n & mask)==(address & mask) &&
                (n & ~mask)!=0 && (n & ~mask)!=~mask;
        }

        public static WifiNetwork[] Active()
        {
            var result=new List<WifiNetwork>();
            foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (nic.OperationalStatus!=OperationalStatus.Up) continue;
                bool ap=Regex.IsMatch(nic.Description,@"Wi-?Fi Direct|Hosted Network|虚拟 WiFi|承载网络",RegexOptions.IgnoreCase);
                var type=nic.NetworkInterfaceType;
                if (!ap && type!=NetworkInterfaceType.Wireless80211 && type!=NetworkInterfaceType.Ethernet &&
                    type!=NetworkInterfaceType.GigabitEthernet && type!=NetworkInterfaceType.FastEthernetT) continue;
                try
                {
                    foreach (var ip in nic.GetIPProperties().UnicastAddresses)
                    {
                        if(ip.Address.AddressFamily!=AddressFamily.InterNetwork || ip.IPv4Mask==null) continue;
                        result.Add(new WifiNetwork(ip.Address,ip.IPv4Mask,ap));
                    }
                }
                catch(NetworkInformationException) { }
            }
            return result.ToArray();
        }
    }

    internal sealed class Endpoint
    {
        public readonly string Ip, Address, Alias;
        public readonly bool Pairing;
        public string LiveRoute { get; private set; }
        Endpoint(string ip, int port, string alias, bool pairing)
        { Ip=ip; Address=ip+":"+port.ToString(System.Globalization.CultureInfo.InvariantCulture); Alias=alias; Pairing=pairing; }

        public static Endpoint Parse(string value, bool pairing, string alias="")
        {
            var match=Regex.Match((value??"").Trim().Replace('：',':'),@"\A([0-9]{1,3}(?:\.[0-9]{1,3}){3}):([0-9]{1,5})\z");
            if(!match.Success) return null;
            IPAddress ip;
            int port;
            if(!IPAddress.TryParse(match.Groups[1].Value,out ip) || ip.ToString()!=match.Groups[1].Value ||
               !int.TryParse(match.Groups[2].Value,out port) || port<1 || port>65535) return null;
            byte[] octets=ip.GetAddressBytes();
            if(!(octets[0]==10 || (octets[0]==172 && octets[1]>=16 && octets[1]<=31) ||
                (octets[0]==192 && octets[1]==168))) return null;
            return new Endpoint(ip.ToString(),port,alias,pairing);
        }
        public bool Local(WifiNetwork[] nets)
        {
            IPAddress ip=IPAddress.Parse(Ip);
            return !nets.Any(n=>n.Host==Ip) && nets.Any(n=>n.Includes(ip));
        }
        public bool Matches(string serial)
        {
            // Only an explicitly entered IP may select a numeric serial.
            return Alias.Length==0 ? serial==Address :
                String.Equals(serial.TrimEnd('.'),Alias,StringComparison.OrdinalIgnoreCase);
        }
        internal static Endpoint FromSession(string address,string alias,string route)
        {
            var endpoint=Parse(address,false,alias);
            if(endpoint!=null) endpoint.LiveRoute=route;
            return endpoint;
        }
    }

    internal sealed class Discovery
    {
        public readonly WifiNetwork[] Networks;
        public readonly List<Endpoint> Services=new List<Endpoint>();
        public bool AmbiguousSessions;
        public bool HasIpSession;
        public Discovery(WifiNetwork[] networks, string output)
        {
            Networks=networks;
            foreach (var line in output.Split('\n'))
            {
                var m=Regex.Match(line.Trim(),@"^(\S+)\s+(_adb-tls-(connect|pairing)\._tcp)\.?(?:local\.?)?\s+(\S+)$");
                if(!m.Success) continue;
                Endpoint e=Endpoint.Parse(m.Groups[4].Value,m.Groups[3].Value=="pairing",
                    m.Groups[1].Value+"."+m.Groups[2].Value);
                if(e!=null && e.Local(networks) && !Services.Any(x=>x.Address==e.Address && x.Pairing==e.Pairing))
                    Services.Add(e);
            }
        }
        public Endpoint Unique(bool pairing, string ip=null)
        {
            if(AmbiguousSessions) return null;
            var found=Services.Where(s=>s.Pairing==pairing && (ip==null || s.Ip==ip)).ToList();
            return found.Count==1 ? found[0] : null;
        }
        // An open pairing dialog takes priority. Never guess between multiple candidates.
        public Endpoint Suggested(string pairedIp)
        {
            if(!String.IsNullOrEmpty(pairedIp)) return Unique(false,pairedIp);
            return Unique(Services.Any(s=>s.Pairing));
        }
    }

    internal sealed class Wireless
    {
        readonly ICommands tools;
        readonly Func<WifiNetwork[]> networks;
        public Wireless(ICommands commands, Func<WifiNetwork[]> readNetworks)
        { tools=commands; networks=readNetworks; }

        public Discovery Discover()
        {
            WifiNetwork[] nets=networks();
            if(nets.Length==0) return new Discovery(nets,"");
            var reply=tools.Adb("mdns services",6);
            var result=new Discovery(nets,reply.Code==0?reply.Out:"");
            // Even with mDNS, bind to the paired service, not an IP transport for the same board.
            ExistingSessions(result);
            return result;
        }

        // ADB may keep an authorized transport even when the hotspot drops mDNS.
        // Read the local device list only. Never guess a port or initiate a connection here.
        void ExistingSessions(Discovery result)
        {
            var list=tools.Adb("devices -l",6);
            if(list.Code!=0) return;
            var rows=Regex.Matches(list.Out,@"(?m)^(\S+)[ \t]+device[ \t]+[^\r\n]*?\btransport_id:([1-9][0-9]*)(?=\s|$)");
            string alias=null, aliasRoute=null;
            foreach(Match row in rows)
            {
                string serial=row.Groups[1].Value, route=row.Groups[2].Value;
                if(Regex.IsMatch(serial,@"^.+\._adb-tls-connect\._tcp\.?$"))
                {
                    // Do not query multiple named devices to decide which one is intended.
                    if(alias!=null) { result.AmbiguousSessions=true; return; }
                    alias=serial.TrimEnd('.');
                    aliasRoute=route;
                    continue;
                }
                var direct=Endpoint.Parse(serial,false);
                if(direct!=null && direct.Address==serial && direct.Local(result.Networks))
                    result.HasIpSession=true;
            }
            if(alias==null) return;
            int advertised=result.Services.FindIndex(e=>!e.Pairing && e.Matches(alias));
            if(advertised>=0)
            {
                var entry=result.Services[advertised];
                result.Services[advertised]=Endpoint.FromSession(entry.Address,alias,aliasRoute);
                return;
            }
            var named=NamedSession(result.Networks,alias,aliasRoute);
            if(named!=null) result.Services.Add(named);
        }

        Endpoint NamedSession(WifiNetwork[] nets, string alias, string route)
        {
            string prefix="-t "+route+" shell ";
            var wlan=tools.Adb(prefix+"ip -4 -o addr show wlan0",5);
            if(wlan.Code!=0) return null;
            var ips=Regex.Matches(wlan.Out,@"\binet ((?:\d{1,3}\.){3}\d{1,3})/\d+\b");
            if(ips.Count!=1) return null;
            var port=tools.Adb(prefix+"getprop service.adb.tls.port",5);
            if(port.Code!=0 || !Regex.IsMatch(port.Out,@"\A[0-9]{1,5}\z")) return null;
            var endpoint=Endpoint.FromSession(ips[0].Groups[1].Value+":"+port.Out,alias,route);
            return endpoint!=null && endpoint.Local(nets) ? endpoint : null;
        }

        public bool IsLocal(Endpoint endpoint) { return endpoint.Local(networks()); }

        // Pair and connect use distinct system-assigned ports. Never assume one is the other.
        public Endpoint Open(string input, bool pairing, string code, out string message, out bool paired,
            Endpoint suggested=null, string pairedIp=null)
        {
            paired=false;
            var ep=Endpoint.Parse(input,pairing);
            if(ep==null)
            {
                message="请输入安卓板显示的 IPv4 地址和端口，用冒号分隔。";
                return null;
            }
            if(!IsLocal(ep))
            {
                message=suggested!=null?"网络已变化，请让电脑和屏幕重新连到同一网络。":"地址不在当前连接方式的网段。请填写安卓屏幕的地址。";
                return null;
            }
            var announced=Discover();
            if(suggested!=null)
            {
                var current=announced.Suggested(pairedIp);
                if(current==null || current.Pairing!=pairing || current.Address!=ep.Address ||
                    current.Address!=suggested.Address || current.Alias!=suggested.Alias ||
                    current.LiveRoute!=suggested.LiveRoute || suggested.Pairing!=pairing)
                { message="检测到屏幕变化，请只保留目标屏幕的配对窗口，等待重新识别。"; return null; }
            }
            if(pairing)
            {
                if(!Regex.IsMatch(code??"", @"\A[0-9]{6}\z"))
                { message="请填写安卓板配对弹窗中的 6 位数字。"; return null; }
                if(announced.Services.Any(x=>!x.Pairing && x.Address==ep.Address))
                { message="这是连接端口。请改填板上配对码弹窗中的地址和端口。";return null; }
                var response=tools.Pair(ep.Address,code);
                if(response.Code!=0 || !response.Has("Successfully paired"))
                { message="配对未成功。请在屏幕重新打开配对窗口，再输入新的 6 位数字。"; return null; }
                paired=true;
                var ip=ep.Ip;
                ep=null;
                var watch=System.Diagnostics.Stopwatch.StartNew();
                for(int retry=0; retry<7 && ep==null && watch.ElapsedMilliseconds<5500; ++retry)
                {
                    if(retry!=0) Thread.Sleep(550);
                    var candidate=Discover().Unique(false,ip);
                    if(candidate!=null && candidate.LiveRoute!=null) ep=candidate;
                }
                if(ep==null)
                {
                    message="配对成功。请在板上「无线调试」主页关掉再打开无线调试，等待配对连接出现。";
                    return null;
                }
            }
            else
            {
                if(announced.Services.Any(x=>x.Pairing && x.Address==ep.Address))
                { message="这是配对端口。请填写「无线调试」主页上的连接地址。"; return null; }
                if(suggested!=null) ep=suggested;
            }

            if(!IsLocal(ep))
            { message="网络连接已变化。请确认电脑和安卓屏幕仍在同一网络后重试。"; return null; }
            if(ep.LiveRoute!=null) { message=""; return ep; }
            if(suggested!=null || pairing)
            {
                message="尚未建立配对连接。已配对时请关掉再打开无线调试，首次使用请打开配对码弹窗。";
                return null;
            }
            // Numeric connect is only for Advanced > manual connection.
            var connected=tools.Adb("connect "+ep.Address,15);
            // Some adb versions print failures with a successful exit code. The caller also checks devices -l.
            if(connected.Code!=0 || !Regex.IsMatch(connected.All,@"(?im)^(?:already )?connected to "+Regex.Escape(ep.Address)+@"\s*$"))
            {
                message="手动连接失败。请检查无线调试主页端口和授权。";
                return null;
            }
            message="";
            return ep;
        }
    }
}
