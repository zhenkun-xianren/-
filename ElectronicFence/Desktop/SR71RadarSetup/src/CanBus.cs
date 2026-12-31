using System;
using System.IO;
using System.Collections.Generic;
using System.Runtime.InteropServices;

namespace SR71 {
    // Both 32-bit vendor SDKs expose the VCI_* stdcall ABI with VCI_CAN_OBJ=24 bytes.
    sealed class CanBus : IBus {
        const int Record=24, Batch=128;
        [DllImport("kernel32.dll",CharSet=CharSet.Unicode,SetLastError=true)]
        static extern IntPtr LoadLibraryEx(string file, IntPtr reserved,uint flags);
        [DllImport("kernel32.dll",ExactSpelling=true)]
        static extern IntPtr GetProcAddress(IntPtr handle,string name);
        [DllImport("kernel32.dll")] static extern bool FreeLibrary(IntPtr lib);
        [UnmanagedFunctionPointer(CallingConvention.StdCall)] delegate uint Fn2(uint type,uint index);
        [UnmanagedFunctionPointer(CallingConvention.StdCall)] delegate uint Fn3(uint type,uint index,uint param);
        [UnmanagedFunctionPointer(CallingConvention.StdCall)] delegate uint InfoFn(uint type,uint index,IntPtr dest);
        [UnmanagedFunctionPointer(CallingConvention.StdCall)] delegate uint InitFn(uint type,uint index,uint port,IntPtr config);
        [UnmanagedFunctionPointer(CallingConvention.StdCall)] delegate uint TxFn(uint type,uint index,uint port,IntPtr data,uint count);
        [UnmanagedFunctionPointer(CallingConvention.StdCall)] delegate uint RxFn(uint type,uint index,uint port,IntPtr data,uint count,int waitMs);
        Fn3 open, reset, start, clear, available;
        Fn2 close;
        InfoFn info; InitFn init; TxFn transmit; RxFn receive;
        readonly List<uint> ports=new List<uint>();
        readonly Bundle files=new Bundle();
        readonly Box device;
        IntPtr library=IntPtr.Zero, buffer=IntPtr.Zero;
        uint board;
        bool sent;
        T Bind<T>(string export) where T:class {
            IntPtr ptr=GetProcAddress(library,"VCI_"+export);
            if (ptr==IntPtr.Zero) throw new CheckFailed("通信库不完整，请重新获取配置工具。");
            return Marshal.GetDelegateForFunctionPointer(ptr,typeof(T)) as T;
        }
        internal CanBus(Box box,bool validateOnly) {
            device=box;
            try {
                if(IntPtr.Size!=4) throw new PlatformNotSupportedException();
                string dll=files.Unpack(box.Brand=="cx"?"cx/ControlCAN.dll":"zlg/usbcan.dll");
                library=LoadLibraryEx(dll,IntPtr.Zero,0x900); // DLL_LOAD_DIR | SYSTEM32
                if(library==IntPtr.Zero) throw new CheckFailed("无法载入通信库（"+Marshal.GetLastWin32Error()+"），请检查程序完整性。");
                open=Bind<Fn3>("OpenDevice"); close=Bind<Fn2>("CloseDevice");
                info=Bind<InfoFn>("ReadBoardInfo"); init=Bind<InitFn>("InitCAN"); start=Bind<Fn3>("StartCAN");
                available=Bind<Fn3>("GetReceiveNum"); clear=Bind<Fn3>("ClearBuffer"); reset=Bind<Fn3>("ResetCAN");
                receive=Bind<RxFn>("Receive"); transmit=Bind<TxFn>("Transmit");
                buffer=Marshal.AllocHGlobal(Record*Batch);
                if(validateOnly)return;
                EnsurePresent();
                foreach(uint type in new uint[]{4,3}) {
                    if(open(type,0,0)!=1) continue;
                    board=type;
                    Marshal.Copy(new byte[128],0,buffer,128);
                    int count=info(board,0,buffer)==1?Marshal.ReadByte(buffer,10):0;
                    if(count<1 || count>2 || (board==3 && count!=1)){
                        close(board,0); board=0; continue;
                    }
                    for(uint port=0;port<count;port++){
                        byte[] cfg=new byte[16];
                        for(int i=4;i<=7;i++) cfg[i]=255;
                        cfg[12]=1; cfg[13]=0; cfg[14]=0x1c; cfg[15]=0; // all, 500K, normal ACK
                        Marshal.Copy(cfg,0,buffer,cfg.Length);
                        if(init(type,0,port,buffer)!=1 || start(type,0,port)!=1)
                            throw new CheckFailed("CAN 通道启动失败。请关闭其他调试工具并重新插入盒子。");
                        ports.Add(port);
                    }
                    return;
                }
                throw new CheckFailed("盒子没有返回有效的板卡信息。请关闭其他 CAN 工具，检查驱动后再试。");
            } catch {Dispose();throw;}
        }
        public void EnsurePresent(){device.Check(true);}
        public void Flush() {
            foreach(uint p in ports) if(clear(board,0,p)!=1)
                throw new CheckFailed("无法清空 CAN 接收缓存。请检查盒子连接。");
        }
        public IEnumerable<Frame> Poll() {
            foreach(uint port in ports) {
                uint count=available(board,0,port);
                if(count==0) continue;
                if(count==uint.MaxValue || count>4096) throw new CheckFailed("CAN 通信中断或数据堆积，请检查盒子和总线。");
                uint read=receive(board,0,port,buffer,Math.Min((uint)Batch,count),0);
                if(read>Batch) throw new CheckFailed("读取失败，请检查 USB-CAN 连接。");
                for(int i=0;i<read;i++) {
                    IntPtr f=IntPtr.Add(buffer,i*Record);
                    int id=Marshal.ReadInt32(f,0);
                    if(Marshal.ReadByte(f,10)!=0 || Marshal.ReadByte(f,11)!=0 || Protocol.Sensor(id)<0)continue;
                    int length=Marshal.ReadByte(f,12);
                    if(length>8) throw new CheckFailed("报文长度异常。请确认当前连接的是 SR71。");
                    var data=new byte[length]; Marshal.Copy(IntPtr.Add(f,13),data,0,length);
                    yield return new Frame((int)port,id,data);
                }
            }
        }
        public void SendOnce(Frame f) {
            if(sent || !ports.Contains((uint)f.Port) || f.Id<0x200 || f.Id>0x270 || (f.Id&15)!=0 || f.Bytes.Length!=8)
                throw new CheckFailed("请求已取消，请重新检测。");
            byte[] d=f.Bytes;
            if((d[0]!=0x82 && d[0]!=0x88 && d[0]!=0x8A) || d[1]!=0 || d[2]!=0 || d[3]!=0 ||
                d[5]!=0x80 || d[6]!=0 || d[7]!=0 || d[4]>12 || ((d[0]&2)!=0 ? ((d[4]&7)<1 || (d[4]&7)>4) : (d[4]&7)!=0)
                || ((d[0]&8)!=0)!=((d[4]&8)!=0)) throw new CheckFailed("参数校验失败，未写入。");
            var raw=new byte[Record];
            Buffer.BlockCopy(BitConverter.GetBytes(f.Id),0,raw,0,4);
            raw[9]=1; // single-shot, no automatic retransmission
            raw[12]=8; Buffer.BlockCopy(f.Bytes,0,raw,13,8);
            Marshal.Copy(raw,0,buffer,Record); sent=true;
            if(transmit(board,0,(uint)f.Port,buffer,1)!=1)
                throw new CheckFailed("未能确认指令送达。请保持供电，重新检测当前参数。");
        }
        public void Dispose(){
            if(board!=0){
                foreach(uint p in ports) reset(board,0,p);
                close(board,0);board=0;
            }
            if(buffer!=IntPtr.Zero) {Marshal.FreeHGlobal(buffer); buffer=IntPtr.Zero;}
            if(library!=IntPtr.Zero) {FreeLibrary(library); library=IntPtr.Zero;}
            files.Dispose();
        }
    }
}
