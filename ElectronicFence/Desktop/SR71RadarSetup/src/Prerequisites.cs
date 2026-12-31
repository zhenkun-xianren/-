using System;
using Microsoft.Win32;

namespace SR71 {
    // The SDK probes load and bind the same entry points used by the wizard.
    // validateOnly returns before opening an adapter or transmitting any frames.
    sealed class Prerequisites {
        const int Net48=528040, Net481=533320;
        readonly int release;
        readonly bool cx,zlg;

        internal Prerequisites(int version,bool creative,bool zhiyuan) {
            release=version;cx=creative;zlg=zhiyuan;
        }
        internal static Prerequisites Scan() {
            int version;
            try {
                using(var root=RegistryKey.OpenBaseKey(RegistryHive.LocalMachine,RegistryView.Registry32))
                using(var full=root.OpenSubKey(@"SOFTWARE\Microsoft\NET Framework Setup\NDP\v4\Full")) {
                    version=full==null?0:Convert.ToInt32(full.GetValue("Release",0));
                }
            } catch(Exception) { version=-1; }
            return new Prerequisites(version,Probe("cx"),Probe("zlg"));
        }
        static bool Probe(string brand) {
            try {
                using(var sdk=new CanBus(new Box{Brand=brand},true)) return true;
            } catch(Exception) { return false; }
        }

        internal bool NetReady {get{return release>=Net48;}}
        internal string NetText {
            get {
                if(release<0)return "无法核验版本";
                if(release==0)return "未检测到 4.8";
                if(!NetReady)return "版本过低 · 需 4.8";
                return release>=Net481?"已安装 · 4.8.1 或更高":"已安装 · 4.8";
            }
        }
        internal bool LibraryReady(Box box) {
            return box==null?cx && zlg:box.Brand=="cx"?cx:zlg;
        }
        internal string LibraryText(Box box) {
            if(box!=null)return (box.Brand=="cx"?"创芯":"致远")+(LibraryReady(box)?" · 已加载":" · 加载失败");
            if(cx && zlg)return "已加载 · 2/2";
            if(!cx && !zlg)return "两套均加载失败";
            return (cx?"致远":"创芯")+" · 加载失败";
        }
        internal string BlockReason(Box box) {
            if(!NetReady)return release<0?"无法读取系统版本信息，请检查 Windows 权限后重新检测。":
                "请安装 .NET Framework 4.8 或更高版本，再重新打开程序。";
            if(box==null?(!cx && !zlg):!LibraryReady(box))
                return "CAN 通信库加载失败。请检查临时文件夹的读写权限，或重新获取完整的配置助手，再点重新检测。";
            return null;
        }
        internal static string DriverText(Box box,bool installing) {
            if(box==null)return "接入盒子后检查";
            if(installing)return "安装中…";
            if(box.Ready)return "已安装 · 可用";
            if(box.Error==28)return "未安装";
            if(box.Error==1)return "未配置完成";
            if(box.Error==0)return String.IsNullOrEmpty(box.Service)?"未检测到驱动":"服务未就绪或不匹配";
            return "驱动异常 · 代码 "+box.Error;
        }
    }
}
