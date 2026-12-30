# SR71Radar 安卓工业板端

本分支保存 1.5.1 的脱敏源码、Gradle Wrapper、协议单元测试和模型恢复脚本。用 Android Studio 打开本目录下的 `SR71Radar`，不要打开整个嵌入式仓库。

## 构建和测试

使用 JDK 17、Gradle 8.9、Android SDK 34、Build Tools 34.0.0、NDK 25.2.9519653、CMake 3.22.1。请在本机设置 ANDROID_HOME，或使用不入库的 local.properties 指定 SDK。

在 PowerShell 中进入本目录。若需要 AI 功能，先从有权使用的 1.5.1 源码压缩包恢复 4 个模型和 arm64 运行库。脚本只读取清单中的 5 个文件，按 SHA-256 校验，拒绝覆盖内容不同的文件。模型、运行库和原始压缩包均不提交。

```powershell
.\RestoreAssets.ps1 -Archive 'D:\path\SR71Radar-1.5.1-源码.zip'
Set-Location .\SR71Radar
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

未恢复模型也能编译和运行协议测试，但不能进行 AI 检测。APK 输出在 `app/build/outputs/apk/debug/`。源码测试仅覆盖 PPI 帧、位映射和响应校验，未验证实车制动、相机或雷达。

## 本机配置

公开版移除了摄像头账号、口令、设备 IP、串口、站号、继电器映射和现场标识。以太网由系统配置，应用不再修改网卡 IP。应用读取私有目录 `files/config.json`，不会从 APK 的 assets 加载配置。禁止把实际配置、设备日志或签名文件提交到仓库。

以 `config.example.json` 为字段说明。空白示例不可直接使用。需在设备端设置非空退出密码，未启用的接口留空或关闭。CAN 启用时需指定接口及正整数比特率。启用串口时须按现场核对设备路径和站号；继电器编号为 1 至 4，0 表示不联动。配置修改后重启应用进程。配置缺失或未通过校验时，仅显示提示，不启动监控。

原有报警和制动输出逻辑仍在。离线测试应保持控制输出隔离。请勿将本地调试签名包直接覆盖到使用其他签名的设备上。
