# SR71 雷达配置助手

Windows 上位机，版本 1.1.0。每次只接一台独立供电的 SR71。按安装方向选择前、后、左、右，对应安卓 1.5.1 的编号 1、2、3、4。程序在 500 kbit/s 下读取状态，按需修改编号及 Object 输出模式，重新上电后核对保存结果。

操作员请看[使用说明](使用说明.txt)。原有 Windows 热点转发器与本程序分别构建。请勿在运行中的整车总线上写配置。配置验证无法代替探测和车辆安全验收。

## 运行环境检查

启动时先检查 .NET Framework。未检测到 4.8 或更高版本时，启动器会提示用户选择是否打开[微软官方下载页](https://dotnet.microsoft.com/zh-cn/download/dotnet-framework/net48)。主窗口顶部显示 .NET 版本、CAN 通信库加载结果和当前 USB-CAN 盒子的驱动状态。点击“重新检测”会重新检查这三项。

未接入支持的盒子时，驱动一栏暂时显示“接入盒子后检查”。驱动缺失时可先安装随包驱动。安装后按 Windows 重新枚举的结果更新，缺失、未配置、需重启和驱动异常分别提示。“环境已就绪”只说明电脑和盒子通过检查，雷达需要单独检测。

## 只用公开源码运行测试

在带 .NET Framework 4.8 的 Windows 10 或 11 电脑上打开 PowerShell，进入本目录后运行

```powershell
.\build.ps1 -Test
```

没有厂商包时，测试仍会编译配置逻辑、通信接口与界面，使用模拟报文检查 4 个方向、编号和输出模式的变化、断电复验以及故障处理。它会明确跳过两家厂商的本机库加载及驱动资源检查。界面预览和测试程序位于 `work/`，测试不会向实体雷达发指令。

## 构建给现场使用的单文件程序

公开仓库保留源码、图标、脚本、测试和依赖清单。构建机另需 [NSIS 3.11 便携版](https://sourceforge.net/projects/nsis/files/NSIS%203/3.11/nsis-3.11.zip/download)，现场不用安装。下载后解压，以下命令假设编译器在 D:\nsis-3.11 下。厂商驱动与 SDK 由使用方从获授权的资料包提供。以下两种方式任选一种。

1. 已有本项目 1.0.0 本地工程时，将原始 `src/vendor.zip` 复制到本目录的 `src/`，脚本会与 `src/vendor.sha256` 核对。不要使用发给现场的 EXE 压缩包。执行下面的命令时去掉 `-VendorDir D:\SR71-vendor`。
2. 从厂商资料恢复时，按 [16 个文件的相对路径和 SHA-256 清单](src/vendor.files.sha256) 准备一个单独的目录。清单中每行的第二列是文件存放位置。使用下面的命令指定该目录。

```powershell
.\build.ps1 -Test -VendorDir D:\SR71-vendor -MakeNsis D:\nsis-3.11\makensis.exe
.\build.ps1 -VendorDir D:\SR71-vendor -MakeNsis D:\nsis-3.11\makensis.exe
```

| 相对目录 | 1.0.0 使用的原始资料 |
| --- | --- |
| `zlg/usbcan.dll` | 项目中 RadarKit 的 `kerneldlls/usbcan.dll`，x86 通信库 |
| `zlg/32/` 和 `zlg/64/` | NSM_77 Tools V1.2.7-New 的 `Driver/WIN 10` 下相应系统位数的驱动，含原版目录签名 |
| `cx/ControlCAN.dll` | [珠海创芯完整资料包](https://www.zhcxgd.com/1.html)内二次开发库的 win32 版本 |
| `cx/driver/` | 同一资料包内硬件驱动程序的手动安装包，复制 `win7 win8 win10 win11 driver/inf` 内的文件及子目录 |

两种完整构建方式都只需交付本目录的 `SR71-RadarSetup.exe`，可改名为“SR71雷达配置助手.exe”。省略 `-MakeNsis` 时只编译 `work/SR71-Wizard.exe`，该文件不带启动前检查。缺失或校验不通过的厂商依赖会阻止正式构建。用新的厂商版本替换文件前，应重新检查接口、签名与兼容性。

## 验证范围

1.1.0 已通过本机模拟测试、两套通信库的加载检查和启动器测试。尚未用现场盒子和雷达做驱动安装、收发和断电保存验证。具体限制与台架检查步骤见[开发与测试](开发与测试.md)。
