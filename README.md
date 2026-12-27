# PhoneUse V2

用 Android Studio 打开包含 settings.gradle 和 gradlew.bat 的项目根目录。项目默认构建 V2。本机工作区保留 V1 和历史研究，独立源码包只包含 V2 工程和配套脚本。

## 构建

使用 Android Studio 自带 JDK 或兼容的 JDK 17–25，安装 SDK Platform 36、Build Tools 36.0.0 和 Platform-Tools。Gradle Wrapper 9.1.0、Android Gradle Plugin 9.0.1 和内置 Kotlin 已在工程内配置。第一次同步要能访问 Gradle、Google Maven 和 Maven Central。local.properties 只记录本机 SDK 路径，换电脑由 Android Studio 重新创建。

在 Gradle 工具窗口运行根项目的 build → emulatorZip，或在项目根目录执行

```powershell
.\gradlew.bat emulatorZip
```

macOS 或 Linux 可用 `sh gradlew emulatorZip`。将 `build/distributions/PhoneUse-V2-Emulator.zip` 传到目标电脑后解压。仅在本机部署可运行 `emulatorApks`，输出目录为 `build/phoneuse/`，包括主应用、本地便签、安装器和使用说明。单独生成 APK 可执行 `gradlew.bat :app:assembleDebug :pad:assembleDebug`。两个模块的 APK 分别位于各自的 `build/outputs/apk/debug/`。

## 部署

完整步骤见 [模拟器安装说明](tools/INSTALL.md)。先在 Device Manager 中启动目标模拟器，再打开 build/phoneuse/Install-PhoneUse.cmd 或指定具体设备

```powershell
adb devices
.\tools\Install-PhoneUse.ps1 -Serial emulator-5554
```

只安装时添加 `-InstallOnly`。Android Studio 的普通 Run 只运行当前选中的模块。自动化依赖 ADB 拉起 demo.Session，需运行安装器或使用 `-StartOnly`。请使用 Android 15 及以上、支持可信独立副屏的模拟器。无需指定原开发机的 AVD 名称。安装新设备时使用独立的本机凭据。

## 目录

| 模块 | 说明 |
| --- | --- |
| app | Agent 应用与会话清单，包名 dev.phoneuse.v2.agent。Gradle 的 main 源集直接使用 prototype-v2/src 与 prototype-v2/res，避免维护两份执行逻辑。 |
| pad | 本地便签，包名 dev.phoneuse.v2.pad。从桌面或 Agent 打开，数据保存在该应用本机数据库中。另保留原有会话测试入口。 |
| prototype-v2 | [V2 设计与原型入口](prototype-v2/README.md)，含 Kotlin 任务循环和离线测试。原手工构建使用同一份便签源码。 |
| prototype | 未修改的 V1，不参与 Gradle 构建。 |
| tools | Windows 安装入口及支持设备选择的 PowerShell 部署脚本。 |

## 签名与密钥

本机存在原开发证书 prototype-v2/build-local/debug.p12 时，Gradle 调试构建复用它，以便同签名覆盖。其他电脑首次构建会使用自己的 Android 调试证书。跨电脑升级同一台模拟器时必须保持签名一致。不要分发私钥、build-local、local.properties、凭据或日志。默认仅打包调试版本，未设置商店发布签名。

项目的专用开发脚本仍可从 Start-PhoneUse-V2.cmd 进入原开发机。其他模拟器请使用新安装器。
