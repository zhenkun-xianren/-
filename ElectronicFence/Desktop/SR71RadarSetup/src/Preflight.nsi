; Native startup check. No persistent install or machine changes.
Unicode true
RequestExecutionLevel user
Name "SR71 雷达配置助手"
Caption "SR71 雷达配置助手"
Icon "app.ico"
SilentInstall silent
AutoCloseWindow true
SetCompress off
CRCCheck force
VIProductVersion "1.1.1.0"
VIAddVersionKey /LANG=2052 "ProductName" "SR71 雷达配置助手"
VIAddVersionKey /LANG=2052 "FileDescription" "SR71 雷达配置助手"
VIAddVersionKey /LANG=2052 "FileVersion" "1.1.1.0"
VIAddVersionKey /LANG=2052 "ProductVersion" "1.1.1.0"
VIAddVersionKey /LANG=2052 "LegalCopyright" ""
LoadLanguageFile "${NSISDIR}\Contrib\Language files\SimpChinese.nlf"
!ifdef TEST_RELEASE
  OutFile "..\work\PreflightTest.exe"
!else
  OutFile "..\SR71-RadarSetup.exe"
!endif

Section
  SetRegView 32
  ClearErrors
  !ifdef TEST_RELEASE
    StrCpy $0 ${TEST_RELEASE}
  !else
    ReadRegDWORD $0 HKLM "SOFTWARE\Microsoft\NET Framework Setup\NDP\v4\Full" "Release"
    IfErrors missing
  !endif
  IntCmp $0 528040 ready missing ready
missing:
  SetErrorLevel 10
  !ifndef TEST_RELEASE
    MessageBox MB_ICONEXCLAMATION|MB_YESNO "运行环境未就绪$\r$\n$\r$\n未检测到 .NET Framework 4.8 或更高版本。请安装后重新打开助手。$\r$\n$\r$\n现在打开微软官方下载页吗？" IDNO done
    ExecShell "open" "https://dotnet.microsoft.com/zh-cn/download/dotnet-framework/net48"
  !endif
  Goto done
ready:
  !ifdef TEST_RELEASE
    SetErrorLevel 0
  !else
    InitPluginsDir
    SetOutPath "$PLUGINSDIR"
    File "/oname=SR71-RadarSetup.exe" "..\work\SR71-Wizard.exe"
    ClearErrors
    ExecWait '"$PLUGINSDIR\SR71-RadarSetup.exe"' $1
    IfErrors failed
    SetErrorLevel $1
    Goto done
  failed:
    MessageBox MB_ICONEXCLAMATION|MB_OK "无法启动配置助手。请检查临时文件夹权限，或重新获取完整程序。"
    SetErrorLevel 11
  !endif
done:
SectionEnd
