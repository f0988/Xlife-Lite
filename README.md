# Xlife Lite

对 **Xlife 2.0.10**（`com.blackbees.xlife`，黑蜂/Bebird 可视采耳仪配套 App）的第三方本地替代客户端。

原 App 依赖账号、云相册、推送、固件 OTA 和厂商私有 native 库；本项目只保留最核心的“看画面、拍照、录像、补光、看电量”，通过设备自带的 UDP 协议直连，不经过任何服务器。

> 当前仓库是完整 Android 工程源码，**未执行 Gradle 编译，也没有生成 APK**。

---

## 1. 原 APK 分析结论

| 项目 | 结论 |
| --- | --- |
| 文件 | `Xlife_2.0.10.apks`（AAB split 包） |
| 包名 | `com.blackbees.xlife` |
| 版本 | versionName 2.0.10 / versionCode 20000026 |
| SDK | minSdk 24 / targetSdk 36 |
| 厂商 | 黑蜂 / Bebird（`bebird.cn`） |
| 加固 | `com.pairip.application.Application`（Google Play PairIP） |
| 原生库 | 仅 arm64：`libBBCameraLibs.so`、`libconceal.so` |
| 服务端 | `119.3.168.181:9003`、图片 `:9000`、隐私政策 `bcc.bebird.cn` |
| 主要组件 | 开屏、工作台、相册、大图/视频、设备连接、Wi-Fi 选择、设置、固件升级、推送 |

原 App 的设备层有两套实现：

- `userfulDevice == 258`：走 `NativeLibs` + `libBBCameraLibs.so`，本项目不复刻；
- `userfulDevice == 260`：走纯 Java 的 `BebirdTube` / `StreamSelfLiu`，协议已可完整用 Kotlin 重写，**Xlife Lite 针对这一类设备**。

原 App 的相机预览、拍照、录像、电量、亮度、角度等能力都来自设备局域网 UDP 服务，不依赖云端；因此可以做一个完全本地的轻量客户端。

---

## 2. 已实现功能

- **设备发现**：读取当前 Wi-Fi 的本机地址/网关，把 UDP socket 绑定到 Wi-Fi 网卡后，向网关、定向广播和 `255.255.255.255` 的 `58090` 发送 `66 39 01 01`，解析设备回包中的 JSON 与源地址。绑定网卡可以避免手机开着移动数据时广播走错网络。
- **自动连接**：连上设备热点后打开 App 即自动搜索并进入实时画面，不再需要输入 IP。设备不回应发现广播时，会直接向网关和 `192.168.4.1` 的 `58080` 发送 `20 36` 做视频握手兜底。
- **高级手动连接**：自动识别失败时，才需要在“高级 → 手动指定设备地址”里输入 IPv4 地址（默认提示 `192.168.4.1`）。
- **实时画面**：接收 UDP `58080` 的分片 MJPEG，按帧头重组并解码。
- **角度显示与旋转**：优先使用 UDP `58098` 的双通道角度传感器；1.5 秒无数据时回退到视频帧头角度；支持手动 90° 旋转、水平镜像、自动旋转开关。
- **拍照**：把当前帧按当前旋转角度写入 JPEG，保存到应用专属 `Pictures/Xlife`。
- **录像**：把预览帧通过 `MediaCodec` 编码为 H.264，再用 `MediaMuxer` 封装成 MP4，保存到 `Movies/Xlife`。
- **补光**：0–100 亮度滑杆，使用 `66 3C` 命令，并在设置后补发 `66 3C FF`。
- **图像效果**：原图/暖色/冷色/黑白四个入口，使用 `66 3B` 命令（效果编号由固件解释）。
- **电量**：解析 4 字节大端回包，区分充电状态。
- **本地相册**：网格浏览照片/视频，调用系统查看器/播放器打开，支持删除。
- **纯本地**：没有账号、云同步、推送、OTA、Wi-Fi 配网；不申请存储权限。

### 特色功能

- **画面冻结**：一键定格当前帧，方便仔细观察耳道、对比位置；冻结时角度也一起锁定，拍照保存的就是冻结画面。录像中不可冻结，避免误操作。
- **双指变焦 / 拖动**：在预览上双指缩放（1x–4x），双指拖动平移；底部 `1x/2x/3x` 快捷按钮可循环切换，双击场景无需进入设置。
- **九宫格 + 中心十字**：辅助构图与定位，观察细小目标时更容易保持居中。
- **定时拍照**：`定时` 按钮在 3 秒 / 5 秒 / 关闭之间循环，画面中央显示倒计时；倒计时期间再点拍照可取消。
- **音量键快门**：拍照页按音量加/减键即可拍照，手不用离开采耳勺；音量键不会改变系统音量。
- **防误触锁定**：右上角锁定按钮开启全屏遮罩，点击任意位置解锁；锁定期间返回键只解锁、不退出页面。
- **屏幕常亮**：进入预览自动保持亮屏，采耳过程中不会因超时黑屏。
- **低电量提醒**：设备电量 ≤20% 且未充电时弹出一次提示，避免中途断电。
- **触感反馈**：拍照时触发长按级震动反馈（设备支持时）。
- **录像方向跟随预览**：MP4 写入旋转方向元数据，竖屏录制的视频不会被播放器横着打开。

### 实验室 / 隐藏命令

连接设备后，实时预览底部工具条的 **实验室** 入口会启用。这里接入了原 App 没有公开暴露、但协议层存在的维护命令，全部直接发往设备的 UDP 58090：

| 功能 | 命令 | 说明 |
| --- | --- | --- |
| 消毒开关 | `66 55 01` / `66 55 00` | 仅带消毒模块的型号有效 |
| 马达速度 | `66 45 <0..100>` | 带震动马达的型号可调 |
| 镊子触发 / 查询 | `66 40 <v>` / `66 40 FE` | 查询会等待设备回包 |
| LED 测试 | `66 3F <b1> <b2>` | 固件未公开两个参数的语义，提供 4 组预设逐项尝试 |
| EBrush 数据 | `66 46 <JSON>` | 发送 JSON，最多收集 16 个回包并显示 |
| 可靠性测试 | `66 41 <v>` | 固定发送 `1`，具体行为由固件决定 |
| 重启设备 | `66 3E` | 会立即断开连接，需重新连 Wi-Fi |
| 恢复默认 | `66 42` | 可能清除设备端配置 |
| 启动设备 AP | `66 3D` | 会尝试开启设备热点，当前连接可能中断 |

> ⚠️ 隐藏命令的编号和语义来自对原 APK 的静态分析，只有部分型号/固件支持。重启、恢复默认、启动 AP 都有二次确认；请在自己确认型号的设备上使用。发送未知参数可能导致设备暂时无响应，断电重开通常即可恢复。

---

## 3. 技术栈

- Kotlin 2.4.20 + Jetpack Compose 1.13.0
- [COUI-Kit](https://github.com/ItosEO/COUI-Kit) `io.github.itoseo:coui:17.0.0`（ColorOS 17 风格）
  - 页面骨架、分组卡片、列表行、按钮、开关、滑杆、输入框、底部面板与弹窗全部使用 COUI 组件，不再自绘控件
  - `AppIcon` 只是把 `ImageVector` 交给 COUI 主题着色，用于 COUI 17.0.0 尚未内置的核心图标
- AGP 9.4.1 / Gradle 9.6.0 / Java 17
- compileSdk 37.1、minSdk 31、targetSdk 35
- 无第三方网络库、无原厂 native 库

COUI-Kit 要求 `compileSdk 37.1` 且运行门槛为 Android 12（API 31），因此本项目最低支持 Android 12。

---

## 4. 目录结构

```text
项目根目录/
├─ app/
│  ├─ build.gradle.kts
│  └─ src/main/
│     ├─ AndroidManifest.xml
│     ├─ java/com/xlifelite/
│     │  ├─ MainActivity.kt          # 自动发现与连接、Wi-Fi 设置、相册入口、高级手动地址
│     │  ├─ StreamActivity.kt        # 实时预览、拍照、录像、补光、角度、控制面板、实验室
│     │  ├─ GalleryActivity.kt       # 本地照片/视频网格
│     │  ├─ core/
│     │  │  ├─ BebirdDevice.kt
│     │  │  ├─ Discovery.kt          # Wi-Fi 链路识别、UDP 广播发现、视频端口握手兜底
│     │  │  ├─ BebirdProtocol.kt     # 命令、电量、角度、视频 socket（绑定 Wi-Fi 网卡）
│     │  │  ├─ MjpegAssembler.kt     # 4 字节头 + JPEG 分片重组
│     │  │  ├─ StreamController.kt   # 收流、解码、状态、拍照/录像编排
│     │  │  ├─ Mp4Recorder.kt        # MediaCodec + MediaMuxer
│     │  │  └─ MediaRepository.kt    # 本地文件、FileProvider
│     │  └─ ui/
│     │     ├─ AppIcon.kt            # ImageVector → COUI 主题着色
│     │     ├─ CameraPreview.kt      # Canvas 旋转/镜像/等比缩放
│     │     └─ LoadingRing.kt
│     └─ res/                        # 主题、图标、FileProvider 路径
├─ docs/
│  ├─ PROTOCOL.md                     # 协议细节与命令表
│  └─ ANALYSIS.md                     # 原 APK 分析记录
├─ build.gradle.kts
├─ settings.gradle.kts
└─ gradle/wrapper/gradle-wrapper.properties
```

---

## 5. 构建方式

环境要求：

1. JDK 17；
2. Android SDK Platform **37.1**（含 build-tools）；
3. Gradle **9.6.0**；
4. Android Studio 支持 AGP 9.4.1 的版本。

命令行构建（本仓库尚未执行）：

```bash
gradle assembleDebug
```

或直接用 Android Studio 打开项目根目录 `C:\code\233`，同步 Gradle 后运行。

> 仓库里只提供了 `gradle-wrapper.properties`，没有提交 `gradlew` / `gradle-wrapper.jar` / `local.properties`。首次构建可由 Android Studio 生成 wrapper，或使用本机已安装的 Gradle 9.6.0。

### GitHub Actions

`.github/workflows/android-ci.yml` 会在推送、Pull Request 或手动触发时自动：

1. 安装 JDK 17 与 Gradle 9.6.0（启用 Gradle User Home 缓存，PR 只读、分支可写）；
2. 安装 Android SDK Platform 37.2、Build Tools 37.0.0；
3. 执行 `gradle :app:assembleDebug`；
4. 把 Debug APK 作为 `xlife-lite-debug` artifact 上传，保留 14 天。

该工作流只构建 Debug APK，不处理签名和 Release 发布；正式分发需要自行配置 keystore 与签名 Secrets。

---

## 6. 使用步骤

1. 给采耳仪开机，手机在系统 Wi-Fi 设置中连接设备发出的热点（名称通常含 `Xlife` / `Bebird`）；
2. 打开 Xlife Lite，应用会自动识别设备并进入实时画面（首页可以关闭“自动进入画面”）；
3. 如果没自动进入，首页会显示“未找到设备/未连接 Wi-Fi”，按提示重新搜索或打开 Wi-Fi 设置；
4. 底部可拍照、录像、冻结画面，滑杆调补光；“控制”面板里可切换图像效果、九宫格、镜像、自动旋转、变焦与定时拍照；
5. 音量加/减键可拍照；顶部锁定按钮可开启防误触遮罩；
6. “控制 → 实验室”可测试消毒、马达、镊子、LED、EBrush 与设备维护命令（部分型号支持）；
7. 设备电量显示在顶部，低于 20% 会提醒；
8. 返回首页进入“本地相册”查看文件。

> 只有在自动识别失败时，才需要“高级 → 手动指定设备地址”，默认 `192.168.4.1`。

文件路径（无需存储权限）：

```text
Android/data/com.xlifelite/files/Pictures/Xlife/
Android/data/com.xlifelite/files/Movies/Xlife/
```

卸载 App 时系统会一并清理这些文件；如需长期保存，请在相册中通过系统分享/另存。

---

## 7. 权限说明

| 权限 | 用途 |
| --- | --- |
| `INTERNET` | 局域网 UDP socket（Android 要求） |
| `ACCESS_NETWORK_STATE` | 网络状态 |
| `ACCESS_WIFI_STATE` | 读取 Wi-Fi 状态，辅助判断连接 |

没有申请相机、麦克风、存储、定位、通知权限；本 App 不访问手机摄像头和麦克风，也不读取外部公共存储。

---

## 8. 已知限制

- 仅实现 **260 型纯 Java 协议**；258 型依赖原厂 `libBBCameraLibs.so`，不在本项目范围内。
- 未实现账号登录、云相册、推送、固件升级、完整的 Wi-Fi 配网流程；这些依赖原厂服务端或额外流程，Lite 只在本机处理画面与文件。
- 实验室里的重启/恢复默认/消毒/镊子/马达/EBrush 等命令只有部分型号支持，参数语义未公开；详见“实验室 / 隐藏命令”。
- 效果编号 `1/2/3` 以及界面文案“暖色/冷色/黑白”是通用占位，具体色彩由固件定义，不同型号可能不同。
- 录像依赖设备支持 H.264 `MediaCodec` 编码器；极少数设备/模拟器没有可用编码器时会提示失败。
- 角度自动旋转采用“传感器优先、帧头回退”；如果设备固件不上报 58098，则只能依赖帧头角度。
- 原 App 的部分机型会用方形裁切预览；本项目保持完整画幅，避免裁掉边缘。
- 自动识别依赖手机已连接设备热点（Wi-Fi 是设备 AP）。设备必须开机并处于 AP 模式；手机同时开着移动数据也能正常工作，因为 socket 已绑定 Wi-Fi 网卡。
- **工程未编译验证**，首次用 Android Studio 同步时如遇 COUI-Kit/Compose 版本或 API 差异，需要按实际 SDK 微调。

---

## 9. 安全与合规

- 所有通信只发生在手机与设备所在的局域网，不连接原厂服务器。
- 不包含原 App 的图片、字体、音效、native 库或服务端代码。
- 仅用于自己设备的本地取景/记录；协议来自对自有 APK 的互操作分析。
