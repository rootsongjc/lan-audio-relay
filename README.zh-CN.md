# LAN Audio Relay

[English](README.md)

LAN Audio Relay 是一款 Android 测试应用，可将所选来源中系统允许捕获的媒体播放声音传到同一家庭 Wi‑Fi 上兼容的 DLNA 音箱。应用使用 Android 播放捕获和 DLNA AVTransport。参考测试设备为小米 Civi 5 Pro 和 JBL Bar 300。应用与 Apple、JBL 无隶属或合作关系。

## 下载 v0.14

**[下载 Android APK](https://github.com/rootsongjc/lan-audio-relay/releases/download/v0.14/jbl-wifi-audio-consent-debug.apk)** · [GitHub 发布页](https://github.com/rootsongjc/lan-audio-relay/releases/tag/v0.14) · [SHA256SUMS 校验文件](https://github.com/rootsongjc/lan-audio-relay/releases/download/v0.14/SHA256SUMS)

v0.14 是供测试的预发行版，APK 使用调试测试签名。请参阅 [安装和校验说明](#安装测试-apk)。

本项目源码采用 [Apache License 2.0](LICENSE) 许可。依赖项、素材和商标说明见 [第三方声明](THIRD_PARTY_NOTICES.md)。

## 开发初衷

以前用 iPhone 时，我可以通过 AirPlay 将 Apple Music 顺畅地投到 JBL Bar 300，同时手机上的另一个应用还能出声。换成中国大陆版小米 Civi 5 Pro 后，我用中国大陆版 Bar 300 测试，Android 版 Apple Music 没有显示兼容的 Google Cast 目标。这个结果只适用于我测试的设备和地区组合，其他设备及地区的支持情况可能不同。

我想继续用 Wi‑Fi，免去蓝牙已被其他设备占用时的重新配对和切换；也想让音箱继续连接电视，关着电视就能播放，无需手动切换输入。这个原型将经过用户授权、系统允许捕获的播放音频通过 DLNA 投放，不提供 AirPlay、Cast 或其他应用的独占音频路由。

## 安装测试 APK

v0.14 的包名是 `local.jbl.wifiaudio`，版本代码为 15，支持 Android 10 及以上，目标版本为 Android 15。已通过真机验证的 APK 通过 GitHub 发布附件提供。

安装前校验 `jbl-wifi-audio-consent-debug.apk`：

```sh
shasum -a 256 jbl-wifi-audio-consent-debug.apk
```

预期 SHA-256 为 `1d5c449b52d70b9ed8a9680206cc424c42e98fa42c5a8bdd0f16e255ca794ef5`。

在自己的设备上打开 APK，按需确认 Android 侧载提示。也可在已授权 ADB 的设备上执行：

```sh
adb install -r jbl-wifi-audio-consent-debug.apk
```

APK 是可调试版本，使用原型的调试测试签名。原位更新需要相同包名、相同签名身份和系统允许的版本代码。用其他密钥签名的构建无法原位更新。测试前请保留可信的旧版 APK。

## 使用方法

1. 将手机和音箱连接到同一私有 IPv4 Wi‑Fi，选择发现的 DLNA 音箱。访客网络、无线客户端隔离以及某些 VPN 配置可能妨碍发现或播放。
2. 选择来源应用，开始投放并完成 Android 的音频和投影授权，然后在所选应用内播放媒体。每个新的捕获会话都需要系统重新确认。使用 **停止投放** 结束。
3. Android 14 及以上可选 **整屏授权**，默认关闭。开启后向系统请求默认显示屏的整屏权限，范围比单应用授权更广。系统仍需确认，部分设备仍可能显示应用选择器。应用不会创建虚拟显示屏，也不会读取、录制或发送任何画面。两种授权方式都按所选 UID 过滤音频。
4. Apple Music 兼容设置仅在来源确认为 Apple Music 时生效，此版本默认对该来源开启。Android 按 UID 匹配，同 UID 其他应用符合条件的音频也可能被捕获。关闭兼容设置即恢复严格模式，若 Apple Music 声明共享 UID，严格模式可能拒绝开始。系统的屏幕选择器不决定音频过滤范围。
5. 音箱公布兼容的 DLNA RenderingControl 时，**JBL 音量**滑杆按设备报告的范围显示，松手后才发送调整。刷新可读取音箱报告的音量。参考 Bar 300 已验证可以调整音箱设备音量。设备接受写入或返回读数并不能证明听感确实改变。
6. 在支持分应用音量的 HyperOS 上，如果同时听到手机和音箱的 Apple Music，可手动将 **Apple Music 的分应用媒体音量** 调到最低非零档。参考设备上，Apple Music 调到最低非零档时，JBL 仍播放该音乐，手机视频也能听见。把该分应用滑杆推到零会使 JBL 收到的投放音频静音，这不能说明音箱本身的音量设置被改动。应用不会自动调整手机音量。其他手机的表现可能不同，Android 音频焦点也可能中断同时播放。

## 隐私和限制

- 应用只捕获 Android 允许、来自当前用户所选 UID 的播放音频。没有全量音频模式、麦克风捕获、云服务、分析统计或广泛应用清单查询。受保护或退出捕获的音频可能静音。Apple Music 捕获取决于设备、应用、内容和系统策略。
- 音频通过本地 HTTP 直送所选音箱。局域网传输未经加密，请只在可信家庭网络使用。短诊断录音保存在应用内存中，设备与来源偏好留在手机上。
- 原型在电视关闭时用 Bar 300 测过。其他音箱、传输方式和自动切换输入取决于设备。优化缓冲后，参考环境此前观察到约 1–2 秒的稳态偏移，首次出声可能更久，均不代表延迟或同步保证。
- Android 与音箱版本可能影响发现、捕获、输出和音量。本应用是测试版本，没有声称提供厂商官方集成。

## 回退

关闭 **整屏授权** 即可恢复普通授权。若要回到 0.13，先手动记下需要保留的设置，再卸载 v0.14，并单独取得、安装可信的 0.13 APK。卸载会清除应用偏好和授权记录。本流程不包含普通原位降级。

## 构建和验证

固定工具版本、无签名构建方式和主机回归见 [BUILD.md](BUILD.md)。依赖及权利说明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

[Android 播放捕获](https://developer.android.com/media/platform/av-capture) · [Android 投影授权](https://developer.android.com/media/grow/media-projection#opt-out)
