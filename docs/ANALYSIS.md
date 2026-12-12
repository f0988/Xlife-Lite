# 原 App 分析记录

本文记录对 `Xlife_2.0.10.apks` 的静态分析结论，供 Xlife Lite 的协议实现和维护参考。所有结论来自对自有 APK 的互操作分析，不包含原厂源码、资源或 native 库。

> 分析用的解包目录、反编译源码和工具已从项目中清理，只保留本文件与 `PROTOCOL.md`。

## 1. 基本信息

| 项目 | 结论 |
| --- | --- |
| 安装包 | `Xlife_2.0.10.apks`（AAB split 包） |
| 包名 | `com.blackbees.xlife` |
| 应用名 | Xlife |
| 版本 | versionName `2.0.10` / versionCode `20000026` |
| SDK | minSdk 24 / targetSdk 36 |
| 厂商 | 黑蜂 / Bebird（`bebird.cn`） |
| 加固 | `com.pairip.application.Application`（Google Play PairIP） |
| ABI | 仅 arm64-v8a |
| 原生库 | `libBBCameraLibs.so`（约 182 KB）、`libconceal.so` |

### Split 组成

| 文件 | 内容 |
| --- | --- |
| `base.apk` | 主 dex、资源、Manifest，约 49.2 MB |
| `split_config.arm64_v8a.apk` | arm64 原生库 |
| `split_config.en.apk` | 英文资源 |
| `split_config.zh.apk` | 中文资源 |
| `split_config.xxxhdpi.apk` | 高分辨率图片资源 |

## 2. 权限与组件

Manifest 中申请了网络、Wi-Fi、相机、麦克风、电话状态、日志、通知和存储等权限。原 App 需要相机/麦克风权限，是因为它同时承担拍照、录像和设备配网；Xlife Lite 不访问手机摄像头和麦克风，因此没有沿用这些权限。

主要 Activity：

- 启动与首页：`SplashActivity`、`MainActivityXlife`
- 工作台与预览：`WorkActivityXlife`
- 相册与媒体：`ProductPhotosActivity`、`MakePhotoGroupActivity`、`BigGroupActivity`、`BigPictureActivity`、`BigVideosActivity`、`VideoPlayActivity`
- 设备连接：`ConnectProductActivity`、`ConnectInternetModeActivity`、`SelectWifiActivity`、`WifiConnectActivity`
- 设置与附加：`SetActivity`、`ServiceCallActivity`、`PrivacyPolicyActivity`、`PushActivity`、固件升级相关页面

原 App 集成了极光 JPush、Firebase、华为 HMS、OAID、Glide、EventBus、RxJava、OkHttp 等组件，说明它还承担账号、推送、云相册、统计和固件升级等联网功能。

## 3. 服务端

静态代码中出现的服务端地址：

| 用途 | 地址 |
| --- | --- |
| API | `http://119.3.168.181:9003/api/` |
| 图片 | `http://119.3.168.181:9000` |
| 隐私政策 | `http://bcc.bebird.cn/privacy/v3/xlife.html` |

Xlife Lite 不连接这些服务，也不实现账号、云同步、推送和 OTA。

## 4. 两套设备实现

原 App 根据发现回包里的 `userfulDevice` 字段选择不同的设备通道：

### 258 型：NativeLibs

`com.blackbee.libbb.NativeLibs` 通过 JNI 调用 `libBBCameraLibs.so`，提供：

- `libBBCreateCamera`
- `libBBStartPreview`
- `libBBGetFrameBuffer`
- `libBBCmdGetRemoteBattery`
- `libBBCmdSetCameraPwm`
- `libBBCmdSetToothCleanLed`
- `libBBCmdSendUpdateFirmware`
- `libBBCmdSetApParams`

该通道依赖原厂 arm64 动态库，Xlife Lite 不复刻。

### 260 型：BebirdTube / StreamSelfLiu

这套通道完全由 Java 实现，使用 UDP 与设备通信，是 Xlife Lite 的目标：

- 发现、命令：UDP `58090`
- MJPEG 视频：UDP `58080`
- 双通道角度：UDP `58098`
- 帧结构：4 字节头 + JPEG 分片
- 电量：4 字节大端，高 16 位状态、低 16 位百分比
- 角度：24 字节、12 个大端 short，取 index 9
- 亮度、效果、LED、镊子、马达、消毒、重启等命令见 `PROTOCOL.md`

## 5. 媒体与预览行为

- 预览为设备推送的 MJPEG 分片，按帧头序号拼成完整 JPEG 后解码。
- 原 App 的预览会按角度旋转，部分机型使用方形裁切；Xlife Lite 保留完整画幅。
- 拍照保存当前帧；录像原 App 使用 native 生成 AVI（MJPEG），Xlife Lite 改为 `MediaCodec` + `MediaMuxer` 生成 MP4。
- 原 App 的账号、云相册、推送、固件升级、Wi-Fi 配网等能力不属于本地取景核心，Lite 不实现。

## 6. Xlife Lite 的范围

已实现：

- 局域网设备发现（绑定 Wi-Fi 网卡广播 + 视频端口握手）与自动连接，手动地址仅作兜底
- 实时 MJPEG 预览、角度自动旋转/手动旋转/镜像
- 拍照、H.264 MP4 录像、方向元数据
- 补光亮度、图像效果、电量
- 本地相册、FileProvider 打开与删除
- 冻结、变焦/平移、九宫格、定时拍照、音量键快门、防误触锁定、常亮、低电量提醒
- 实验室：消毒、马达、镊子、LED、EBrush、重启、恢复默认、启动 AP（带确认）

不实现：

- 258 型 native 通道
- 账号、云相册、推送、统计
- 固件 OTA、AP 配网列表
- 原厂图片、字体、音效和 native 库
