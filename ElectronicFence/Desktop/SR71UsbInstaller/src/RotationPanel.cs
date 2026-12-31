using System;
using System.Threading.Tasks;
using System.Windows.Controls;

namespace RadarUsb
{
    internal sealed partial class Panel
    {
        ScreenDirection direction, original;
        bool readingDirection, directionChecked, turning, directionError;
        string directionNote="";
        Button left, right, rotate, restoreDirection;

        void SetupRotation()
        {
            left=Get<Button>("RotateLeft");
            right=Get<Button>("RotateRight");
            rotate=Get<Button>("Rotate");
            restoreDirection=Get<Button>("RestoreDirection");
            left.Click+=(s,e)=>{ if(left.IsEnabled) ChangeDirection(Turn.Left); };
            right.Click+=(s,e)=>{ if(right.IsEnabled) ChangeDirection(Turn.Right); };
            rotate.Click+=(s,e)=>{
                if(!rotate.IsEnabled) return;
                if(direction==null) RefreshDirection();
                else ChangeDirection(Turn.Half);
            };
            restoreDirection.Click+=(s,e)=>{ if(restoreDirection.IsEnabled) ChangeDirection(Turn.Restore); };
        }

        void ResetDirection()
        {
            direction=original=null;
            directionChecked=directionError=false;
            directionNote="";
        }

        void RotationButtons()
        {
            Get<StackPanel>("DirectionPanel").Visibility=VisibleWhen(!wirelessMode || board.Ready);
            bool retryRead=board.Ready && directionChecked && direction==null && !readingDirection;
            bool available=!busy && board.Ready && !readingDirection;
            left.IsEnabled=right.IsEnabled=available && direction!=null;
            rotate.IsEnabled=available && (retryRead || direction!=null);
            restoreDirection.IsEnabled=available && direction!=null && original!=null;
            rotate.Content=retryRead?"重读方向":"旋转 180°";
            left.ToolTip=TurnHint(Turn.Left);
            right.ToolTip=TurnHint(Turn.Right);
            rotate.ToolTip=retryRead?"只读取当前屏幕方向":TurnHint(Turn.Half);
            restoreDirection.ToolTip=original==null?"本次连接尚未调整方向":
                "恢复首次调整前的设置，当时屏幕为 "+original.Angle+"。断开后记录清空。";
            Label("Angle").Text=direction==null?"—":direction.Angle;
            string hint=directionNote;
            if(!board.Ready) hint="连接屏幕后可调整，无需选择 APK。";
            else if(turning) hint="正在调整整屏方向并核对结果…";
            else if(direction==null && !retryRead) hint="正在读取屏幕方向…";
            else if(hint=="") hint="桌面和所有应用一起转动，无需安装 APK。";
            Label("DirectionHint").Text=hint;
            Label("DirectionHint").Foreground=Ink(directionError && !turning?"#A33E24":"#51687C");
        }

        string TurnHint(Turn turn)
        {
            return direction==null ? "等待读取屏幕角度" :
                "整屏从 "+direction.Angle+" 转到 "+direction.Turned(turn).Angle+"，影响桌面和所有应用。";
        }

        async void RefreshDirection()
        {
            if(closed || busy || readingDirection || !board.Ready) return;
            var target=board;
            var current=bridge;
            int stamp=epoch;
            readingDirection=true;
            RotationButtons();
            ScreenDirection result=null;
            try { result=await Task.Run(()=>{lock(wire) return current.ReadDirection(target);}); }
            catch(Exception) { }
            finally { readingDirection=false; }
            if(closed) return;
            if(stamp==epoch && target.Same(board))
            {
                directionChecked=true;
                if(result==null)
                {
                    directionError=true;
                    directionNote="未读到方向。可重试，部分系统不支持调整。";
                }
                else if(direction==null || !direction.Same(result))
                {
                    if(direction!=null && !direction.SameSettings(result)) original=null;
                    directionNote=original==null?"":"可以恢复本次连接旋转前的设置。";
                    directionError=false;
                }
                direction=result;
            }
            RotationButtons();
            if(board.Ready && !busy && !directionChecked) RefreshDirection();
        }

        async void ChangeDirection(Turn turn)
        {
            if(closed || busy || readingDirection || !board.Ready || direction==null || (turn==Turn.Restore && original==null)) return;
            var target=board;
            var current=bridge;
            var shown=direction;
            var previous=original;
            busy=turning=true;
            ++epoch;
            Buttons();
            try
            {
                var result=await Task.Run(()=>{lock(wire) return current.Rotate(target,shown,turn,previous);});
                direction=result.Current;
                original=result.Undo;
                directionNote=result.Text;
                directionError=!result.Ok;
            }
            catch(Exception)
            {
                direction=null;
                directionNote="未确认调整结果，请核对屏幕后重读方向。";
                directionError=true;
            }
            finally
            {
                busy=turning=false;
                Buttons();
            }
            Poll(false);
        }
    }
}
