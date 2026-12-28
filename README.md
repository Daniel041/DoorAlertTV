<p align="center">
  <img src="docs/banner.png" alt="门口看护 · TV — 有人按门铃，电视左上角自动弹出实时画面" width="100%">
</p>

<h1 align="center">门口看护 · TV <small>（DoorAlert TV）</small></h1>

<p align="center">
  <a href="../../releases"><img src="https://img.shields.io/github/v/release/Daniel041/DoorAlertTV?display_name=tag&label=Release&color=ff6a3d" alt="Release"></a>
  <a href="../../releases"><img src="https://img.shields.io/github/downloads/Daniel041/DoorAlertTV/total?label=Downloads&color=2ea8e0" alt="Downloads"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-blue.svg" alt="License"></a>
  <img src="https://img.shields.io/badge/Platform-Android%20TV-3DDC84?logo=android&logoColor=white" alt="Android TV">
  <img src="https://img.shields.io/badge/Kotlin-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin">
  <a href="https://github.com/AlexxIT/go2rtc"><img src="https://img.shields.io/badge/stream-go2rtc%20v1.11.0-0E7C5B" alt="go2rtc"></a>
  <a href="../../pulls"><img src="https://img.shields.io/badge/PRs-welcome-brightgreen" alt="PRs welcome"></a>
</p>

<p align="center">
  <b>把小米猫眼门锁的“来访推送”搬到普通安卓电视上</b><br>
  门口有人按门铃或逗留时，电视左上角自动弹出小窗口播放门口 <b>实时画面</b>；<br>
  正在看电影、刷剧都不受影响，遥控器也不会被抢过去。<br>
  取流引擎内置在 App 里直接跑在电视上，<b>不需要电脑一直开机，也不需要 NAS 或桥接盒子</b>。
</p>

> **把小米猫眼门锁的“来访推送”搬到普通安卓电视上**——门口有人按门铃或逗留时，电视左上角自动弹出小窗口播放大门口的**实时画面**。看电影、刷剧、停在桌面都不受影响，遥控器也不会被抢过去。取流引擎内置在 App 里直接跑在电视上，**不需要电脑一直开机，也不需要 NAS 或桥接盒子**。

**[⬇️ 下载最新 APK](https://github.com/Daniel041/DoorAlertTV/releases/latest)** · [三步上手](#怎么安装怎么用三步上手) · [功能特点](#功能特点) · [已实测环境](#已实测环境)

<p align="center"><sub>目录：效果预览 · 为什么做这个 · 三步上手 · 功能特点 · 弹窗长啥样 · 直接安装 · 从源码编译 · 调试命令 · 使用须知 · 致谢</sub></p>

## 效果预览

门口有人按门铃或逗留，左上角自动弹出实时画面小窗（**演示图已做隐私打码**，详见下方「隐私说明」）：

![来访实时画面弹窗](docs/images/demo-popup.png)

设置页：告警事件类型可自选（有人、门铃、人脸、访客、包裹、逗留、区域入侵、报警等），弹窗停留、冷却、提示音都能调：

![设置页](docs/images/demo-settings.png)

带标注的功能示意（插画合成，非真实拍摄）：

<p align="center"><img src="docs/preview.png" alt="标注示意图" width="100%"></p>

<sub>▲ ① 左上角悬浮卡片不抢焦点 ② 先封面后实时，绿色「● 实时」表示已出流 ③ 首帧起倒计时 40s（可改） ④ 电视本机拉流，无需电脑/NAS</sub>

## 为什么做这个？

小米猫眼门锁的来访画面，只有小米电视能原生弹窗；家里是海信、TCL、创维等普通安卓电视的，只能掏手机看。DoorAlert TV 给普通安卓电视补上这个能力：装一次、扫码登录一次，之后门口来人自动上屏，日常完全不用打开它。

## 它是干什么用的？

- **门口来人自动上屏**：监听小米智能门锁 2 猫眼版等米家猫眼门锁的事件（按门铃、逗留、撬锁提醒等可自选）。一旦触发，电视左上角立刻弹出竖屏小窗，先显示门口照片，几秒后自动接上实时视频，右上角绿色「● 实时」亮起。
- **像小米电视原生推送一样无感**：小窗只停在角落，不会打断后台播放，也不会抢走遥控器焦点。你可以用遥控器点「放大」看清细节，点「关闭」立刻关掉；不点它也会倒计时结束自己消失（默认出画面后播 40 秒，可改成 15 秒或任意秒数）。
- **装一次自己就能跑**：支持开机自启和后台保活。装好以后日常完全不用打开它，也不用管电脑开没开机。

## 怎么安装、怎么用？（三步上手）

1. **装到电视**：从本仓库 [Releases](../../releases) 下载最新 `.apk`，用电脑执行 `adb connect <电视IP>:5555` 和 `adb install -r DoorAlertTV-*.apk`，**推荐直接运行仓库里的 `adb-deploy.bat` / `.sh`**：它会一次性装好 APK、触发自启组件解禁、开启无障碍弹窗通道并加后台白名单，之后断电重启也不用再管电脑。命令行手动安装的完整授权命令见下方「一、直接安装」。
2. **扫码登录**：在电视上打开一次 **「门口看护 · TV」**，点米家扫码登录，用手机上的「米家 App」扫一下二维码。登录后在设备列表里确认只勾了你的门锁，保存并开启监听服务。
3. **正常看电视即可**：第一次用建议点一下 App 里的「测试实时画面」看看效果。之后有人按门铃，小窗会自动出现；觉得 40 秒太长或太短，在设置页「弹窗停留(秒)」里改成 `15` 等数字再点「保存配置并立即生效」就行。

> 小提示：电池门锁为了省电会深度休眠，平时没动静时远程测试不一定能连上；**真实按门铃或触发逗留事件后的几分钟内**，门锁处于唤醒状态，实时画面最容易出来。

小米猫眼智能门锁 **访客实时画面自动弹窗** 安卓电视应用。实时取流引擎（go2rtc）**内置在 App 里并直接运行在电视上**。

## 功能特点

- **左上角悬浮卡片**：类小米来访推送样式，竖屏自适应门锁画面比例、无大黑边；支持遥控器「放大」「关闭」，弹窗时焦点仍留在原来的应用上。
- **本机实时流**：App 内嵌官方 go2rtc v1.11.0（ARM32）二进制，直接通过小米 P2P（CS2）通道拉取门锁 HEVC 实时视频，ExoPlayer（Media3）硬解播放。
- **秒弹不卡顿**：弹窗先用本地缓存封面立即弹出（不等云端图片下载），右上角显示「连接中」；首帧渲染后显示绿色「● 实时」徽标，并**从这一刻起开始倒计时**（默认 40 秒，可在设置中修改，范围 3–300 秒）。
- **失败兜底**：拉流失败或超时时自动回退到云端抓拍封面图（支持缩略图 302 跳转跟随与 RC4/AES 加密响应解密）。
- **开机自启与保活**：广播自启 + 前台服务 `START_STICKY` + 60 秒唤醒闹钟 + **持久化 JobScheduler 守护任务**；针对海信 VIDAA 的开机管控，还会**自我解禁被系统禁用的广播组件**，并用**无障碍覆盖窗口通道**绕过开机重置的悬浮窗权限（详见下方「开机自启与厂商限制」）。冷开机后无需电脑、无需手动打开应用。
- **事件类型可自选**：有人、画面变化、门铃、人脸、访客、包裹、逗留、区域入侵、报警等告警事件可在设置页勾选，只弹你关心的。
- **米家扫码登录**：手机米家 App 扫码即可登录，支持 `passToken` 静默续期；设备列表里可自选要监听的设备与事件类型（默认只选门锁）。

## 弹窗长啥样？

<table align="center">
<tr>
<td align="center" width="320">
<img src="docs/popup_card.png" alt="弹窗卡片示意" width="260"><br>
<sub>悬浮卡片特写（示意插画）</sub>
</td>
<td>
<b>① 事件标题 + 倒计时</b>：<code>逗留来访</code>、右上角 <code>38s</code>（实时画面出来才开始数）<br><br>
<b>② 竖幅实时画面</b>：自适应门锁 1088×1920 比例，无大黑边；绿色 <code>● 实时</code> 表示已接上视频流<br><br>
<b>③ 遥控器操作</b>：底部「放大」进入大图页、「关闭」立即收起；不操作则倒计时结束自动消失
</td>
</tr>
</table>


## 已实测环境

- 电视：海信 / VIDAA TV（Android 11，分辨率 1920×1080，CPU ABI `armeabi-v7a` 32 位 ARM）
- 门锁：小米智能门锁 2 猫眼版（model `xiaomi.lock.b04`），实时流 1088×1920 HEVC（fMP4 输出）
- 其他米家猫眼门锁 / 带猫眼摄像头未逐一实测，可在 App 设备列表中尝试勾选。

> 当前 `app/build.gradle.kts` 中 `abiFilters` 只打包了 `armeabi-v7a`（内置对应 `libgo2rtc.so`）。绝大多数 ARM64 电视兼容 32 位 ARM 应用；若你的电视不支持，请自行准备对应架构的 go2rtc 二进制并调整 `abiFilters`。

## 一、直接安装（推荐）

1. 在 [Releases](../../releases) 页面下载最新版 `DoorAlertTV-*.apk`。
2. 电视开启「开发者选项 → USB 调试 / ADB 调试」，电脑连接同一局域网后执行：

```bash
adb connect <电视IP>:5555
adb install -r DoorAlertTV-1.2.4-debug.apk
```

3. **运行一次部署脚本**（推荐，等价于下方全部授权命令）：

```bash
./adb-deploy.sh      # Windows 双击 adb-deploy.bat
```

脚本是幂等的，会完成：短暂打开主界面触发自启组件解禁、追加无障碍弹窗通道、后台白名单、悬浮窗授权与验证。若想手动执行，等价命令为：

```bash
PKG=com.dooralert.tv
COMP=com.dooralert.tv/com.dooralert.tv.OverlayAccessibilityService
adb shell am start -n $PKG/.MainActivity; sleep 3; adb shell input keyevent 4
cur=$(adb shell settings get secure enabled_accessibility_services | tr -d '\r')
[ "$cur" = "null" ] && cur=""
adb shell settings put secure enabled_accessibility_services "$cur:$COMP"
adb shell settings put secure accessibility_enabled 1
adb shell dumpsys deviceidle whitelist +$PKG
adb shell cmd appops set $PKG RUN_IN_BACKGROUND allow
adb shell cmd appops set $PKG RUN_ANY_IN_BACKGROUND allow
adb shell pm grant $PKG android.permission.SYSTEM_ALERT_WINDOW
adb shell cmd appops set $PKG SYSTEM_ALERT_WINDOW allow
```

> 注意：`SYSTEM_ALERT_WINDOW allow` 在 VIDAA 上**每次开机都会被重置**，只对当前会话有效；真正持久的是无障碍通道。切勿执行 `am force-stop`（会取消持久化守护任务与闹钟）。

### 首次使用

1. 打开应用 **「门口看护 · TV」**，确认模式为「米家」。
2. 点击米家扫码登录，用手机米家 App 扫码授权。
3. 刷新设备列表，勾选门锁（默认只勾选门锁设备）及要触发弹窗的事件类型。
4. 点击保存配置 / 开启监听服务，可用「测试实时画面」按钮验证弹窗与实时流。

## 二、从源码编译

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

生成的 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。仓库已自带 `app/src/main/jniLibs/armeabi-v7a/libgo2rtc.so`（官方 go2rtc v1.11.0 Linux ARM 可执行文件，重命名为 `lib*.so` 利用 Android `jniLibs` 机制自动解压到可执行目录运行）。

## 常用调试命令

```bash
# 远程触发一次实时画面测试弹窗（部分电视系统会拦截该静态广播，不出弹窗时请用 App 内「测试实时画面」按钮）
adb shell am broadcast -a com.dooralert.tv.TEST_ALERT -n com.dooralert.tv/.AdbTestReceiver --ez liveStream true

# 查看应用事件与弹窗日志
adb logcat -d -s DoorAlert

# 确认持久化自启守护任务已注册（应出现 PERSISTED 与 BootWatchdogJob）
adb shell dumpsys jobscheduler | grep -A 8 BootWatchdogJob

# 查看内置 go2rtc 引擎日志（debug 包可用 run-as）
adb shell run-as com.dooralert.tv tail -n 50 files/go2rtc.log
```

## 使用须知与限制

- **电池门锁深睡机制**：门锁为省电会深度休眠。按门铃、逗留等事件触发后，门锁会进入一段约 3 分钟的实时画面可拉取窗口（对应属性 `live-video-valid-time`），此时出实时流最稳定；长时间无任何门锁活动后远程主动测试，可能遇到唤醒超时或只能看到封面，属于硬件省电策略限制。
- 弹窗不会主动点亮已关闭的电视屏幕。
- 默认设置：轮询 5 秒、冷却 10 秒、实时画面出图后停留 40 秒（均可在主界面修改并立即生效）。

## 开机自启与厂商限制（重要）

在**海信 VIDAA（Android 11）** 上实测，系统对第三方应用有三层开机管控，普通做法（只监听 `BOOT_COMPLETED` + 闹钟）必然失效：

| 厂商行为 | 后果 |
| --- | --- |
| 开机把第三方静态广播接收器写进 `disabledComponents` | 开机广播收不到；`pm enable` 还会被 PMS 拒绝（`Shell cannot change component state`） |
| 开机把 `SYSTEM_ALERT_WINDOW` appops 重置为 `ignore` | 悬浮窗弹不出来，**即便在系统设置里手动开过，重启后照样被重置** |
| 开机清空 `AlarmManager` 闹钟 | 靠闹钟保活的链路全断 |

v1.2.4 起的多重自愈通道：

1. **自我解禁**：应用每次获得运行机会（打开主界面、覆盖安装、守护任务）都会用 `setComponentEnabledSetting` 把自己被禁用的 `BootReceiver` / `AdbTestReceiver` 重新启用 —— 厂商只拦 shell，拦不住应用改自己的组件。
2. **持久化 JobScheduler 守护任务**（`setPersisted(true)`，15 分钟自检）：开机由系统从 `jobs.xml` 恢复，直接启动 `BootWatchdogJob`，不经广播分发；执行时拉起监听服务、重注册闹钟并再次自我解禁。
3. **无障碍覆盖窗口通道**：部署脚本把 `OverlayAccessibilityService` 追加进 `enabled_accessibility_services`（secure setting，重启不丢）。系统允许已启用的无障碍服务添加 `TYPE_ACCESSIBILITY_OVERLAY` 窗口、**不检查 `SYSTEM_ALERT_WINDOW`**，因此厂商把悬浮窗权限重置成 `ignore` 后弹窗依然正常。该服务不读屏幕内容、不监听按键、不联网。
4. 前台服务 `START_STICKY` + 60 秒唤醒闹钟 + `RUN_IN_BACKGROUND` / `RUN_ANY_IN_BACKGROUND` 白名单。

**部署与使用注意：**

- **只需跑一次 `adb-deploy.bat` / `.sh`**：安装 APK → 短暂打开主界面（触发自我解禁）→ 追加无障碍服务 → 后台白名单与授权。之后断电冷开机也无需电脑、无需手动打开应用。
- 脚本是幂等的，追加时保留电视上已有的其他无障碍服务（不会覆盖用户桌面）。
- **不要用 `am force-stop` 或电视的「一键加速 / 清理内存」强杀本应用**：会取消持久化任务与全部闹钟。误杀后重新跑一次脚本即可恢复。
- 排查命令：`adb logcat -d -s DoorAlert`（正常开机应看到「收到自启/保活广播」「已解除厂商自启管控」「监听服务已启动」，弹窗成功会打印「无障碍通道」）；`adb shell dumpsys jobscheduler | grep -A 8 BootWatchdogJob` 确认 `PERSISTED`；`adb shell settings get secure enabled_accessibility_services` 确认无障碍通道；`adb shell cmd appops get com.dooralert.tv` 查看各项授权。

## 隐私说明

仓库里的两张真实演示截图均已做打码处理，公开可见的内容不含任何可识别的住户信息：

| 已打码项 | 处理方式 |
| --- | --- |
| 门口实时画面（楼道、门、来访人） | 卡片内画面像素化马赛克，仅保留弹窗 UI 用于演示 |
| 桌面天气、温度、农历（可推断所在城市与日期） | 整块马赛克覆盖 + 标注 |
| 桌面第三方应用图标与名称 | 桌面整体磨砂模糊 + 应用栏马赛克，字样不可辨认 |
| 右上角网速、缓存等系统状态 | 整块马赛克覆盖 + 标注 |
| 设置页「实时画面源地址(go2rtc)」 | 输入框整体马赛克（原本仅模糊，已加固） |

此外：源码中没有硬编码任何米家账号、token、`ssecurity`、门锁 DID 或家里真实局域网 IP（单元测试里的是假密钥与 `192.168.1.10` 示例地址）；米家登录凭据只保存在你自己电视的本地应用数据里，不会随 APK 或仓库分发。宣传头图、标注图与卡片特写均为 AI 生成 + 代码合成的示意插画，非真实拍摄。

## 致谢与开源许可

- 实时流与米家接入思路参考了开源项目 [MiHomeHub](https://github.com/Feiyudevs/MiHomeHub)。
- 内置实时流引擎使用 [go2rtc](https://github.com/AlexxIT/go2rtc) v1.11.0（MIT License），版权归 AlexxIT 及贡献者所有。
- 本项目以 [GPL-3.0](LICENSE) 许可证开源。非小米官方应用，米家云端非公开接口如发生变动可能导致功能失效，仅供学习交流使用。

---

<p align="center">
  觉得有用？给个 ⭐ <a href="../../stargazers">Star</a> 就是最好的支持，也欢迎提 <a href="../../issues">Issue</a> / <a href="../../pulls">PR</a>。<br>
  <sub>宣传头图、标注图与卡片特写由 AI 生成 + 代码合成，均为示意插画；演示截图已做隐私打码，不含任何可识别的真实住户画面（详见「隐私说明」）。</sub>
</p>
