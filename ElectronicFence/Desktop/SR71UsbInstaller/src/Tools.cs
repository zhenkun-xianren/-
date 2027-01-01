using System;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;

namespace RadarUsb
{
    internal sealed class Reply
    {
        public readonly int Code;
        public readonly string Out, Err;
        public Reply(int code, string output, string error = "")
        { Code = code; Out = output.Trim(); Err = error.Trim(); }
        public string All { get { return (Out + "\n" + Err).Trim(); } }
        public bool Has(string value) { return All.IndexOf(value, StringComparison.OrdinalIgnoreCase) >= 0; }
    }

    internal interface ICommands
    {
        Reply Adb(string args, int seconds);
        Reply Pair(string address, string code);
        Reply Install(string target, string path, bool downgrade);
        Reply Manifest(string workingDir);
        string SnapshotDigest(Stream input);
    }

    // No shell. Endpoints are parsed IPv4/port pairs. Pairing codes go to stdin only.
    internal sealed partial class Tools : ICommands, IWifiFiles
    {
        readonly string folder;
        static readonly string[] Parts = { "adb.exe", "AdbWinApi.dll", "AdbWinUsbApi.dll", "aapt2.exe",
            "NOTICE-platform.txt", "NOTICE-build.txt" };

        public static Tools Prepare()
        {
            string local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
            if (!String.IsNullOrEmpty(local))
            {
                try { return new Tools(local); }
                catch (UnauthorizedAccessException) { }
                catch (IOException) { }
            }
            return new Tools(Path.GetTempPath());
        }

        public Tools(string basePath)
        {
            using (var data = Assembly.GetExecutingAssembly().GetManifestResourceStream("sdk"))
            {
                if (data == null) throw new IOException("缺少内置的安卓工具，请重新获取完整程序。");
                string id = Hash(data).Substring(0, 18);
                data.Position = 0;
                folder = Path.Combine(basePath, "SR71Usb", "tools-" + id);
                Directory.CreateDirectory(folder);
                using (var archive = new ZipArchive(data, ZipArchiveMode.Read))
                foreach (string name in Parts)
                {
                    var part = archive.GetEntry(name);
                    if (part == null) throw new IOException("缺少安卓组件 " + name);
                    string dest = Path.Combine(folder, name);
                    using (var bytes = new MemoryStream())
                    {
                        using (var src = part.Open()) src.CopyTo(bytes);
                        if (File.Exists(dest))
                        {
                            bytes.Position = 0;
                            using (var existing = File.OpenRead(dest))
                                if (Hash(bytes) == Hash(existing)) continue;
                        }
                        string temp = dest + "." + Guid.NewGuid().ToString("N");
                        try
                        {
                            File.WriteAllBytes(temp, bytes.ToArray());
                            if (File.Exists(dest)) File.Replace(temp, dest, null);
                            else File.Move(temp, dest);
                        }
                        finally { if (File.Exists(temp)) File.Delete(temp); }
                    }
                }
            }
        }

        static string Hash(Stream input)
        {
            using (var hash = SHA256.Create()) return BitConverter.ToString(hash.ComputeHash(input)).Replace("-", "");
        }

        public Reply Adb(string args, int seconds) { return Run("adb.exe", args, folder, seconds); }
        public Reply Pair(string address, string code)
        { return Run("adb.exe", "pair " + address, folder, 35, code); }
        internal static string InstallCommand(bool downgrade)
        { return downgrade ? "install -r -d " : "install -r "; }
        public Reply Install(string target, string path, bool downgrade)
        { return Run("adb.exe", target + InstallCommand(downgrade) + "package.apk", path, 240); }
        public string SnapshotDigest(Stream input) { return Hash(input); }
        public Reply Manifest(string workingDir)
        { return Run("aapt2.exe", "dump badging package.apk", workingDir, 40); }

        static void Append(StringBuilder text, string line)
        {
            if (line == null) return;
            lock (text) { if (text.Length < 1024 * 1024) text.AppendLine(line); }
        }

        Reply Run(string file, string args, string cwd, int seconds, string input = null)
        {
            var info = new ProcessStartInfo(Path.Combine(folder, file), args);
            info.WorkingDirectory = cwd;
            info.UseShellExecute = false;
            info.CreateNoWindow = true;
            info.RedirectStandardError = info.RedirectStandardOutput = true;
            info.RedirectStandardInput = input != null;
            info.StandardOutputEncoding = info.StandardErrorEncoding = Encoding.UTF8;
            foreach (string key in new[] { "ANDROID_SERIAL", "ADB_SERVER_SOCKET", "ANDROID_ADB_SERVER_PORT", "ANDROID_ADB_SERVER_ADDRESS" })
                info.EnvironmentVariables.Remove(key);
            using (var proc = new Process { StartInfo = info })
            {
                var stdout = new StringBuilder();
                var stderr = new StringBuilder();
                proc.OutputDataReceived += (s, e) => Append(stdout, e.Data);
                proc.ErrorDataReceived += (s, e) => Append(stderr, e.Data);
                proc.Start();
                proc.BeginOutputReadLine();
                proc.BeginErrorReadLine();
                if (input != null)
                {
                    // ADB expects ASCII digits and one line ending, independent of the Windows code page.
                    byte[] bytes = Encoding.ASCII.GetBytes(input + "\n");
                    try
                    {
                        proc.StandardInput.BaseStream.Write(bytes, 0, bytes.Length);
                        proc.StandardInput.Close();
                    }
                    catch (IOException) { }
                    finally { Array.Clear(bytes, 0, bytes.Length); }
                }
                if (!proc.WaitForExit(seconds * 1000))
                {
                    try { proc.Kill(); } catch (InvalidOperationException) {}
                    return new Reply(-1, "", "TIMEOUT");
                }
                proc.WaitForExit();
                return new Reply(proc.ExitCode, stdout.ToString(), stderr.ToString());
            }
        }
    }
}
