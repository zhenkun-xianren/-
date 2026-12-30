@echo off
setlocal
cd /d "%~dp0"
if not exist bin mkdir bin
"%SystemRoot%\Microsoft.NET\Framework\v4.0.30319\csc.exe" /nologo /codepage:65001 /platform:x86 /define:TEST_LOOPBACK /out:bin\BridgeTest.exe /r:System.Security.dll HotspotLink.cs RadarData.cs Bridge.cs UsbCan.cs BridgeTest.cs || exit /b 1
bin\BridgeTest.exe
