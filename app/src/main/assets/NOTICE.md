DoorAlertTV
Copyright (C) 2026 DoorAlertTV contributors

本程序依据 GNU 通用公共许可证第 3 版（GPL-3.0-only）发布。

设计来源与致谢
--------------
本应用的「门口有人自动弹窗实时画面」功能设计参考自：

  Feiyudevs/MiHomeHub — https://github.com/Feiyudevs/MiHomeHub
  Copyright (C) 2026 Feiyu，以 GPL-3.0-only 发布
  参考提交：a73bd5937b8a4578ea0eda41739b5fb4fdfba292

具体借鉴的设计思路（非源码复制）：
- 摄像头云端事件轮询策略：默认 5 秒间隔、90 秒回看窗口、fileId 去重、
  16 类事件白名单与中文类型归一（CameraEventWatch.cs / CameraCloudClient.cs）；
- 米家扫码登录与 RC4-drop1024 + SHA1 请求签名流程
  （MijiaAuth.cs / MijiaCrypto.cs，其上游为 Do1e/mijia-api，GPL-3.0）；
- 告警直弹实时画面小窗、提示音、可配消失时间与默认参数
  （MainViewModel.CameraAlerts.cs / AppSettingsStore.cs）；
- go2rtc 的 `/api/stream.mp4?src=<did>` 取流与 3 次重试思路
  （CameraStreamOpener.cs / AlexxIT/go2rtc）。

本仓库未复制 MiHomeHub 的 C# 源码，也未打包其 go2rtc 补丁或二进制；
Android 端实现为独立 Kotlin 代码。若后续分发包含 GPL 移植代码的版本，
须依 GPL-3.0 第 6 节随附对应版本完整源代码。
