# 四路雷达界面演示

在本目录使用 PowerShell 7 生成独立的 Android Studio 工程。目标目录须为新目录，编译环境与安卓板主工程相同。

```powershell
.\CreatePreview.ps1 -Destination D:\SR71Preview
Set-Location D:\SR71Preview
.\gradlew.bat :app:assembleDebug
```

预览包名为 `com.sr71.radar.uipreview`，模拟四个方向均有人和静止物品。蓝色按钮切换显示，绿色按钮控制该方向是否参与演示。「检测人」和「检测静止物品」分别作用于全部已开的方向。两项都开时，关闭左雷达，表中左列应同时显示两项「不报警」。重新打开左雷达会恢复两项演示。

预览包不启动硬件连接、看门狗、摄像头和控制输出。模拟报警表只在预览包中显示。安卓板主程序仍使用原有的雷达报警和控制逻辑。
