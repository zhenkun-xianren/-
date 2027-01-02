using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Reflection;
using System.Text.RegularExpressions;

namespace RadarUsb
{
    // Each entry binds one exact apksigner-verified binary to a certificate, name and version.
    // A filename, a version, an Android signature hashCode or a certificate prefix never grants removal.
    internal static class Approved
    {
        internal const string Factory="4FD4C4F4218B31DE7C0F811EE854A0002EA25C6360285804E90265367CB540C0";
        internal const string Local="BB00E655BBA79A1E985E16BC79B6CA9F0EEEAE231880D1F58199E7167448E95B";
        static readonly Dictionary<string,string[]> records=new Dictionary<string,string[]>();
        static Approved()
        {
            using(var reader=new StreamReader(Assembly.GetExecutingAssembly().GetManifestResourceStream("approved")))
            {
                string line;
                while((line=reader.ReadLine())!=null)
                {
                    var fields=line.Split(' ');
                    // Original rows refer to radar. New rows carry a specific package ID.
                    if((fields.Length!=4 && (fields.Length!=5 || fields[4]!=Release.CameraId)) || !Regex.IsMatch(fields[0],@"\A[0-9A-F]{64}\z") ||
                        (fields[1]!=Factory && fields[1]!=Local)) throw new InvalidDataException("安装包核验表无效。");
                    records.Add(fields[0],fields);
                }
            }
        }

        public static string Certificate(Release version)
        {
            string[] row;
            return records.TryGetValue(version.Digest,out row) && (row.Length==4 ? Release.Id : row[4])==version.PackageName &&
                row[2]==version.Code.ToString(CultureInfo.InvariantCulture)
                && row[3]==version.Name ? row[1] : "";
        }

        public static bool Different(Release from,Release to)
        {
            return from!=null && to!=null && from.PackageName==Release.Id && to.PackageName==Release.Id &&
                from.Certificate!="" && to.Certificate!="" && from.Certificate!=to.Certificate;
        }
    }

    internal sealed partial class Bridge
    {
        string lastPath, lastDigest;
        Board lastOwner;

        // Only a single, ordinary user-installed APK may be replaced. No split or system packages.
        static bool BasePath(string value,string packageName=Release.Id)
        {
            return Regex.IsMatch(value,@"\A/data/app/(?:[A-Za-z0-9_~+=-]+/)?" + Regex.Escape(packageName) + @"-[A-Za-z0-9_~+=-]+/base\.apk\z");
        }

        Release Identify(Board target,Release version,string pmPath,bool fresh)
        {
            if(version==null || !pmPath.StartsWith("package:",StringComparison.Ordinal)) return version;
            string path=pmPath.Substring(8);
            if(!BasePath(path,version.PackageName)) return version;
            // Polling may reuse a previously verified immutable install path. All destructive checks bypass this.
            if(fresh || !target.Same(lastOwner) || lastPath!=path || String.IsNullOrEmpty(lastDigest))
            {
                var sum=tools.Adb(target.Prefix+"shell sha256sum "+path,30);
                var m=Regex.Match(sum.Out,@"\A([0-9a-fA-F]{64})[ \t]+\*?"+Regex.Escape(path)+@"\z");
                lastOwner=target;
                lastPath=path;
                lastDigest=sum.Code==0 && m.Success ? m.Groups[1].Value.ToUpperInvariant() : "";
            }
            return new Release(version.Name,version.Code,lastDigest,path,version.PackageName);
        }

        bool SameSource(Board target)
        {
            var current=Detect(true,true);
            return target.Same(current) && target.Model==current.Model && target.Current.Same(current.Current) &&
                target.Current.Digest==current.Current.Digest && target.Current.ApkPath==current.Current.ApkPath;
        }

        static Outcome StopSwap()
        {
            return new Outcome("已停止换装","设备、已装程序或文件校验发生变化。未提交卸载，请重新检测并核对。");
        }

        static Outcome Uncertain()
        {
            return new Outcome("换装结果未确认","原程序可能已卸载，监测与报警可能已停止。保持停机，重新连接并核对应用，勿重复换装。");
        }

        internal static string SwapCommand(Board target,Release next,string staged)
        {
            var old=target.Current;
            if(!Approved.Different(old,next) || !BasePath(old.ApkPath) ||
                !Regex.IsMatch(staged,@"\A/data/local/tmp/sr71-[a-f0-9]{32}\.apk\z")) throw new InvalidOperationException();
            // One on-board shell invocation. Never select a second transport between removal and installation.
            // All variable shell arguments below are fixed, strict paths, decimal version codes or full hex digests.
            return target.Prefix+"shell \""+
                "case $(sha256sum "+staged+") in "+next.Digest.ToLowerInvariant()+"' '*) ;; *) echo SR71_GUARD; exit 1;; esac; "+
                "case $(sha256sum "+old.ApkPath+") in "+old.Digest.ToLowerInvariant()+"' '*) ;; *) echo SR71_GUARD; exit 1;; esac; "+
                "removed=$(pm uninstall --versionCode "+old.Code.ToString(CultureInfo.InvariantCulture)+" "+Release.Id+" 2>&1) || { echo SR71_REMOVE_FAILED; exit 1; }; "+
                "case $removed in Success) echo SR71_REMOVED; pm install "+staged+
                ";; *) echo SR71_REMOVE_FAILED; exit 1;; esac\"";
        }

        bool EnoughDataSpace(Board target,long size)
        {
            if(size<=0 || size>long.MaxValue/2) return false;
            var disk=tools.Adb(target.Prefix+"shell df -k /data",12);
            if(disk.Code!=0) return false;
            var space=Regex.Match(disk.Out,@"(?m)^\S+\s+\d+\s+\d+\s+(\d+)\s+\d+%\s+/data\s*$");
            long free;
            if(space.Success)
                return long.TryParse(space.Groups[1].Value,out free) && free>=2*((size+1023)/1024);

            // On RK3568 df can print a bind mount under /mnt/installer. Query /data
            // itself for available blocks and the fundamental block size instead.
            var stat=tools.Adb(target.Prefix+"shell stat -f -c %a:%S /data",12);
            var blocks=Regex.Match(stat.Out,@"\A([0-9]+):([0-9]+)\z");
            long unit;
            if(stat.Code!=0 || !blocks.Success || !long.TryParse(blocks.Groups[1].Value,out free) ||
                !long.TryParse(blocks.Groups[2].Value,out unit) || unit<=0) return false;
            return free >= 1+(2*size-1)/unit;
        }

        Outcome Swap(Board target,Selection selected,Action<string> phase,Action<long,long> progress,
            Func<Board,Release,bool> confirm)
        {
            if(confirm==null)
                return new Outcome("需要单独确认换装","两版签名不同，普通升级或降级确认不允许卸载原程序。");
            var channel=tools as IWifiFiles;
            var transfer=selected.Transfer;
            if(channel==null || !BasePath(target.Current.ApkPath) || !SameSource(target)) return StopSwap();
            var failure=transfer.Upload(channel,target,selected.Folder,phase,progress);
            if(failure!=null) return failure;
            bool submitted=false;
            try
            {
                phase("正在复核原程序和存储空间");
                if(!SameSource(target)) return StopSwap();
                // A full uninstall affects every profile. Do not remove other users' copies or data.
                Reply users=tools.Adb(target.Prefix+"shell pm list users",12);
                if(users.Code!=0 || Regex.Matches(users.Out,@"UserInfo\{").Count!=1 ||
                    !users.Out.Contains("UserInfo{0:"))
                    return new Outcome("未确认单用户环境","完整卸载会影响所有用户。未能确认板上只有主用户，未卸载原程序。");
                if(!EnoughDataSpace(target,transfer.Size))
                    return new Outcome("未确认有足够空间","未卸载。请检查 /data 剩余空间，暂存后至少留出两倍安装包大小。");
                phase("文件已校验，等待确认换装");
                if(!confirm(target,selected.Version))
                    return new Outcome("已取消换装","未卸载原程序，未提交安装。");
                phase("正在复核设备和签名");
                if(!SameSource(target)) return StopSwap();
                string command=SwapCommand(target,selected.Version,transfer.StagedPath);
                phase("正在卸载旧版并安装，请勿断电");
                submitted=true;
                Reply result=tools.Adb(command,260);
                if(result.Out=="SR71_GUARD") return StopSwap();
                if(result.Out=="SR71_REMOVE_FAILED")
                    return new Outcome("未确认卸载成功","已停止，未提交新包。请核对板上应用、设备管理权限和系统支持情况。");
                if(result.Code!=0 || result.Has("Failure [") || !Regex.IsMatch(result.Out,@"\ASR71_REMOVED\r?\nSuccess\z"))
                {
                    if(result.Out.StartsWith("SR71_REMOVED",StringComparison.Ordinal) && result.Has("Failure ["))
                        return new Outcome("旧版已卸载，新版未装上","保持停机，监测与报警已停止。请核实板上应用后重新安装已核验的 APK。 "+
                            Regex.Match(result.All,@"\bINSTALL_[A-Z0-9_]+").Value);
                    return Uncertain();
                }
                phase("正在核对新版本和完整文件");
                for(int i=0;i<3;i++)
                {
                    if(i>0) System.Threading.Thread.Sleep(650);
                    var current=Detect(true,true);
                    if(!target.Same(current)) break;
                    if(selected.Version.Same(current.Current) && selected.Version.Digest==current.Current.Digest)
                        return new Outcome("换装成功","已核对 "+current.Current.Origin+" "+current.Current.Display+
                            "，请重新核对配置、权限和默认桌面。",current);
                }
                return Uncertain();
            }
            catch(Exception) { return submitted ? Uncertain() : StopSwap(); }
            finally { transfer.Discard(); }
        }
    }
}
