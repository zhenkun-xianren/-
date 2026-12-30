@echo off
setlocal
cd /d "%~dp0"
if not exist bin mkdir bin
set "CSC=%SystemRoot%\Microsoft.NET\Framework\v4.0.30319\csc.exe"
"%CSC%" /nologo /platform:x86 /codepage:65001 /target:winexe /out:bin\RadarBridge.exe /r:System.Drawing.dll /r:System.Windows.Forms.dll /r:System.Security.dll RadarWindow.cs HotspotLink.cs RadarData.cs Bridge.cs UsbCan.cs || exit /b 1
"%CSC%" /nologo /codepage:65001 /target:exe /out:bin\LinkTest.exe RadarData.cs TestServer.cs || exit /b 1
bin\LinkTest.exe
