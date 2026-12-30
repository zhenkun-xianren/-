using System;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading;

// ControlCAN.dll (x86) from the local vendor tool. No send/configuration frames.
internal static class UsbCan {
    [StructLayout(LayoutKind.Sequential)]
    struct Init { public uint Code,Mask,Reserved; public byte Filter,Timing0,Timing1,Mode; }
    [DllImport("ControlCAN.dll")] static extern uint VCI_OpenDevice(uint type,uint dev,uint reserved);
    [DllImport("ControlCAN.dll")] static extern uint VCI_CloseDevice(uint type,uint dev);
    [DllImport("ControlCAN.dll")] static extern uint VCI_InitCAN(uint type,uint dev,uint ch,ref Init config);
    [DllImport("ControlCAN.dll")] static extern uint VCI_StartCAN(uint type,uint dev,uint ch);
    [DllImport("ControlCAN.dll")] static extern uint VCI_Receive(uint type,uint dev,uint ch,IntPtr buffer,uint n,int waitMs);

    internal static void Run(Bridge owner,uint type,uint ch) {
        var init=new Init { Mask=0xffffffff,Filter=1,Timing0=0,Timing1=0x1c,Mode=1 };
        const int batch=256, size=24;
        byte[] frames=new byte[batch*size], data=new byte[8];
        var bank=new FrameBank();
        IntPtr buffer=Marshal.AllocHGlobal(frames.Length);
        bool opened=false;
        try {
            opened=VCI_OpenDevice(type,0,0)==1;
            if(!opened) throw new IOException("无法打开 USB-CAN，请检查驱动及设备占用");
            if(VCI_InitCAN(type,0,ch,ref init)!=1 || VCI_StartCAN(type,0,ch)!=1)
                throw new IOException("USB-CAN 初始化失败，请核对通道");
            owner.SourceState="CAN 500 kbit/s · 只听";
            long then=-100;
            while(owner.Active) {
                uint count=VCI_Receive(type,0,ch,buffer,batch,0);
                if(count>batch) throw new IOException("USB-CAN 断开，请重新连接设备");
                if(count!=0) Marshal.Copy(buffer,frames,0,(int)count*size);
                long now=owner.Clock.ElapsedMilliseconds;
                for(int offset=0;offset<count*size;offset+=size) {
                    if(frames[offset+10]!=0 || frames[offset+11]!=0 || frames[offset+12]!=8) continue;
                    Buffer.BlockCopy(frames,offset+13,data,0,8);
                    bank.Can(BitConverter.ToInt32(frames,offset),data,now);
                }
                if(now-then>=80) {owner.Publish(bank.Snapshot(now,false));then=now;}
                if(count==0) Thread.Sleep(4);
            }
        } finally {
            if(opened) VCI_CloseDevice(type,0);
            Marshal.FreeHGlobal(buffer);
        }
    }
}
