# 四路雷达界面演示

在本目录使用 PowerShell 7 生成独立的 Android Studio 工程。目标目录须为新目录，编译环境与安卓板主工程相同。

```powershell
.\CreatePreview.ps1 -Destination D:\SR71Preview
Set-Location D:\SR71Preview
.\gradlew.bat :app:assembleDebug
```

预览包名为 `com.sr71.radar.uipreview`。蓝色按钮切换画面，绿色按钮控制各路雷达是否参与演示。打开「检测人」和「检测静止物品」后，关闭左雷达，左雷达按钮会变灰，右下方「已开雷达」只显示前、后、右。切换显示方向不会改变开关状态。

雷达图不显示模拟报警表。预览包不启动硬件连接、看门狗、摄像头和控制输出。安卓板主程序仍使用原有的雷达报警和控制逻辑。
