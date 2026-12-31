using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.IO;
using System.IO.Compression;
using System.Diagnostics;
using System.Reflection;
using System.Text;
using System.Runtime.InteropServices;
using System.Threading;

namespace SR71 {
    sealed class Box {
        public string Instance, Brand, Service;
        public uint Error;
        public bool Ready;
        public string Title {get{return Brand=="cx"?"创芯 · WinUSB 接口":"致远 · USBCAN 接口";}}
        public const string ZlgId=@"USB\VID_0471&PID_1200";
        public const string CxId=@"USB\VID_04D8&PID_0053";
        public static string Family(string instance) {
            if(instance.StartsWith(ZlgId+@"\",StringComparison.OrdinalIgnoreCase)) return "zlg";
            if(instance.StartsWith(CxId+@"\",StringComparison.OrdinalIgnoreCase)) return "cx";
            return null;
        }
        [StructLayout(LayoutKind.Sequential)] struct Dev {
            public int Size; public Guid Class; public uint Node; public IntPtr Reserved;
        }
        [DllImport("setupapi.dll",CharSet=CharSet.Unicode,SetLastError=true)] static extern IntPtr SetupDiGetClassDevs(IntPtr g,string e,IntPtr w,uint flags);
        [DllImport("setupapi.dll",SetLastError=true)] static extern bool SetupDiEnumDeviceInfo(IntPtr list,uint index,ref Dev data);
        [DllImport("setupapi.dll",CharSet=CharSet.Unicode,SetLastError=true)] static extern bool SetupDiGetDeviceInstanceId(IntPtr list, ref Dev data, StringBuilder id, uint count, out uint need);
        [DllImport("setupapi.dll",CharSet=CharSet.Unicode,SetLastError=true)] static extern bool SetupDiGetDeviceRegistryProperty(IntPtr list,ref Dev data,uint key,out uint type,byte[] value,uint size,out uint need);
        [DllImport("setupapi.dll")] static extern bool SetupDiDestroyDeviceInfoList(IntPtr list);
        [DllImport("cfgmgr32.dll")] static extern int CM_Get_DevNode_Status(out uint state, out uint problem, uint node, uint flags);
        internal static Box Find() {
            var list=SetupDiGetClassDevs(IntPtr.Zero,"USB",IntPtr.Zero,6);
            if(list==new IntPtr(-1)) throw new CheckFailed("Windows 无法枚举 USB 设备。请重新插入盒子，再点重新检测。");
            Box match=null;
            try {
                Dev d=new Dev{Size=Marshal.SizeOf(typeof(Dev))};
                for(uint i=0;;i++){
                    if(!SetupDiEnumDeviceInfo(list,i,ref d)) {
                        if(Marshal.GetLastWin32Error()!=259) throw new CheckFailed("USB 状态有变化，请重新检测。");
                        break;
                    }
                    uint len,kind,state,problem;
                    var id=new StringBuilder(2048);
                    if(!SetupDiGetDeviceInstanceId(list,ref d,id,2048,out len)) continue;
                    string brand=Family(id.ToString()); if(brand==null) continue;
                    if(match!=null) throw new CheckFailed("发现多个 USB-CAN 盒子。请只保留一个，再重新检测。");
                    if(CM_Get_DevNode_Status(out state,out problem,d.Node,0)!=0) throw new CheckFailed("USB 状态尚未就绪，请稍后重试。");
                    byte[] service=new byte[1024];
                    string svc=SetupDiGetDeviceRegistryProperty(list,ref d,4,out kind,service,(uint)service.Length,out len)?
                        Encoding.Unicode.GetString(service,0,(int)len).TrimEnd('\0'):"";
                    bool driver=String.Equals(svc,brand=="cx"?"WinUSB":"ZLGCAN",StringComparison.OrdinalIgnoreCase)
                        || (brand=="zlg" && String.Equals(svc,"usbcan",StringComparison.OrdinalIgnoreCase));
                    match=new Box{Instance=id.ToString(),Brand=brand,Service=svc,Error=problem,Ready=driver && problem==0 && (state&8)!=0};
                }
            } finally {SetupDiDestroyDeviceInfoList(list);}
            return match;
        }
        public void Check(bool requireDriver) {
            Box cur=Find();
            if(cur==null || cur.Instance!=Instance || (requireDriver && !cur.Ready))
                throw new CheckFailed("USB-CAN 盒子已断开或发生变化。请保持原盒子连接并重新检测。");
        }
    }

    sealed class Bundle : IDisposable {
        readonly string dir=Path.Combine(Path.GetTempPath(),"SR71-"+Guid.NewGuid().ToString("N"));
        readonly List<string> files=new List<string>();
        public Bundle() { Directory.CreateDirectory(dir); }
        public string Unpack(string entry) {
            string to=Path.Combine(dir,entry.Replace('/','\\'));
            Directory.CreateDirectory(Path.GetDirectoryName(to));
            using(Stream data=Assembly.GetExecutingAssembly().GetManifestResourceStream("payload"))
            using(ZipArchive z=new ZipArchive(data,ZipArchiveMode.Read)) {
                var item=z.GetEntry(entry);
                if(item==null) throw new CheckFailed("驱动包缺少组件。请重新获取完整程序。");
                using(var input=item.Open())
                using(var output=new FileStream(to,FileMode.CreateNew,FileAccess.Write,FileShare.None)) {
                    files.Add(to); input.CopyTo(output);
                }
            }
            return to;
        }
        public string Driver(string vendor,bool x64) {
            if(vendor=="cx") {
                foreach(string sub in new[]{"amd64/","i386/"}) {
                    Unpack("cx/driver/"+sub+"WdfCoInstaller01011.dll");
                    Unpack("cx/driver/"+sub+"winusbcoinstaller2.dll");
                }
                Unpack("cx/driver/mchpwinusb.cat");
                return Unpack("cx/driver/mchpwinusb.inf");
            }
            if(vendor!="zlg") throw new ArgumentException();
            string prefix=x64?"zlg/64/":"zlg/32/";
            foreach(string name in new[]{"usbcan.sys","usbcan.cat","usbcan.dll"}) Unpack(prefix+name);
            return Unpack(prefix+"USBCAN.INF");
        }
        public void Dispose(){
            for(int i=files.Count-1;i>=0;i--) {
                try {File.Delete(files[i]);} catch(IOException){} catch(UnauthorizedAccessException){}
                var folder=Path.GetDirectoryName(files[i]);
                while(folder.Length>dir.Length) {
                    try{Directory.Delete(folder,false);}catch{break;}
                    folder=Path.GetDirectoryName(folder);
                }
            }
            try {Directory.Delete(dir,false);} catch{}
        }
    }
    enum DriverResult { Finished, TryOnline, RestartRequired }
    static class Drivers {
        // No user-supplied paths or drivers are passed to the elevated process.
        public static DriverResult Install(Box box,bool online) {
            box.Check(false);
            string path=Assembly.GetExecutingAssembly().Location;
            var pi=new ProcessStartInfo(path,"--"+(online?"windows-update-":"local-driver-")+box.Brand);
            pi.WorkingDirectory=Environment.SystemDirectory;
            pi.UseShellExecute=true; pi.Verb="runas"; pi.WindowStyle=ProcessWindowStyle.Hidden;
            try {
                using(var p=Process.Start(pi)){
                    p.WaitForExit();
                    int code=p.ExitCode;
                    if(code==3010)return DriverResult.RestartRequired;
                    if(code==14) throw new CheckFailed("无法唯一匹配盒子，或驱动状态已变化。请重新检测。");
                    if(code==15) throw new CheckFailed("Windows 更新未找到精确匹配的驱动。请向设备供应商确认盒子型号和驱动。");
                    if(code!=0 && !online)return DriverResult.TryOnline;
                    if(code!=0)throw new CheckFailed("未能在线安装驱动。请检查网络和 Windows 更新服务，或联系管理员。");
                }
                Thread.Sleep(1100);
                return DriverResult.Finished;
            } catch(Win32Exception e) {
                if(e.NativeErrorCode==1223) throw new CheckFailed("已取消授权，未安装驱动。需要安装时请重试。");
                throw;
            }
        }
        internal static int Elevated(string arg) {
            try {
                var box=Box.Find();
                if(box==null || box.Ready || box.Error!=28 && box.Error!=0 && box.Error!=1) return 14;
                if(arg=="--windows-update-"+box.Brand) return Online(box);
                if(arg!="--local-driver-"+box.Brand) return 14;
                using(var pack=new Bundle()) {
                    string inf=pack.Driver(box.Brand,Environment.Is64BitOperatingSystem);
                    // Use native PnPUtil and let Windows enforce catalog and package signing.
                    string sys=Environment.Is64BitOperatingSystem && !Environment.Is64BitProcess?
                        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Windows),"Sysnative"):Environment.SystemDirectory;
                    var start=new ProcessStartInfo(Path.Combine(sys,"pnputil.exe"),"/add-driver \""+inf+"\" /install");
                    start.CreateNoWindow=true; start.UseShellExecute=false; start.WorkingDirectory=Environment.SystemDirectory;
                    box.Check(false);
                    using(var proc=Process.Start(start)){proc.WaitForExit();return proc.ExitCode;}
                }
            } catch {return 16;}
        }
        static int Online(Box box) {
            // WUA installs only one driver that explicitly lists this adapter's USB ID.
            dynamic agent=Activator.CreateInstance(Type.GetTypeFromProgID("Microsoft.Update.Session",true));
            agent.ClientApplicationID="SR71 USB CAN setup";
            dynamic search=agent.CreateUpdateSearcher();
            search.Online=true;
            dynamic found=search.Search("IsInstalled=0 and IsHidden=0 and Type='Driver'");
            string hw=box.Brand=="cx"?Box.CxId:Box.ZlgId;
            dynamic selected=null;
            for(int i=0;i<found.Updates.Count;i++){
                dynamic u=found.Updates.Item(i);
                string id=Convert.ToString(u.DriverHardwareID);
                if(!string.Equals(id,hw,StringComparison.OrdinalIgnoreCase) || u.InstallationBehavior.CanRequestUserInput || !u.EulaAccepted) continue;
                if(selected==null || u.DriverVerDate>selected.DriverVerDate) selected=u;
            }
            if(selected==null) return 15;
            dynamic items=Activator.CreateInstance(Type.GetTypeFromProgID("Microsoft.Update.UpdateColl",true));
            items.Add(selected);
            if(!selected.IsDownloaded) {
                dynamic loader=agent.CreateUpdateDownloader();loader.Updates=items;
                dynamic res=loader.Download();
                if(!selected.IsDownloaded || (int)res.ResultCode!=2) return 16;
            }
            box.Check(false);
            Box current=Box.Find();
            if(current==null || current.Instance!=box.Instance || current.Ready) return 14;
            dynamic install=agent.CreateUpdateInstaller(); install.Updates=items;
            dynamic result=install.Install();
            if((int)result.ResultCode!=2) return 16;
            return result.RebootRequired?3010:0;
        }
    }
}
