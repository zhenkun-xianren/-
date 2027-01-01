# SR71Radar 1.5.8 · 静车雷达显示分类测试版

在 1.5.7 基础上调整安卓板主画面、人员识别优化页和手机直连标签。配套手机应用仍为围栏雷达 1.2.2。手机显示「板端同步」时使用这些分类，独立解析原始报文的客户端仍按旧规则判断。

## 范围

仅用于叉车静止时的观察。无车速输入，未启用自车运动补偿。保留原始测量验收、原始分类、检测开关、距离判断、报警、制动、PLC、继电器、摄像头及所有硬件通信。关闭优化时显示原判。

原判决定「检测人」「检测物」的联动候选。优化标签无法证明目标身份。原判认为是人的慢车，即使屏幕显示疑似车，仅开启检测物也可能漏选。不要按优化标签判断车辆是否会制动。该 APK 包含原工程的真实硬件功能，离线测试在独立副本内进行。

## 判定方法

- 沿用协议解析器的 RCS 字段。用同一目标的反射变化辅助判断，不对绝对值设置人车分界。每路独立，短历史最多 1.4 秒、64 个样本。没有目标时不补点。
- 对零速度、静止标志但坐标变化的轨迹，联合检查位移方向、反射波动和同路近邻。移动达到约 0.3 米时，反射稳定的短横移、或近邻反射相似且位置重叠的短漂移，暂不作为新的行人证据。直接运动证据、持续位移及正常的纵向走停仍可建立轨迹。
- 继续用同路 0.5 米内的双向唯一匹配。已形成的连续停留保留到断轨。单纯重现不再刷新下一次匹配的 8 秒期限。只有位置与反射同步出现多帧变化时，已匹配的停留目标才可获得额外匹配窗口，连续最多两次。短暂缺点时只为同编号、相距不超过 0.3 米且间隔不超过 350 毫秒的唯一匹配保留这部分证据。新的明确运动可独立确认轨迹。
- 慢速目标需至少三个反射点、四帧以上、时间跨度至少 240 毫秒。检查各点位移是否符合速度、反射是否稳定，以及相对位置和速度是否一致。对垂直于运动方向的点间跨度至少 1.35 米、中心两侧均有近邻的点群，显示疑似车。单点、反射不稳或数据不足时仍可能判成人。并行行人也可能被误判为车。
- 手机保持原协议。疑似车和固定物分别发送标签 2 和 0，不使用人员的暂留、运动和重现标志。一次判断只改变显示标签，不删除目标、不改变速度和距离。

## 重建与离线验证

沿用同级历史补丁、原版 1.5.1 私有压缩包和 1.5.7 的工具链。使用 PowerShell 7、JDK 17 和 Android SDK 34。构建目录与测试目录都使用新路径。

```powershell
./Build-Board158.ps1 -Archive $archive -Destination $newDir -Offline
$project = Join-Path $newDir 'SR71Radar'
./Prepare-Tests158.ps1 -Project $project -Scratch $scratch -PhoneApp $phone120App -Phone121 $phone121App -Phone122 $phone122App
& "$project/gradlew.bat" -p $scratch --offline "-PandroidRuntime=$runtime" :app:testDebugUnitTest
```

手机路径分别使用手机分支 RadarView/app 的 1.2.0、1.2.1、1.2.2。runtime 指向已有的 Robolectric API 34 运行库目录。本次重建通过 54 项工程测试，隔离测试副本共通过 79 项，含前述工程测试。新增合成场景覆盖近邻分裂、行人贴近固定物、反射变化、短缺点、重现期限、多点慢车、手机标签与原判联动隔离。未做现场车辆或制动实测。

ReplayFusion.java 在本机读取 candump -L 记录，输出含 RCS、原判及各类显示标签的 CSV。参数 4 表示右雷达，std 指向 Kotlin 标准库 JAR。记录、标注与输出均留在仓库外。

```powershell
$classes = "$project/app/build/tmp/kotlin-classes/debug"
javac -encoding UTF-8 -cp "$classes;$std" -d $scratch ReplayFusion.java
java -Dfile.encoding=UTF-8 -cp "$scratch;$classes;$std" ReplayFusion $localLog 4
```

**现场回放验收入口**　Build-Board158.ps1 在单测与打包之间调用 [RadarRegression](../RadarRegression/README.md)。请设置 SR71_REPLAY_ROOT 或传入 -Library 指向本机私有数据目录。后续算法应继续接入同一检查，保留逐版结果。
