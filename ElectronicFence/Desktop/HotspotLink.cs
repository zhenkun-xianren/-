using System;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Threading;

// The PC initiates TCP to the Wi-Fi gateway and acts as the TLS server.
// No inbound firewall rule or fixed PC address is needed for telemetry.
internal sealed class HotspotLink : IDisposable {
    internal const int Port=38773;
    static readonly string Folder=Path.Combine(Environment.GetFolderPath(
        Environment.SpecialFolder.LocalApplicationData),"SR71Radar","Pairing");
    static readonly string ClientFile=Path.Combine(Folder,"phone.bin");
    static readonly string IdentityFile=Path.Combine(Folder,"desktop.bin");
    public volatile bool Remembered;
    public readonly string Fingerprint;
    readonly X509Certificate2 identity;
    readonly object gate=new object();
    volatile bool closed;
    volatile TcpClient current;
    byte[] phoneHash;
#if TEST_LOOPBACK
    internal static string TestFolder;
    internal static int TestPort;
    static string PathFor(string p){return Path.Combine(TestFolder,Path.GetFileName(p));}
#else
    static string PathFor(string p){return p;}
#endif
    static byte[] Hash(byte[] value){
        using(var sha=SHA256.Create())return sha.ComputeHash(value);
    }
    static byte[] Load(string path){
        return ProtectedData.Unprotect(File.ReadAllBytes(PathFor(path)),null,DataProtectionScope.CurrentUser);
    }
    static void Save(string path,byte[] value){
        var blob=ProtectedData.Protect(value,null,DataProtectionScope.CurrentUser);
        var file=PathFor(path);
        var temp=file+"."+Guid.NewGuid().ToString("N")+".tmp";
        try { File.WriteAllBytes(temp,blob);File.Move(temp,file); }
        finally { if(File.Exists(temp))File.Delete(temp); }
    }
    internal static void Forget(){
        File.Delete(PathFor(ClientFile));
    }
    public HotspotLink(){
        Directory.CreateDirectory(Path.GetDirectoryName(PathFor(IdentityFile)));
        if(!File.Exists(PathFor(IdentityFile))){
            using(var rsa=RSA.Create()){
                rsa.KeySize=2048;
                var req=new CertificateRequest("CN=SR71 Radar",rsa,HashAlgorithmName.SHA256,RSASignaturePadding.Pkcs1);
                var now=DateTimeOffset.UtcNow;
                using(var cert=req.CreateSelfSigned(now.AddDays(-1),now.AddYears(10)))
                    Save(IdentityFile,cert.Export(X509ContentType.Pfx,""));
            }
        }
        identity=new X509Certificate2(Load(IdentityFile),"",X509KeyStorageFlags.UserKeySet);
        Fingerprint=BitConverter.ToString(Hash(identity.RawData),0,4).Replace("-","");
        if(File.Exists(PathFor(ClientFile))){
            phoneHash=Load(ClientFile);
            if(phoneHash.Length!=32)throw new InvalidDataException("请重置手机配对");
            Remembered=true;
        }
    }
    internal static bool Gateway(out IPAddress local,out IPAddress remote){
        local=remote=null;
        foreach(var nic in NetworkInterface.GetAllNetworkInterfaces()){
            if(nic.OperationalStatus!=OperationalStatus.Up ||
               nic.NetworkInterfaceType!=NetworkInterfaceType.Wireless80211)continue;
            var props=nic.GetIPProperties();
            foreach(var gateway in props.GatewayAddresses){
                var peer=gateway.Address;
                if(!Wire.Private(peer))continue;
                foreach(var address in props.UnicastAddresses){
                    if(!Wire.Private(address.Address)||address.IPv4Mask==null||peer.Equals(address.Address))continue;
                    var mask=address.IPv4Mask.GetAddressBytes();
                    var a=address.Address.GetAddressBytes();var b=peer.GetAddressBytes();
                    if(mask[0]==0 || Enumerable.Range(0,4).Any(i=>(a[i]&mask[i])!=(b[i]&mask[i])))continue;
                    local=address.Address;remote=peer;return true;
                }
            }
        }
        return false;
    }
    static bool Equal(byte[] a,byte[] b){
        if(a.Length!=b.Length)return false;
        int diff=0;
        for(int i=0;i<a.Length;i++)diff|=a[i]^b[i];
        return diff==0;
    }
    bool Authenticate(Stream tls,Bridge owner){
        Wire.Send(tls,new byte[]{83,82,55,49,1,(byte)(Remembered?1:0)});
        if(Remembered){
            if(tls.ReadByte()!=1 || !Equal(phoneHash,Hash(Wire.Read(tls,32))))return false;
        }else{
            if(tls.ReadByte()!=0 || !Wire.Accept(tls,owner.Code))return false;
            var key=Hash(Wire.Read(tls,32));
            lock(gate){
                if(closed)return false;
                Save(ClientFile,key);
                phoneHash=key;Remembered=true;
            }
        }
        tls.WriteByte(0x71);tls.Flush();
        return true;
    }
    internal void Run(Bridge owner){
        try{
            while(owner.Active && !closed){
                try{
#if TEST_LOOPBACK
                    var local=IPAddress.Loopback; var remote=local; int port=TestPort;
#else
                    IPAddress local,remote;int port=Port;
                    if(!Gateway(out local,out remote)){
                        owner.PhoneState="等待电脑连入手机热点";Thread.Sleep(1500);continue;
                    }
#endif
                    using(var client=new TcpClient(new IPEndPoint(local,0))){
                        current=client;
                        if(closed)return;
                        client.NoDelay=true;client.ReceiveTimeout=6000;client.SendTimeout=2500;
                        var result=client.BeginConnect(remote,port,null,null);
                        using(var wait=result.AsyncWaitHandle)
                            if(!wait.WaitOne(2200))throw new IOException();
                        client.EndConnect(result);
                        using(var tls=new SslStream(client.GetStream(),false)){
                            tls.AuthenticateAsServer(identity,false,SslProtocols.Tls12,false);
                            owner.PhoneState=Remembered?"正在验证手机":"请在手机输入一次配对码";
                            if(!Authenticate(tls,owner)){
                                owner.PhoneState="配对未通过";Thread.Sleep(1600);continue;
                            }
                            owner.Paired=true;owner.PhoneState="手机已连接 · 自动";
                            while(owner.Active && !closed){
                                Wire.Send(tls,owner.Latest());tls.Flush();Thread.Sleep(100);
                            }
                        }
                    }
                }catch(Exception error){
#if TEST_LOOPBACK
                    Console.Error.WriteLine(error.Message);
#endif
                    owner.PhoneState=error is AuthenticationException?"等待已配对手机":"等待手机 App · 自动重连";
                }finally{owner.Paired=false;current=null;}
                if(!closed)Thread.Sleep(1200);
            }
        }finally{identity.Dispose();}
    }
    public void Dispose(){
        lock(gate)closed=true;
        var c=current;if(c!=null)c.Close();
    }
}
