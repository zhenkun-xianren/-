using System;
using System.Text.RegularExpressions;
using System.Threading;

namespace RadarUsb
{
    // The display's effective rotation can differ from the user preference if an
    // activity requests landscape. Read display 0, the same display that wm changes.
    internal sealed class ScreenDirection
    {
        public readonly int Quarter;
        public readonly string User, Fixed;
        ScreenDirection(int quarter,string user,string fixedMode)
        { Quarter=quarter; User=user; Fixed=fixedMode; }

        public string Angle { get { return (90*Quarter)+"°"; } }
        public ScreenDirection Opposite()
        {
            int next=(Quarter+2)%4;
            return new ScreenDirection(next,"lock "+next,"enabled");
        }
        public bool SameSettings(ScreenDirection d)
        { return d!=null && d.User==User && d.Fixed==Fixed; }
        public bool Same(ScreenDirection d)
        { return SameSettings(d) && d.Quarter==Quarter; }

        public static ScreenDirection Parse(string display,string user,string fixedMode)
        {
            if(!Regex.IsMatch(user,@"\A(?:free|lock [0-3])\z") ||
               !Regex.IsMatch(fixedMode,@"\A(?:enabled|disabled|default)\z")) return null;
            var section=Regex.Match(display,@"(?ms)^[ \t]*Display: mDisplayId=0\b.*?(?=^[ \t]*Display: mDisplayId=\d+\b|\z)");
            if(!section.Success) return null;
            var angle=Regex.Match(section.Value,@"(?m)^[ \t]*mCurrentRotation=ROTATION_(0|90|180|270)\b");
            var index=Regex.Match(section.Value,@"(?m)^[ \t]*mRotation=([0-3])\b");
            if(!angle.Success && !index.Success) return null;
            int quarter=angle.Success?int.Parse(angle.Groups[1].Value)/90:int.Parse(index.Groups[1].Value);
            if(index.Success && index.Groups[1].Value!=quarter.ToString()) return null;
            return new ScreenDirection(quarter,user,fixedMode);
        }
    }

    internal sealed class RotationResult
    {
        public readonly ScreenDirection Current, Undo;
        public readonly bool Ok;
        public readonly string Text;
        public RotationResult(ScreenDirection current,ScreenDirection undo,bool ok,string text)
        { Current=current; Undo=undo; Ok=ok; Text=text; }
    }

    internal sealed partial class Bridge
    {
        Reply ScreenCommand(Board target,string command)
        {
            var r=tools.Adb(target.Prefix+"shell "+command,10);
            if(r.Code!=0 || Regex.IsMatch(r.All,@"(?im)^\s*(?:error\b|exception\b|unknown command|permission denial|securityexception|usage:)"))
                throw new InvalidOperationException("设备不支持或未允许方向设置。");
            return r;
        }

        internal ScreenDirection ReadDirection(Board target)
        {
            if(target==null || !target.Ready || !target.Same(Detect(false))) return null;
            var display=ScreenCommand(target,"dumpsys window displays").Out;
            var user=ScreenCommand(target,"wm user-rotation").Out;
            var fixedMode=ScreenCommand(target,"wm fixed-to-user-rotation").Out;
            return ScreenDirection.Parse(display,user,fixedMode);
        }

        void ApplyDirection(Board target,ScreenDirection desire)
        {
            // The only arguments are parsed enumerated wm settings or computed quarters.
            if(!target.Same(Detect(false))) throw new InvalidOperationException();
            ScreenCommand(target,"wm user-rotation "+desire.User);
            if(!target.Same(Detect(false))) throw new InvalidOperationException();
            ScreenCommand(target,"wm fixed-to-user-rotation "+desire.Fixed);
        }

        ScreenDirection WaitDirection(Board target,ScreenDirection expected,bool settingsOnly)
        {
            for(int i=0;i<3;++i)
            {
                Thread.Sleep(i==0 ? 450 : 600);
                var read=ReadDirection(target);
                if(read==null) break;
                if(expected.Same(read) || (settingsOnly && expected.SameSettings(read))) return read;
            }
            return null;
        }

        internal RotationResult Rotate(Board target,ScreenDirection displayed,ScreenDirection restore)
        {
            bool undo=restore!=null;
            ScreenDirection before;
            try { before=ReadDirection(target); }
            catch(Exception) { before=null; }
            if(before==null)
                return new RotationResult(null,restore,false,"未能核对设备与方向，未执行旋转。请检查连接。");
            if(!before.Same(displayed))
                return new RotationResult(before,null,false,"方向设置已变化，请核对后重试。");
            var desired=restore??before.Opposite();
            try
            {
                ApplyDirection(target,desired);
                // Restoring app-controlled or free rotation restores its policy. The
                // actual angle can depend on the foreground app and device position.
                bool policy=undo && (desired.Fixed!="enabled" || desired.User=="free");
                var after=WaitDirection(target,desired,policy);
                if(after!=null)
                    return new RotationResult(after,undo?null:before,true,undo?
                        "已恢复本次连接旋转前的设置。":"已旋转 180°，桌面和所有应用一起转动。");
            }
            catch(Exception) { }
            // A failed first write may report no change. Never attempt recovery on a replacement.
            try
            {
                var current=ReadDirection(target);
                if(current!=null && !current.Same(before))
                {
                    ApplyDirection(target,before);
                    current=WaitDirection(target,before,false);
                }
                if(current!=null && before.Same(current))
                    return new RotationResult(current,restore,false,"方向调整未生效，已核对原设置未变。");
            }
            catch(Exception) { }
            return new RotationResult(null,restore??before,false,"未能确认方向或恢复结果，请检查屏幕与连接。");
        }
    }
}
