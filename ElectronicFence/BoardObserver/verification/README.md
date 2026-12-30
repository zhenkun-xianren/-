# 额外测试

普通 Gradle 构建只执行 app/src/test 下的 10 个单元测试。这里的脚本只给测试配置添加依赖或测试源码。建议用 PowerShell 7 和 JDK 17 执行，在工程根目录运行。

## UI

准备 Robolectric 4.12.2 需要的 Android 14 测试运行库，将其目录传入 OBSERVER_ANDROID，给 OBSERVER_SHOTS 指定可写的截图目录。

```powershell
$env:OBSERVER_UI_TEST = (Resolve-Path ./verification/ui).Path
$env:OBSERVER_SHOTS = (New-Item -ItemType Directory -Path ./build/screens -Force).FullName
.\gradlew.bat -I verification/Ui.gradle :app:testDebugUnitTest --tests com.sr71.observer.MonitorUiTest --rerun
```

## 上位机和手机协议

在电脑端分支选取 ElectronicFence/Desktop/RadarData.cs，与 Interop.cs 一起使用 .NET Framework 的 C# 编译器编成控制台测试程序，完整路径传入 OBSERVER_BRIDGE_TEST。
将本目录的 interop/InteropTest.kt 与手机端分支中的 FrameReader.kt、Sr71Analysis.kt、Sr71Protocol.kt 复制到一个临时测试目录，将其路径传入 OBSERVER_INTEROP。上位机测试程序和安卓测试均只用本机回环地址。测试期间本机回环地址的 38771 端口需空闲。

```powershell
.\gradlew.bat -I verification/Interop.gradle :app:testDebugUnitTest --tests com.sr71.observer.InteropTest --rerun
```
