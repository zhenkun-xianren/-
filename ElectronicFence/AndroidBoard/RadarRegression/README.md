# 雷达分类现场回放验收

标准构建在工程单测后调用候选版本的实际 Kotlin 类处理本机私有 CAN 记录。全部场景通过才执行 assembleDebug。打包后再次核验类文件摘要，并在验收目录记录本次 APK 的 SHA-256。保留构建脚本原有签名和版本检查。测试在电脑离线运行，不连接安卓板，不发送 CAN 数据。

## 使用方式

使用 PowerShell 7、JDK 17、工程匹配的 Gradle 及 Android SDK。设置 JAVA_HOME、GRADLE_HOME、ANDROID_HOME。验收库在本机工作目录的「数据/雷达识别回归库」。其他目录结构请传入 Library 参数或设置 SR71_REPLAY_ROOT。公开仓库不含现场数据、基准表、标注或验收记录。

```powershell
# 对已有的 debug 编译结果单独验证
./Test-FieldReplay.ps1 -Project $project -Library $privateLibrary

# 新版本完成源码准备后，使用此入口运行单测、回放及打包
./Build-VerifiedDebug.ps1 -Project $project -Library $privateLibrary -Offline

# 仅用合成数据检查比较逻辑
./Test-RegressionChecks.ps1
```

Project 为含 gradlew.bat 的安卓板工程目录。单独回放会使用 app/build/tmp/kotlin-classes/debug 中已编译的类，修改源码后先重新编译。可显式指定 Jdk 和 KotlinStdlib。完整构建脚本读取当前 JAVA_HOME 与 GRADLE_HOME。编译入口需要真实私有库。无库时可以做开发单测，不得标为现场验收通过。

1.5.8 的 Build-Board158.ps1 已接入 Build-VerifiedDebug.ps1。后续版本仍需调用它，签名和版本核验保留在各版本的构建脚本内。直接运行 Android Studio 或 Gradle 并不自动触发本检查，不能把这种产物当成已验收包。独立运行其他识别器时，必须接入该识别器本身并重放相同的输入。

## 输入与输出

私有清单 manifest.json 采用 schema 1，附 manifest.sha256。每个证据文件用相对路径 file 和 sha256 定位。清单记录 baseline、cases 与 references，cases 的每项含唯一 key、title、sensor、raw、expected、rows。固定物场景还包含 labels 和 labelCount。当前必测场景为单人走停、指定误报及两段无人背景。扩充新场景应保留现有样本和旧的清单，另存新基准并记录复核依据。

使用相邻 RadarTrack158 目录的 ReplayFusion.java 编译回放入口。按毫秒、测量序号和目标编号对齐，独立检查输入、原判和显示结果。输出保留每段的候选数据、差异、验收报告和 result.json。场景之间不共享轨迹。原记录中的其他方向不替代本次指定通道。回放不等同于界面刷新率、识别准确率或实车验收。

- PASS 代表已验证的现场约束满足，逐点对照无待复核变化。
- FAIL 包括现场物体标注不符、无人记录出现疑似人、原判或输入变化、缺失与新增样本。
- REVIEW 表示未独立标注的显示结果发生变化。需查看差异与现场证据，不能直接宣称它是错误或提升。确认变更后另存版本化基准，保留旧基准及复核记录，重新运行全部测试。
- ERROR 包括文件缺失、摘要不符、编译或读取失败。只有 PASS 可继续打包。

本目录只保存通用工具和合成测试。严禁提交私有清单、日志、生成的 CSV、验收报告、现场配置或 APK。
