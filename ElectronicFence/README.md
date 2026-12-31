# 电子围栏

`电子围栏` 从仓库的 `main` 分支建立，保留原有嵌入式工程。三个客户端分支源自同一基线，开发时请切换到对应分支。

| 目标平台 | Git 分支 | 源码目录 |
| --- | --- | --- |
| Windows 热点转发器 | 电子围栏-上位机 | [ElectronicFence/Desktop/](Desktop/) |
| SR71 雷达配置助手 | 电子围栏-上位机 | [ElectronicFence/Desktop/SR71RadarSetup/](Desktop/SR71RadarSetup/) |
| 手机 | 电子围栏-手机 | ElectronicFence/Mobile/ |
| 安卓工业板 | 电子围栏-安卓板 | ElectronicFence/AndroidBoard/ |

共用的接口定义和跨端说明放在本目录，避免将平台专用的驱动或部署参数带入其他分支。手机端和 Windows 转发器支持四种离线模拟场景，具体操作见对应分支的说明。

## 提交前检查

- 先执行 `git branch --show-current` 和 `git status --short`，只暂存本次改动的文件。
- 通过 `git diff --cached` 核对改动。相机凭据、设备地址、现场配置、签名密钥、录像和报警记录留在本机。
- 测试后提交并推送当前分支，保留测试结果与设备验证范围的说明。
