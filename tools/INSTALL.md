# PhoneUse V2 模拟器安装包

适用于已启动、已解锁、允许 ADB 调试的 Android 15（API 35）及以上模拟器。建议先用与原开发机相同的 API 35 镜像。电脑需要 Android SDK Platform-Tools。安装包面向开发调试，不能当作生产发布包。

## 一键安装与启动

1. 解压整个目录，保留 agent.apk、pad.apk 和两个安装脚本的相对位置。
2. 在 Android Studio 的 Device Manager 里启动目标模拟器。检查 adb devices，目标应显示 device。
3. Windows 双击 Install-PhoneUse.cmd。如果连接了多台设备，输入目标的完整序列号。
4. 第一次启动时在终端安全提示中输入自己的 DeepSeek API 密钥。脚本通过标准输入传给应用，应用使用当前模拟器的 Android Keystore 加密保管。等待 PhoneUse V2 ready。
5. 每次模拟器重启或自动化会话退出后，重新运行同一个脚本即可。安装包哈希一致时跳过重装。

本工具会为应用开启通知、悬浮窗权限，并通过 ADB 启动 Instrumentation 会话。仅打开应用图标能显示控制台，无法单独建立自动化会话。系统必须允许可信副屏和独立焦点。执行任务可能向模型服务发送指令、页面文字或截图，并产生 API 费用，请审阅授权提示。开启「自动授权」后，已有能力的应用内审批和追加模型预算请求会自动通过。关闭开关将暂停正在运行的任务。

## PowerShell 参数

下面以 emulator-5554 为例，请替换为 adb devices 实际显示的序列号。

```powershell
.\Install-PhoneUse.ps1 -Serial emulator-5554 -CheckOnly
.\Install-PhoneUse.ps1 -Serial emulator-5554 -InstallOnly
.\Install-PhoneUse.ps1 -Serial emulator-5554 -StartOnly
```

- 不带模式参数时安装并启动。只安装无需密钥。使用 -Configure 可在会话已退出后重新配置密钥。
- 脚本可从 PATH、ANDROID_HOME 或 ANDROID_SDK_ROOT 查找 adb。也可用 -Adb 指定 adb.exe 完整路径。
- 若 PowerShell 执行策略限制本地脚本，可用同目录的 .cmd 入口传递相同参数。跨平台环境可使用 PowerShell 7 和 -Adb 指定本机 adb 可执行文件。
- 签名不同不能覆盖旧包。请用原签名重新打包或使用干净的模拟器。脚本不会自动卸载或清除数据。已有运行会话或待恢复任务时不会强制覆盖。
- 遇到启动问题可运行 adb -s emulator-5554 logcat -s PhoneUse AndroidRuntime 检查会话。设备上需要另行安装和登录希望操作的应用。安装包不携带原模拟器账号或模型配置。
