using System;
using System.IO;
using System.Net.Sockets;
class Interop {
    public static void Main(){
        string pin=Console.ReadLine();
        using(var sock=new TcpClient("127.0.0.1",Wire.Port)){
            sock.ReceiveTimeout=3500;
            var link=sock.GetStream();
            Wire.Login(link,pin);
            using(var stdout=Console.OpenStandardOutput()) {
                for(int i=0;i<3;i++){
                    var frame=Wire.Packet(link);
                    stdout.Write(frame,0,frame.Length);
                }
            }
        }
    }
}
