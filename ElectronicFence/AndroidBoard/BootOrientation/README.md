# 开机方向

适用于需要在安卓启动后恢复固定显示方向的控制板。独立安装，包名为 com.sr71.bootorientation，最低 Android 8.0。它不修改 SR71Radar 安装包，也不替换系统桌面。

## 使用

1. 在允许暂停监测的维护时段安装应用并打开「开机方向」。先确认设备和应用来源。首次打开默认不启用自动调整。
2. 点「允许修改系统设置」，在系统页面允许此应用修改设置后返回。应用只写入 USER_ROTATION 和 ACCELEROMETER_ROTATION，用来指定方向并关闭自动旋转。
3. 选择 0°、90°、180° 或 270°，点「保存并应用」。这是相对安卓自然方向的绝对角度。检查画面、触摸位置和业务应用状态。调整方向可能导致前台应用重建。
4. 点「返回」。安排一次受控开机，在电脑不发送任何旋转指令的情况下确认方向。再次打开工具可查看最近一次开机检查结果。
5. 需要取消时点「停止开机调整」。该操作保留当前角度。可以在安卓设置中另行恢复自动旋转、撤销权限或卸载工具。重新选择开机角度需再次在本工具保存。

## 运行方式与限制

- 选项只存放在安卓设备的本地存储中。不申请网络、相机、串口、无障碍或设备管理权限，无常驻服务。
- 独立接收安卓的 LOCKED_BOOT_COMPLETED 和 BOOT_COMPLETED 通知。两次均会核对设置值，已经正确时不重复写入。使用设备保护存储，便于在解锁前读取配置。参阅 [Android 直接启动说明](https://developer.android.com/privacy-and-security/direct-boot)。
- 仅校验系统设置值，屏幕的最终显示仍取决于板端系统和前台应用的方向策略。工具不修改引导程序或开机动画，开机通知到达前可能短暂显示原始方向。若系统限制应用自启动、强制停止本工具、重置权限或在通知后覆盖方向，需现场核验并排查。
- 开机后用上位机临时调整方向不会覆盖本工具保存的角度。不要同时启用其他开机旋转工具。页面显示的当前角度来自主显示屏。无效的角度或缺少授权时不会写入。权限说明参阅 [Android Settings.System](https://developer.android.com/reference/android/provider/Settings.System#canWrite(android.content.Context))。

## 构建与验证

使用 Windows PowerShell、JDK 17、Android SDK Platform 34 和 Build Tools 34.0.0。配置 JAVA_HOME 和 ANDROID_SDK_ROOT。为本工具单独保管签名密钥，升级时使用同一密钥。仓库不包含 APK、签名材料或现场参数。

通过受保护的本地环境提供 ORIENTATION_KEY_PASS 变量。首次构建可使用 JDK keytool 创建别名 orientation 的 PKCS12 密钥库，放到源码目录外。密钥和库使用相同的密码。以下示例使用本机已有的目录。

~~~powershell
& "$env:JAVA_HOME\bin\keytool.exe" -genkeypair -keyalg RSA -keysize 3072 -validity 10000 -alias orientation -storetype PKCS12 -keystore 'D:\keys\orientation.p12' -storepass:env ORIENTATION_KEY_PASS -dname 'CN=Boot Orientation'
.\build.ps1 -KeyStore 'D:\keys\orientation.p12'
~~~

脚本先运行本地策略测试，再编译、签名并校验 APK。测试覆盖四个方向、自动旋转、重复开机通知、未启用、权限缺失、读写失败和部分失败后的恢复。产物在 out 目录中。编译测试不会连接设备。

实机验证时比对开机计数、SR71Orientation 日志、应用窗口和实际方向。确认应用处于正常运行状态并检查触摸位置。部署前请在目标板上分别验证正常重启和断电启动。
