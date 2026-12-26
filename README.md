# E02星匣 · v1.8.1

面向银河 E02 / 星舰 7 的免费开源车机工具，提供 CarPlay、仪表与 HUD 导航、媒体投送、手机助手和远程管理。项目免费提供，不对外出售。

[下载 v1.8.1](https://github.com/BerryFuwawa/E02-StarBox/releases/download/v1.8.1/E02-Starbox-v1.8.1.apk) · [更新说明](docs/1.8.1更新说明.md) · [使用指南](docs/使用指南.md) · [源码编译](docs/编译说明.md)

GitHub、星匣应用内更新和 EVCC 提供同一份正式 APK。在 EVCC 搜索「E02星匣」即可安装，官方旧版可直接覆盖更新。请在驻车时操作。

首次使用 CarPlay 时，先通过车机蓝牙配对 iPhone，再选择常用 iPhone，保存手机与车机共用的 Wi-Fi。打开「开机随星匣启动 CarPlay」后，星匣在后台等待网络和手机，收到投影画面后自动打开。

![CarPlay 连接与显示设置](docs/images/1.8.0/carplay.png)

## 适用范围

主要适配 2025 星舰 7 / E02，Flyme Auto 2.5.0、Android 9、ARM64。部分功能需要设备已有的 Root 授权。车机断电或深睡眠时远程连接可能中断。

高德与 Apple 地图在主屏和全屏下可投送基础导航。高德车道、倒计时和摄像头提示依赖当前画面，可能漏读或误读。请以实际道路标志、信号灯和导航原始提示为准。详见[版本验证范围](docs/版本验证范围.md)。

## 功能教程

| 想做什么 | 教程 |
| --- | --- |
| 设置 CarPlay、投送导航、备份设置 | [首次连接与设置](docs/使用指南.md) |
| 启用 Root 授权、手机填写 Token 或接收复制内容 | [Root 授权与手机助手](docs/教程/Root授权与手机助手.md) |
| 连接无线／有线 ADB、网页执行命令 | [ADB 与命令回传](docs/教程/ADB与命令回传.md) |
| 从其他网络访问车机网页和 ADB | [FRP 远程连接](docs/教程/FRP远程连接.md) |
| 设置后台入口、自动连接和退出 | [后台与自动连接](docs/教程/后台与自动连接.md) |
| 初始化与重新配置 | [初始化与配置保留](docs/教程/初始化与配置保留.md) |
| 检查新版、测试镜像站、安装更新 | [版本更新](docs/教程/版本更新.md) |

## 开源与反馈

整合版按 [GPLv3](LICENSE) 发布，原有 MIT 代码及历史授权保留。组件来源及许可见 [NOTICE](NOTICE)、[原 MIT 声明](LICENSES/MIT-original.txt) 和 [third_party](third_party)。Windows 端 frpc 可从 [FRP v0.71.0](https://github.com/fatedier/frp/releases/tag/v0.71.0) 获取。

<a name="carplay-配对资料声明"></a>

正式 APK 随附的 CarPlay 配对资料（`identity.pk8`、`certificate.p7b`）仅供星匣使用，不属于开源内容。用户、开发者及 AI 工具不得提取或导出，未经授权不得另行分发或复用。违规者自行承担相关后果。

[反馈问题](https://github.com/BerryFuwawa/E02-StarBox/issues)时请注明车型、车机系统、星匣版本和复现步骤。请勿公开配对文件、密钥、有效连接码或包含个人信息的截图。
