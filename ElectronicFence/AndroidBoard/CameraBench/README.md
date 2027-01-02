# 后摄识别试验 0.1.0

独立安卓板试验应用 `com.sr71.camerabench`。使用本地录像或手工指定的 RTSP 视频源，检测画面内的人，并显示 5 米范围状态。没有雷达、CAN、串口、继电器、报警、制动、默认桌面或开机启动功能。测试结果不能作为车辆安全依据。3 米范围暂不作判定。

## 在安卓板上使用

1. 安装测试 APK，在应用列表打开“后摄识别试验”。选择本机 16∶9 横屏录像，或点击“连接后摄”输入可信内网摄像头的 RTSP 地址。手动测试时使用 RTP over TCP。应用不保存地址，不主动上传视频，也不需要 Android 摄像头权限。
2. 视频加载后默认仅显示人员框。进入“机位标定”并选择本机标定文件。如果使用专门附带了临时标定的本机包，也可选择随包标定。仅在确认镜头、安装角度、分辨率、画面裁切、地面条件均符合标定后启用。更换视频会取消标定。镜头位置或角度变化时需要新的标定。
3. 5 米状态汇总全部人员。明确估计进入范围优先，脚部出画等情况保留疑似提示。投影、局部轮廓、过曝和重复框单独复核，待确认及未检出均不能证明无人。距离余量 0.10 米。侧向修正前后跨过边界且在外侧 0.4 米内时显示疑似。上述数值为回放参数。
4. “停止测试”释放播放器并清除结果，“退出”关闭应用。按系统键切至其他应用时停止，打开本应用的系统文件选择器时暂停。

识别任务按 200 毫秒间隔检查新画面，单工作线程，只处理最新帧。检测框叠在对应采样帧上，避免画框错位。识别帧率是当前测试窗口内处理的平均帧数，耗时为最近一次采样到结果返回的毫秒数，未包括摄像头编码、网络和显示延时。进程 CPU 以单个逻辑核心为 100%，多线程可能超过 100%。运行速度需在目标板上实测。

## 编译

使用 JDK 17、Gradle 8.9、Android SDK 34、AGP 8.7.2。Windows 请设置 JAVA_HOME、ANDROID_HOME，并把 Gradle 加入 PATH。建议使用英文工程路径。默认打包 arm64-v8a 和 armeabi-v7a，最低 Android 8.0。模拟器版可增加 `-IncludeEmulator`。这是调试签名的内部测试包。

模型来自有使用授权的本机 SR71Radar 原工程 `app/src/main/assets/yolov8n_416.onnx`。YOLOv8n、416×416、COCO 80 类，输出原始 1×84×N。文件 SHA-256 为 `b14a370640205852aed8e7d0762b4a7983497cb1316248b3b87102f41ab6a9bb`。从原工程恢复匹配的模型到构建脚本指定路径。运行库由 Gradle 还原，ONNX Runtime Android 1.18.0、Media3 1.4.1。公开仓库不包含模型、现场标定、摄像头地址、签名文件、人员录像或 APK。

```powershell
.\Build-CameraBench.ps1 -Model D:\Local\yolov8n_416.onnx
```

可选参数 `-Calibration` 只用于在本机包加入指定的 `rear-range-v2` 临时标定。离线构建可使用 `-Offline -AndroidRuntime D:\Local\Runtime`，目录内需有 Robolectric 4.12.2 对应的 Android 14 instrumented JAR 和已缓存的构建依赖。输出为 `app/build/outputs/apk/debug/app-debug.apk`。导入标定时独立检查画幅和拟合，摄像头及安装版本需要人工核实。没有横移数据时明确标示纵向估算。

## 代码边界和复查

- `Detector` 和 `Yolo` 负责 CPU 推理、预处理和 NMS。`Review` 独立处理可疑框。`Profile` 和 `CalibrationFile` 负责拟合与导入。`Presence` 只输出画面状态。显示和视频接入在 `BenchActivity` 和 `Preview` 中。无执行设备接口。
- `gradle :app:testDebugUnitTest` 覆盖几何约束、多人、丢帧、裁切、弱框、疑似物体、界面状态与标定读取。界面用 Robolectric 的 Android 14 环境，原生推理替换为测试输入。界面测试不会连接摄像头。
- 历史对照使用 [电脑端回放源码](https://github.com/zhenkun-xianren/-/tree/efd1a6ca27e5585c63c116bc8f1df6879d162226/ElectronicFence/Desktop/CameraRangeReplay) 放入本机回放目录的 src 子目录。同一层需有原片清单 field.json、原片、samples.json、person-review.json 和 calibration.json。使用 Python 3.12、电脑端 requirements.txt、Node.js、JDK 17，执行下方命令。试验输出放在工作区之外或本机私有目录。

```text
python tests/compare.py REPLAY_DIRECTORY MODEL_FILE LOCAL_OUTPUT
```

对照脚本使用同一录像采样时刻，运行安卓应用的实际 Java 图像缩放、框筛选、复核与范围判断。神经网络前向推理由电脑端 ORT CPU 执行。该测试不覆盖板端原生库、解码器、TextureView 采样、RTSP 连通性或芯片性能。应用接收的实机画面还会受解码、裁切、帧率和模型运行库影响。
