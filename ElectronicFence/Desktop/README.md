# 围栏雷达 · Windows 热点转发器

在本目录执行 `Build.cmd`，使用 Windows .NET Framework 4.x 自带的 C# 编译器，生成 `bin\RadarBridge.exe` 和 `bin\LinkTest.exe`。转发器为 x86，默认选择模拟数据，需手动启动。模拟无需雷达、摄像头或厂商库。

1. 电脑开启移动热点，手机连入，选择对应的热点 IPv4。选择模拟场景并启动转发，手机输入地址和窗口中的 8 位连接码。
2. 可选把手机端生成的调试 APK 命名为 `RadarView.apk` 放在 EXE 同目录。“手机取 APK”只临时提供该文件，网址 5 分钟或成功发送一次后失效。可选将手机分支生成的 RadarDemo.html 同样放在 EXE 旁，以便打开浏览器预览。
3. 安卓板中继模式需输入板端共享的地址与板端码。手机端使用转发器地址与电脑码。USB-CAN 模式需要本机安装匹配的驱动，按设备选择型号和通道。厂商 x86 ControlCAN.dll、kerneldlls/usbcan.dll 和 kerneldlls/kerneldll.ini 由使用方从授权工具包提供。只听模式为 500 kbit/s，依赖总线上有正常通信的设备，不提供下发命令。
4. 仅在可信局域网使用。帧传输 TCP 38771，单接收端。临时下载 TCP 38772。连接码每次启动重新生成，数据未加密。使用完毕关闭转发器。

## 验证

- `bin\LinkTest.exe` 检查目标组帧、重复计数处理、未完成测量、超时和全部 480 帧模拟数据。使用 `export` 和目标文件夹作为两个参数可以再生成 4 个样本文件。
- `bin\LinkTest.exe <端口文件路径>` 在本机临时监听，将端口写入文件。手机端单元测试读取环境变量 `RADAR_TEST_PORT` 后发起回环测试。
- 执行 `TestBridge.cmd` 验证连接码、四场景切换和临时下载。测试构建仅接受回环地址。若 `bin` 下没有 RadarView.apk，跳过下载测试。
- 未经实车或 USB-CAN 设备验证。程序只供观察。
