@echo off
setlocal DisableDelayedExpansion
chcp 65001 >nul
if not defined RANGE_PYTHON set "RANGE_PYTHON=python"
if not defined RANGE_MODEL set "RANGE_MODEL=%~dp0yolov8n_416.onnx"
if not defined RANGE_OUTPUT set "RANGE_OUTPUT=%~dp0out"
if "%~1"=="" (
 echo 请将一段 16:9 横屏录像拖到本文件上，默认处理前 60 秒。
 pause
 exit /b 1
)
if not exist "%~f1" exit /b 1
set "OUT=%RANGE_OUTPUT%\Review-%RANDOM%-%RANDOM%"
if exist "%OUT%" exit /b 1
echo 正在电脑上处理前 60 秒，请稍候。
"%RANGE_PYTHON%" -B -X utf8 -u "%~dp0prepare.py" --model "%RANGE_MODEL%" --video "%~f1" --seconds 60 --out "%OUT%"
if errorlevel 1 (
 echo 导入失败，请检查录像和本机环境。
 if not defined RANGE_NO_OPEN pause
 exit /b 1
)
if not defined RANGE_NO_OPEN start "" "%OUT%\Replay.html"
echo 回放已保存到 "%OUT%"
