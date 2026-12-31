# 安卓板雷达分类开关 · 界面预览

以同分支的 RadarExit151 为界面基线。两个开关位于后视频下方，默认都开。关闭某类时，图上的点、标签、目标列表、目标总数和距离仍然保留。仅开启的雷达和类别参与模拟区域报警与制动请求。摄像头使用原来独立的判断。检测物包含固定物和疑似车等非疑似人标签。原算法按运动特征推断类别，静止人员也可能被当作固定物。

这是电脑端预览。HTML 使用离线 Android 界面测试生成的 12 张图，可点击「检测人」和「检测物」并切换区域内目标。其余控件只展示外观。预览不通信、不安装、不控制设备，也不作为现场制动验收依据。

## 复现

用同级 RadarExit151 说明中的原版源码和修改脚本准备一份退出按钮版工程。使用其 JDK、Android SDK 及 Gradle 环境。在本目录用 PowerShell 7 执行以下命令，将示例路径换为本地路径。测试目录应是未使用过的新目录。

```powershell
$project = 'D:\Build\Exit151\SR71Radar'
$scratch = 'D:\Build\RadarControlsPreview'
.\Prepare-TargetUiTest.ps1 -Project $project -Scratch $scratch
& "$project\gradlew.bat" -p $scratch :app:testDebugUnitTest
if ($LASTEXITCODE) { throw 'Preview tests failed' }
.\Export-Preview.ps1 -Evidence "$scratch\evidence" -Output "$scratch\preview"
```

入口脚本先在测试副本跳过硬件初始化，再仅在副本应用界面改动，清空视频输入地址。在 Robolectric Android 34 中用模拟数据检查两类独立开关、报警区域、制动请求、摄像头独立报警和退出对话框。测试不启动串口线程。离线 Gradle 缓存和 Robolectric 运行库齐全时可追加 `--offline "-PandroidRuntime=本地运行库目录"`。

打开输出目录内的 `雷达分类开关.html` 可离线体验。生成的图和 HTML 含原界面上的本地信息，应留在本地。不要把测试副本打包上板。
