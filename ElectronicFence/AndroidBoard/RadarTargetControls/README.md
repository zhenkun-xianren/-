# SR71Radar 1.5.2 安卓板雷达分类开关

基于同分支的 [RadarExit151](../RadarExit151/) 退出按钮版，包名 `com.sr71.radar`，版本号 1.5.2，版本代码 12。主界面右侧双视频下方有「检测人」和「检测物」。界面重新创建时两项默认开启，关机前的开关状态不保存。

关闭某一类，雷达点、标签、目标列表、总数、最近距离和原始距离寄存器仍保留该类目标。四个方向各自使用自己的目标和分类。只有处于开启且在线状态的雷达会将所选类别送入硬件区域与手绘区域的入侵判断。原报警等级、摄像头 AI、PLC 输出映射、采集板、视频、退出和开机逻辑保持不变。正式应用仍能发出实际控制请求。

| 检测人 | 检测物 | 可以触发雷达报警和制动请求的目标 |
| --- | --- | --- |
| 开 | 开 | 原版全部目标 |
| 开 | 关 | 标成疑似人的目标 |
| 关 | 开 | 固定物、疑似车和其余未标成疑似人的移动目标 |
| 关 | 关 | 两类雷达目标均不参与，摄像头仍独立判断 |

系统使用原分类器的速度和轨迹规则，保留原有轨迹采样与聚类频率。其余目标周期也使用对应周期的速度和已有轨迹计算标签，避免直接套用上一周期同编号的标签。分类是推断结果，静止的人也可能被标为固定物。开关按标签生效。

## 构建安卓板 APK

准备 [1.5.1 原始源码及其构建依赖](../RadarExit151/README.md)，保持两个工程目录并列，设置 JAVA_HOME 和 ANDROID_HOME。原包内的配置、模型与第三方库从项目所有者提供的本地原包取得。用 PowerShell 7 从本目录运行以下命令，替换为本地路径。输出目录需使用新路径。

```powershell
$dest = 'D:\Build\Radar152'
.\Build-Board152.ps1 -Archive 'D:\Input\SR71Radar-1.5.1-源码.zip' -Destination $dest
$project = "$dest\SR71Radar"
```

脚本核对原包 SHA-256，生成含退出功能的工程，再加入分类开关，执行编译、单元测试与安装包验证。已具备本地 Gradle 缓存时可增加 `-Offline`。APK 位于 `SR71Radar/app/build/outputs/apk/debug/app-debug.apk`。本次沿用 1.5.1 退出按钮版的本地 debug 签名以便升级，其他环境需自行核对签名。请勿公开上传 APK、原包、签名文件、生成工程或设备配置。

## 离线测试与交互预览

对上述正式工程执行以下命令。测试副本使用新目录。

```powershell
$scratch = 'D:\Build\RadarControlsPreview'
.\Prepare-TargetUiTest.ps1 -Project $project -Scratch $scratch
& "$project\gradlew.bat" -p $scratch :app:testDebugUnitTest
if ($LASTEXITCODE) { throw 'Preview tests failed' }
.\Export-Preview.ps1 -Evidence "$scratch\evidence" -Output "$scratch\preview"
```

脚本仅在测试副本中跳过硬件初始化、停用视频输入。也兼容从退出按钮版生成预览。离线 Gradle 缓存和 Robolectric 运行库齐全时可在 Gradle 命令追加 `--offline "-PandroidRuntime=本地运行库目录"`。

本次 15 项单元测试与 4 项 Android 界面测试通过。覆盖四路模拟报文、跨雷达重复目标编号、切换显示、单路关闭、硬件和手绘区域、报警及制动请求、摄像头独立报警、视频全屏还原、密码退出。12 张分类状态图与确认版相符。未在实板安装，未测试现场接线或物理制动。

打开输出目录内的 `雷达分类开关.html` 可离线体验。生成的图和 HTML 含原界面上的本地信息，应留在本地。不要把测试副本打包上板。
