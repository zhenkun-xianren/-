# SR71Radar 1.5.1 主画面退出按钮

本目录针对原版 1.5.1 的干净源码，提供可重复构建的修改脚本、Kotlin 源码和测试。它独立于同分支的两级报警工程。包名保持 `com.sr71.radar`，未修改报警阈值、目标分类、PLC 映射和开机方向工具。

## 使用

在车辆已独立停稳或台架上操作。主画面下方「设置」右侧有「退出」。点击后输入原工程配置的管理员密码，点「确认退出」。不需要连接电脑或网络。取消、密码有误、没有可用系统桌面或桌面启动请求失败时保留监测。

密码通过后，程序标记本次为人工退出，显式打开另一个系统桌面，停止看门狗、监测和本机报警并移除任务。保留原工程的资源释放流程，增加退出期间对 CAN 初始化和重试的检查。退出不会主动改变系统默认桌面，也不额外发送 PLC 命令。若雷达仍是默认桌面，按 Home 可能重新进入雷达。再次启动和开机行为沿用原工程。软件退出不表示外部报警器、制动器或继电器已复位。

## 从原始工程构建

使用项目所有者提供的 `SR71Radar-1.5.1-源码.zip`，SHA-256 为 `5D659DBF0263144C1052243AC2DE4BCF9BD9716C382C8DFBAFBEE4E38844A658`。原包中的本地配置、密钥、第三方库和模型请从授权副本取得，勿上传原包、构建目录、设备数据或生成的 APK。需要 JDK 17、Android SDK 34、Build Tools 34.0.0、NDK 25.2.9519653 和 CMake 3.22.1。使用原包自带的 Gradle 8.9 Wrapper，设置好 JAVA_HOME 和 ANDROID_HOME。

在本目录打开 PowerShell 7，将以下路径换成自己的路径。每次使用干净的新目录，脚本将修改解压后的副本。

```powershell
$archive = 'D:\Input\SR71Radar-1.5.1-源码.zip'
if ((Get-FileHash $archive).Hash -ne '5D659DBF0263144C1052243AC2DE4BCF9BD9716C382C8DFBAFBEE4E38844A658') { throw 'Unexpected archive' }
$root = 'D:\Build\Exit151'
if (Test-Path $root) { throw 'Select an empty new build path' }
Expand-Archive -LiteralPath $archive -DestinationPath $root
$project = "$root\SR71Radar"
.\Apply-Exit.ps1 -Project $project
& "$project\gradlew.bat" -p $project :app:assembleDebug :app:testDebugUnitTest
```

输出位于 `app/build/outputs/apk/debug/app-debug.apk`。签名由本地构建环境决定。签名不同无法直接覆盖，卸载可能删除配置、录像、授权和历史记录。部署前应独立停车，确认备份及恢复条件。

## 离线界面测试

在上面已应用修改的源码基础上，创建独立测试副本。仅在测试副本跳过硬件初始化和原生 CAN 库加载，用 Robolectric 4.12.2 和 Android 34 运行真实布局与点击事件。不要把测试副本打包装板。

```powershell
$scratch = 'D:\Build\Exit151UiCheck'
.\Prepare-UiTest.ps1 -Project $project -Scratch $scratch
& "$project\gradlew.bat" -p $scratch :app:testDebugUnitTest --tests com.sr71.radar.ExitUiTest
```

测试生成的界面图片位于测试副本的 `evidence` 目录。离线缓存可用时可通过 `-PandroidRuntime=路径` 指定本地 Robolectric 运行库。

本次构建通过 4 项原协议测试、4 项退出逻辑测试和 1 项界面测试。界面测试检查 1280 和 800 像素宽度的按钮位置、重复点击、空密码和错密码、取消、无桌面、系统桌面选择及人工退出标记。实板仅核验安装包和未启动状态，未实测退出、再次开机及现场设备联动。
