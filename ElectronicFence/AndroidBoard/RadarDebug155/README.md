# SR71Radar 1.5.5 安卓板调试菜单

在 1.5.4 正式工程上新增两个入口。包名 com.sr71.radar，版本号 15。主界面底栏仍只有一个「雷达调试」按钮。打开选择菜单不会开始广播、监听或请求系统授权。

## 手机雷达调试

让安卓板接入手机热点，或让两端接入同一可信局域网。点「雷达调试 → 手机雷达调试」，板端显示 IP 和本次 8 位连接码。打开围栏雷达 1.2.0 的「连接设置」，手动填写 IP 和 8 位数字并选择新版四雷达 1 / 2 / 3 / 4，连接后切到「雷达实测」。

复用 1.5.4 的 RadarDebugLink 和四路只读协议，手机端不需要升级。传输内容不加密，仅在可信网络临时使用。点返回箭头回到入口菜单，点「收起面板」恢复下层画面。两者都保留当前共享会话。已连接时返回菜单可看到连接状态，重新进入手机页沿用已有会话。点「结束调试」清除连接码并关闭共享，返回入口菜单。

## 电脑程序下载

让电脑和安卓板加入同一可信无线网络，点「雷达调试 → 电脑程序下载」。程序尝试打开厂商提供的无线调试入口。若系统没有该入口或不允许外部应用打开，则转到开发者选项并尝试定位「无线调试」。若开发者选项也无法直接打开，则转到系统设置。厂商系统未必支持自动定位或无线配对，必要时可以使用 USB。

进入安卓系统的「无线调试」，根据现场需要开启开关，点「使用配对码配对设备」。在电脑下载助手输入系统弹窗里的 6 位配对码，需手动填写地址时使用同一弹窗的配对地址。操作说明见 [Android 官方 ADB 无线配对文档](https://developer.android.com/tools/adb#wireless)。

电脑入口只请求显示设置，不读取或生成系统配对码、不自动授权电脑、不安装 APK、不主动退出雷达程序，也不启动或结束手机共享。跳转后雷达主画面将暂时不可见。系统进程回收、实际更新 APK 或切换网络仍可能中断共享。仅在允许维护时操作。

## 构建

使用 PowerShell 7.2 以上、JDK 17、SDK 34、Build Tools 34.0.0、NDK 25.2.9519653、CMake 3.22.1 及原项目 Gradle Wrapper。设置 JAVA_HOME 和 ANDROID_HOME。保留同级目录 RadarExit151、RadarTargetControls、RadarDistance153、RadarDebug154 和 RadarDebug155。使用私有原始源码压缩包和全新的目标路径。依赖缓存完整时可在构建命令后加 -Offline。

```powershell
.\Build-Board155.ps1 -Archive 'D:\Input\SR71Radar-1.5.1-源码.zip' -Destination 'D:\Build\Radar155'
$project = 'D:\Build\Radar155\SR71Radar'
$scratch = 'D:\Build\Ui155'
.\Prepare-Tests155.ps1 -Project $project -Scratch $scratch -PhoneApp 'D:\Mobile\ElectronicFence\Mobile\RadarView\app'
& "$project\gradlew.bat" -p $scratch :app:testDebugUnitTest
```

正式工程的调试签名 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。覆盖升级需同签名。测试副本使用 [围栏雷达 1.2.0 的接收代码](https://github.com/zhenkun-xianren/-/tree/8fba7f2954d61456f72e814a0f9b4d3b3230419b/ElectronicFence/Mobile/RadarView/app)，禁用现场启动和视频连接，仅通过本机回环测试。不要在设备安装测试副本。

## 验证范围

43 项软件测试覆盖四种界面尺寸、手机登录与四路数据、错误连接码、断流恢复、共享时切到系统设置再返回、设置入口缺失或权限受限的处理，以及原有距离和输出判断。设置跳转通过模拟系统调用验证，并未在实板上测试厂商设置页面、ADB 配对或安装。没有现场手机热点、雷达、PLC 和制动执行测试。未修改手机应用、电脑助手、雷达接收与联动、摄像头、PLC 或继电器逻辑。
