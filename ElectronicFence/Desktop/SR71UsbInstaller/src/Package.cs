using System;
using System.IO;
using System.Text.RegularExpressions;

namespace RadarUsb
{
    internal sealed class Release
    {
        public const string Id = "com.sr71.radar";
        public const string CameraId = "com.sr71.camerabench";
        public readonly string PackageName;
        public static string AppName(string id)
        {
            if (id == Id) return "SR71Radar 雷达主程序";
            if (id == CameraId) return "CameraBench 后摄识别试验";
            throw new InvalidDataException("仅支持 SR71Radar 雷达主程序和 CameraBench 后摄识别试验。");
        }
        public string App { get { return AppName(PackageName); } }
        public bool Camera { get { return PackageName == CameraId; } }
        public readonly string Name;
        public readonly long Code;
        public readonly string Digest, ApkPath;
        public Release(string name, long code, string digest="", string apkPath="", string packageName=Id)
        { AppName(packageName); PackageName=packageName; Name = name; Code = code; Digest = digest; ApkPath = apkPath; }
        public string Certificate { get { return Approved.Certificate(this); } }
        public string Origin { get { return Certificate==Approved.Factory ? "原厂版" :
            Certificate==Approved.Local ? "本机版" : "未核验"; } }
        public string Badge { get { return Certificate=="" ? " · 签名未核验" : " · "+Origin+" "+Certificate.Substring(0,8); } }

        public static Release FromApk(Reply result)
        {
            if (result.Code == -1) throw new InvalidDataException("读取超时，请把安装包复制到电脑后重试。");
            Match m = Regex.Match(result.Out, @"\Apackage: name='([^']+)' versionCode='([0-9]+)' versionName='([^'\r\n]*)'");
            long code;
            if (result.Code != 0 || !m.Success || !long.TryParse(m.Groups[2].Value, out code))
                throw new InvalidDataException("无法读取安装包。请确认文件完整，且是安卓 APK。");
            return new Release(m.Groups[3].Value, code, packageName:m.Groups[1].Value);
        }

        public static Release FromDevice(string dump, string packageName=Id)
        {
            AppName(packageName);
            // Use the active Packages section, never a disabled system package or a different application's version.
            Match section = Regex.Match(dump, @"(?ms)^[ \t]*Package \[" + Regex.Escape(packageName) + @"\][^\r\n]*\r?\n(?<body>.*?)(?=^[ \t]*Package \[|^\S|\z)");
            if (!section.Success) return null;
            string body = section.Groups["body"].Value;
            var code = Regex.Match(body, @"(?m)^\s*versionCode=(\d+)\b");
            var name = Regex.Match(body, @"(?m)^\s*versionName=([^\r\n]*)");
            long number;
            if (!code.Success || !name.Success || !long.TryParse(code.Groups[1].Value, out number)) return null;
            return new Release(name.Groups[1].Value.Trim(), number, packageName:packageName);
        }

        public bool IsOlderThan(Release current) { return current != null && PackageName == current.PackageName && Code < current.Code; }
        public bool Same(Release b) { return b != null && PackageName == b.PackageName && Code == b.Code && Name == b.Name; }
        public string Display { get { return String.IsNullOrWhiteSpace(Name) ? "版本号 " + Code : Name; } }
    }

    // Keep one read-locked snapshot from inspection through install. The original is never renamed or modified.
    internal sealed class Selection : IDisposable
    {
        public readonly string FileName, Folder;
        public readonly Release Version;
        public readonly WifiTransfer Transfer = new WifiTransfer();
        FileStream held;
        public Selection(string source, ICommands tools)
        {
            FileName = Path.GetFileName(source);
            if (!FileName.EndsWith(".apk", StringComparison.OrdinalIgnoreCase) &&
                !FileName.EndsWith(".apk.1.1", StringComparison.OrdinalIgnoreCase))
                throw new InvalidDataException("请选择 .apk 或 .apk.1.1 文件。");
            Folder = Path.Combine(Path.GetTempPath(), "SR71Usb-" + Guid.NewGuid().ToString("N"));
            try
            {
                Directory.CreateDirectory(Folder);
                string copy = Path.Combine(Folder, "package.apk");
                using (var input = File.OpenRead(source))
                {
                    if (input.Length == 0) throw new InvalidDataException("所选文件为空，请重新选择。");
                    using (var output = new FileStream(copy, FileMode.CreateNew, FileAccess.Write, FileShare.None))
                        input.CopyTo(output);
                }
                held = File.OpenRead(copy);
                var meta = Release.FromApk(tools.Manifest(Folder));
                Version = new Release(meta.Name,meta.Code,tools.SnapshotDigest(held),packageName:meta.PackageName);
            }
            catch { Dispose(); throw; }
        }

        public void Dispose()
        {
            Transfer.Discard();
            if (held != null) { held.Dispose(); held = null; }
            try
            {
                File.Delete(Path.Combine(Folder, "package.apk"));
                if (Directory.Exists(Folder)) Directory.Delete(Folder, false);
            }
            catch (IOException) { }
            catch (UnauthorizedAccessException) { }
        }
    }
}
