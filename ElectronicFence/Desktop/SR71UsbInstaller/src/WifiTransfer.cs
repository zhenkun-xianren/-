using System;
using System.IO;
using System.Security.Cryptography;
using System.Text.RegularExpressions;

namespace RadarUsb
{
    internal interface IWifiFiles
    {
        Reply Inspect(Board device,string path);
        Reply AppendBlock(Board device,string path,string folder);
        Reply InstallFile(Board device,string path,string folder,bool downgrade);
        void Remove(Board device,string path);
    }

    internal sealed partial class Tools
    {
        // Both remote file names come from one random transfer ID. No user input in shell commands.
        public Reply Inspect(Board device,string path)
        {
            return Adb(device.Prefix+"shell \"if [ -f "+path+" ]; then wc -c < "+path+
                " && sha256sum "+path+"; else echo 0; fi\"",30);
        }
        public Reply AppendBlock(Board device,string path,string folder)
        {
            var sent=Run("adb.exe",device.Prefix+"push -Z block.bin "+path+".part",folder,35);
            if(sent.Code!=0) return sent;
            return Adb(device.Prefix+"shell \"umask 077; cat "+path+".part >> "+path+
                " && wc -c < "+path+"\"",12);
        }
        public Reply InstallFile(Board device,string path,string folder,bool downgrade)
        { return Adb(device.Prefix+"shell pm "+InstallCommand(downgrade)+path,200); }
        public void Remove(Board device,string path)
        { Adb(device.Prefix+"shell rm -f "+path+" "+path+".part",4); }
    }

    // One remote snapshot per read-locked local selection. Never resume by byte count alone.
    internal sealed class WifiTransfer
    {
        internal const int BlockSize=512*1024;
        IWifiFiles files;
        string path;
        Board owner;
        public bool Pending { get { return path!=null; } }
        internal string StagedPath { get { return path; } }
        public long Sent { get; private set; }
        public long Size { get; private set; }
        public int Percentage { get { return Size==0 ? 0 : (int)(Sent*100/Size); } }

        public void Rebind(Board current)
        {
            if(Pending && owner.SamePair(current)) owner=current;
        }

        public void Discard()
        {
            if(!Pending) return;
            try { files.Remove(owner,path); }
            catch(Exception) { /* Stale transports must never be replaced to perform cleanup. */ }
            path=null;
        }

        Outcome Pause(Reply error)
        {
            if(error.Has("No space left") || error.Has("Permission denied") || error.Has("sha256sum: not found"))
            {
                Discard();
                return new Outcome("无法暂存或校验安装包",error.Has("No space left") ?
                    "板上存储空间不足，尚未安装。请腾出空间后再试。" : "请检查板端临时目录和校验工具，。尚未安装。");
            }
            if(!owner.Wifi)
            {
                Discard();
                return new Outcome("USB 暂存失败","未卸载原程序。请核对数据线、存储空间和设备状态后再操作。");
            }
            string reason=error.Code==-1 ? "传输超时" : error.Has("offline") || error.Has("closed") ||
                error.Has("failed to write") || error.Has("write failed") || error.Has("disconnect") ? "连接中断" : "未能确认传输结果";
            return new Outcome("无线传输暂停 · "+Percentage+"%",reason+"，尚未安装。"+
                (owner.Paired ? "请保持窗口打开，原屏幕连接后点击「继续下载」。" : "连接仍在时可继续下载。手动 IP 连接断开后需重新连接并选包。"));
        }

        Outcome Verify(FileStream input,bool complete)
        {
            var result=files.Inspect(owner,path);
            if(result.Code!=0) return Pause(result);
            var match=Regex.Match(result.Out,@"\A\s*(\d+)(?:\s+([0-9a-fA-F]{64})\s+[^\r\n]+)?\s*\z");
            long count;
            if(!match.Success || !long.TryParse(match.Groups[1].Value,out count)) return Pause(result);
            bool valid=count<=Size && (!complete || count==Size);
            input.Position=0;
            if(valid && count>0)
            {
                using(var hash=SHA256.Create())
                {
                    byte[] buffer=new byte[BlockSize];
                    for(long left=count;left>0;)
                    {
                        int n=input.Read(buffer,0,(int)Math.Min(left,buffer.Length));
                        if(n==0) throw new EndOfStreamException();
                        hash.TransformBlock(buffer,0,n,buffer,0);
                        left-=n;
                    }
                    hash.TransformFinalBlock(new byte[0],0,0);
                    valid=String.Equals(BitConverter.ToString(hash.Hash).Replace("-",""),match.Groups[2].Value,
                        StringComparison.OrdinalIgnoreCase);
                }
            }
            if(!valid)
            {
                Discard();
                Sent=0;
                return new Outcome("文件校验失败","板上数据与所选文件不一致，未提交安装。请重新下载。");
            }
            Sent=count;
            return null;
        }

        public Outcome Upload(IWifiFiles channel,Board target,string folder,Action<string> phase,Action<long,long> progress)
        {
            if(Pending && !owner.Same(target) && !owner.SamePair(target))
                return new Outcome("连接已改变","请确认安卓板并重新选择安装包。");
            bool resume=Pending;
            owner=target;
            files=channel;
            string part=Path.Combine(folder,"block.bin");
            using(var input=File.OpenRead(Path.Combine(folder,"package.apk")))
            {
                Size=input.Length;
                if(resume)
                {
                    phase("正在核对已传数据");
                    var failed=Verify(input,false);
                    if(failed!=null) return failed;
                }
                else
                {
                    Sent=0;
                    path="/data/local/tmp/sr71-"+Guid.NewGuid().ToString("N")+".apk";
                }
                phase(target.Wifi ? "正在无线传输" : "正在通过 USB 暂存");
                if(progress!=null) progress(Sent,Size);
                byte[] buffer=new byte[BlockSize];
                try
                {
                    while(Sent<Size)
                    {
                        int n=input.Read(buffer,0,buffer.Length);
                        if(n==0) throw new EndOfStreamException();
                        using(var file=File.Create(part)) file.Write(buffer,0,n);
                        var receipt=files.AppendBlock(owner,path,folder);
                        long total;
                        if(receipt.Code!=0 || !long.TryParse(receipt.Out,out total) || total!=Sent+n)
                            return Pause(receipt);
                        Sent=total;
                        if(progress!=null) progress(Sent,Size);
                    }
                }
                finally { File.Delete(part); }
                phase("传输完成，正在校验文件");
                return Verify(input,true);
            }
        }

        public Reply Submit(string folder,bool downgrade)
        {
            try { return files.InstallFile(owner,path,folder,downgrade); }
            finally { Discard(); }
        }
    }
}
