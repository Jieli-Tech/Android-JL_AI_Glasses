[tag download]:https://github.com/Jieli-Tech/Android-JL_AI_Glasses/tags
[tag_badgen]:https://img.shields.io/github/v/tag/Jieli-Tech/Android-JL_AI_Glasses?style=plastic&logo=android&labelColor=ffffff&color=informational&label=Tag&logoColor=blue

# Android-JL_AI_Glasses [![tag][tag_badgen]][tag download]

<div align="center">

**杰理 AI 眼镜 Android App —— 基于 RCSP 协议的智能眼镜控制与 AI 能力参考实现**

[中文](./README.md) · [English](./README_en.md) · [文档中心](https://doc.zh-jieli.com/Apps/Android/jielihome/zh-cn/master/index.html) · [版本历史](#八版本历史) · [报告问题](https://github.com/Jieli-Tech/Android-JL_AI_Glasses/issues)

</div>

---

## 📋 目录

- [一、概述](#一概述)
- [二、运行环境](#二运行环境)
- [三、快速开始](#三快速开始)
- [四、工程结构](#四工程结构)
- [五、配置说明](#五配置说明)
- [六、调试技巧](#六调试技巧)
- [七、社区与支持](#七社区与支持)
- [八、版本历史](#八版本历史)
- [九、许可证](#九许可证)

---

## 一、概述

`Android-JL_AI_Glasses` 是**珠海市杰理科技股份有限公司**提供的 **杰理 AI 眼镜 Android App 参考工程**。App 基于 <strong style="color:red">RCSP 协议（远程控制系统协议）</strong>与杰理 AI 眼镜通信，在完成蓝牙配对、设备控制、媒体浏览等基础能力之外，接入了**火山引擎豆包大模型与语音技术**，实现 AI 对话、AI 翻译、AI 录音转写等云端能力。

本仓库既是可直接编译运行的完整 App，也是面向客户与二次开发者的接入示例：设备协议、音频编解码桥接、云端 AI 编排、本地数据落库均以源码形式提供。

### 1.1 应用功能

| 模块 | 主要能力 | 代码入口 |
|------|----------|----------|
| **设备连接与管理** | 搜索/配对、历史设备、自动回连、设备认证、解除配对、连接状态与电量显示 | `ui/glasses`、`ui/widget/dialog/pair`、`tool/device` |
| **眼镜控制** | 媒体音量、多通道音量（系统/通话/媒体）、EQ 音效模式与自定义增益、USB/录音状态 | `ui/glasses`、`ui/eq`、`ui/volume` |
| **拍摄与交互设置** | 录像时长设置、日程提醒（写入手机系统日历）；手势设置界面已预留，当前版本入口关闭 | `ui/function/camera`、`ui/function/gesture`、`ui/function/schedule`、`tool/schedule` |
| **相册** | 设备媒体浏览、下拉同步、本地分页、图片/视频预览、保存到手机、收藏/删除、自动保存、USB OTG 导入 | `ui/gallery`、`tool/usb` |
| **AI 对话** | 设备触发对话、流式 ASR → LLM → TTS、多轮会话、图片理解、联网搜索、Function Calling 设备控制、对话记录落库 | `tool/chat`、`tool/ai/doubao/chat`、`ui/ai/chat` |
| **AI 翻译** | 面对面翻译、同声传译、语言选择、TTS 本机播报或 Opus/JLA 编码下发、翻译记录与回放 | `tool/translate`、`tool/ai/doubao/translate`、`ui/function/translation` |
| **AI 录音** | 设备录音查询/去重/下载/解码/落库、流式或文件转写、字幕翻译、导出音频/Word/zip | `tool/record`、`tool/ai/doubao/recognition`、`ui/ai/record` |
| **账号与用户** | 手机号验证码/密码登录、注册、找回密码、资料与头像、修改手机号/密码、注销账号、退出登录 | `ui/login`、`ui/mine`、`tool/http` |
| **系统设置** | 固件 OTA、消息通知同步、本机信息、恢复出厂设置、App 更新、调试模式与日志导出 | `ui/settings`、`ui/mine`、`tool/ota` |

> 部分能力依赖眼镜固件与设备能力位（如 AI 翻译、手势设置、日程提醒、多通道音量），App 会根据设备上报的功能列表动态显示入口；未支持时对应入口不出现。

### 1.2 AI 能力与云端服务

| 能力 | 云服务 / 接口 | 说明 |
|------|---------------|------|
| **语音识别 ASR** | 豆包流式语音识别（WebSocket） | AI 对话上行、AI 录音转写 |
| **大模型对话 LLM** | 火山方舟 Chat Completions | 豆包大模型，支持多轮与 Function Calling |
| **图片理解 VLM** | 火山方舟多模态接口 | AI 对话「拍照识图」路径 |
| **语音合成 TTS** | 豆包语音合成 V3（`seed-tts-2.0`） | 流式合成，可本机播放或编码下发眼镜 |
| **同声传译 AST** | 火山同声传译 v2 / 语音流翻译 | 边说边译，返回源语言/译文字幕 |
| **机器翻译 MT** | 豆包机器翻译大模型 | 对已有文本（录音字幕、历史记录）翻译 |
| **联网搜索** | 方舟 Responses API + 联网内容插件 | 天气、新闻、赛事等实时信息 |

所有云端能力统一收敛在 `tool/ai/doubao/`，鉴权入口为 `tool/ai/doubao/basic/AiKeys.kt`。

---

## 二、运行环境

| 类别 | 要求 | 说明 |
|------|------|------|
| **操作系统** | Android 7.0（API 24）及以上 | `minSdk = 24` |
| **编译/目标版本** | compileSdk / targetSdk 37 | 目标 Android 17（API 37） |
| **硬件要求** | 支持 RCSP 的杰理 AI 眼镜 | 需配套支持 AI 翻译/录音/对话的固件 |
| **开发平台** | Android Studio（最新版） | AGP 9.2.1、Gradle 9.4.1 |
| **JDK** | JDK 21 及以上 | `libaums` 以 Java 21 编译；Gradle daemon 工具链声明为 25，缺失时 Gradle 会尝试自动下载 |
| **开发语言** | Kotlin 2.3.10 / Java | Kotlin JVM Target 与 Java 兼容级别均为 11 |
| **网络** | 账号服务 + 火山引擎 | 登录、AI 鉴权与云端 AI 能力需要联网 |

> 蓝牙扫描、设备连接与 AI 功能均需真机验证，模拟器无法完成蓝牙配对。

---

## 三、快速开始

### 3.1 克隆仓库

```bash
git clone https://github.com/Jieli-Tech/Android-JL_AI_Glasses.git
cd Android-JL_AI_Glasses
```

### 3.2 导入工程

1. 打开 Android Studio，选择 **Open an existing project**；
2. 选择 `code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0` 目录；
3. 等待 Gradle Sync 完成（首次会下载 Gradle 9.4.1 与依赖）。

若命令行构建，请先确认 JDK：

```bash
# Git Bash
export JAVA_HOME="/c/Program Files/Java/jdk-21"
./gradlew :app:assembleDebug --console=plain
```

```bat
REM Windows CMD
set JAVA_HOME=C:\Program Files\Java\jdk-21
gradlew.bat :app:assembleDebug --console=plain
```

### 3.3 添加依赖库

本工程已将所需 AAR 放入 `code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0/app/libs/`，`app/build.gradle.kts` 通过 `fileTree` 自动引入：

```kotlin
implementation(fileTree("libs") { include("*.aar", "*.jar") })
```

仓库根目录的 `libs/` 是**对外分发副本**，包含杰理核心库：

| 库 | 版本 | 说明 |
|----|------|------|
| `jl_bluetooth_rcsp` | 4.3.0 | 杰理之家 SDK，基于 RCSP 协议实现，支持耳机/音箱/彩屏仓/AI 眼镜等产品 |
| `jl_bt_ota` | 1.12.0 | 杰理 OTA 库，实现固件升级流程 |
| `jl_audio_decode` | 2.2.0 | 音频编解码库：SPEEX、OPUS、OGG |
| `jl_audio_v2` | 1.0.1 | 杰理自研 JLA_V2 编解码算法库 |
| `jldecryption` | 0.4 | 杰理解密算法库 |

若在其他工程中接入，将上述 AAR 放入目标 Module 的 `libs/`，并添加同样的 `fileTree` 依赖即可。

### 3.4 配置 `local.properties`

在工程根目录（与 `settings.gradle.kts` 同级）创建 `local.properties`。该文件已被 `.gitignore` 忽略，**请勿提交**。

```properties
# Android SDK 路径（Android Studio 一般会自动生成）
sdk.dir=D\:\\Android\\Sdk

# 以下为可选配置：App 更新检测（蒲公英）
pgyer.api.key=
pgyer.app.key=

# 账号接口使用的应用标识
app.uuid=
```

| 配置项 | 必填 | 用途 |
|--------|------|------|
| `sdk.dir` | 是 | Android SDK 路径 |
| `pgyer.api.key` | 否 | 蒲公英 API Key；未配置时「检查更新」会提示未配置，不会误报网络错误 |
| `pgyer.app.key` | 否 | 蒲公英 App Key，与上一项配套 |
| `app.uuid` | 否 | 账号登录/注册请求中的 `AppUuid`；对接官方账号服务时按需填写，留空则为空串 |

> **AI 服务 Key 不在 `local.properties` 中配置。** 当前版本统一通过扫码导入「AI 鉴权二维码」，详见 [5.3 AI 服务鉴权](#53-ai-服务鉴权)。

### 3.5 运行应用

1. 手机开启蓝牙与定位，安装并打开 **杰理AI眼镜**；
2. 首次启动同意隐私政策 → 登录账号 → 进入主页；
3. 在「眼镜」页搜索并配对设备；
4. 首次使用 AI 功能时，按弹窗提示扫描 AI 鉴权二维码；
5. 测试 APK 请从蒲公英下载：https://www.pgyer.com/jlaiglasses（按版本号选择）。

---

## 四、工程结构

```
Android-JL_AI_Glasses/
├── apk/                                                   # 测试版本说明（APK 托管于蒲公英）
│   ├── UpdateContent.txt                                  # 版本更新说明与蒲公英下载地址
│   └── 杰理AI眼镜调试设置说明.pdf                            # 调试模式与日志导出说明
├── code/
│   └── JL_AI_Glasses_V1.0.0_SDK_V4.3.0/                  # Android 源码工程
│       ├── app/
│       │   ├── libs/                                      # 工程内置 AAR（fileTree 引入）
│       │   └── src/main/
│       │       ├── java/com/jieli/ai/glasses/
│       │       │   ├── data/                              # 数据层：Room v8、DAO、Repository、Model
│       │       │   ├── service/                           # 前台服务：通知监听与消息同步
│       │       │   ├── tool/                              # 业务能力层
│       │       │   │   ├── ai/doubao/                     # 豆包云能力：ASR/LLM/TTS/AST/MT/VLM/VAD
│       │       │   │   ├── chat/                          # AI 对话编排（AIChatManager）
│       │       │   │   ├── translate/                     # AI 翻译编解码与播放
│       │       │   │   ├── record/                        # 设备录音导入、转写、导出
│       │       │   │   ├── usb/                           # OTG U 盘文件同步
│       │       │   │   ├── http/                          # 账号、Token、App 更新
│       │       │   │   ├── ota/                           # 眼镜固件 OTA
│       │       │   │   ├── schedule/                      # 日程（系统日历）
│       │       │   │   └── device/                        # RCSP 链路守护、设备数据清理
│       │       │   ├── ui/                                # MVVM 界面层
│       │       │   │   ├── launcher/ login/               # 启动页、登录注册
│       │       │   │   ├── MainActivity.kt                # 主页：眼镜 / AI / 相册 / 我的
│       │       │   │   ├── glasses/                       # 眼镜连接与控制
│       │       │   │   ├── ai/                            # AI 对话记录、AI 录音、翻译记录
│       │       │   │   ├── function/                      # 相机、手势、日程、翻译
│       │       │   │   ├── gallery/                       # 相册与媒体预览
│       │       │   │   ├── eq/ volume/                    # EQ 音效与多通道音量
│       │       │   │   ├── settings/                      # 设备设置、OTA、恢复出厂
│       │       │   │   └── mine/                          # 用户、账号安全、反馈、关于、调试
│       │       │   └── util/                              # 通用工具
│       │       ├── proto/                                 # 火山 AST protobuf 定义
│       │       └── res/                                   # 资源（默认英文，values-zh-rCN 中文）
│       ├── docs/                                          # 业务设计与排查文档
│       ├── gradle/libs.versions.toml                      # 依赖版本统一管理
│       └── settings.gradle.kts
├── docs/
│   └── images/                                            # 对外文档配图
│       ├── architecture_zh.png                             # 中文分层架构图
│       └── architecture_en.png                             # 英文分层架构图
├── doc/                                                   # SDK / 编解码库开发文档
│   ├── 杰理之家SDK(Android)开发文档.url
│   ├── 杰理OTA外接库(Android)开发文档.url
│   ├── JieLi Home SDK development documentation(Android).url
│   ├── 杰理音频编码库开发说明.pdf
│   └── JLA_V2编解码库开发说明.pdf
├── libs/                                                  # 核心库分发副本
│   ├── jl_bluetooth_rcsp_V4.3.0_40360-release.aar
│   ├── jl_bt_ota_V1.12.0_11106-release.aar
│   ├── jl_audio_decode_V2.2.0_20103-release.aar
│   ├── jl_audio_v2_V1.0.1_10-release.aar
│   ├── jldecryption_v0.4-release.aar
│   └── 杰理库说明.xlsx
├── LICENSE
├── README.md
└── README_en.md
```

### 4.1 分层设计

工程遵循 **MVVM**：

- **UI 层**（`ui/`）只负责渲染 LiveData、转发用户操作与生命周期事件，不直接调用 SDK、网络、数据库或文件；
- **ViewModel / tool 层**负责业务判断、流程编排与异步任务；
- **data 层**使用 Room（`ai_glasses_db`，v8）持久化翻译会话/记录、AI 对话会话/记录、录音元数据与媒体时长缓存；
- 蓝牙控制统一通过 `RCSPController`，AI 能力通过 `tool/ai/doubao/` 封装，二者在 `tool/` 层完成桥接。

![分层架构图](./docs/images/architecture_zh.png)

### 4.2 关键数据链路

| 功能 | 链路 |
|------|------|
| **AI 对话** | 设备（0x32 命令）→ SDK `AIChatImpl` → `AIChatManager` → `ChatClient`（ASR → LLM/FC → TTS）→ SDK 回传设备或本机播放 → Room 落库 |
| **AI 翻译** | 设备/手机麦克风 → `AITranslationImpl` → AST v2 → 译文 → TTS 流式合成 → 本机播放或 Opus/JLA 编码下发 → 翻译记录落库 |
| **AI 录音** | 设备录音文件 → RCSP 文件浏览/下载 → OPUS 解码 → WAV → Room → ASR（流式/文件）→ 字幕翻译 → 详情页播放/导出 |
| **相册/USB** | 设备媒体文件 ↔ 手机存储；OTG U 盘 → `UsbManager` → 同步清单去重 → `gallery/<yyyyMMdd>/` |

### 4.3 业务文档

`code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0/docs/` 提供对外业务文档（当前为中文）；对内实现与审计文档不随仓库分发：

| 文档 | 说明 |
|------|------|
| [ai-chat-flow.md](./code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0/docs/ai-chat-flow.md) | 【对外】AI 对话设备端交互与状态时序：协议契约、设备状态机、端到端时序、云端调用、看门狗 |
| [chat-client-flow.md](./code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0/docs/chat-client-flow.md) | ChatClient 语音/图片对话编排流程 |
| [ai-translation-streaming-flow.md](./code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0/docs/ai-translation-streaming-flow.md) | AI 翻译 TTS 流式化与下发并发修复 |
| [record-file-8dot3-naming-spec.md](./code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0/docs/record-file-8dot3-naming-spec.md) | 录音文件 8.3 命名规范 |
| [doubao-ai-access-guide.md](./code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0/docs/doubao-ai-access-guide.md) | 豆包大模型接入说明：账号注册、服务开通、鉴权与快速验证 |

---

## 五、配置说明

### 5.1 SDK 初始化

App 在 `GlassesApplication.initSDK()` 中初始化蓝牙核心：

```kotlin
val option = BluetoothOption.createDefaultOption().apply {
    isUseMultiDevice = false
    isSkipNoNameDev = true
    isUseDeviceAuth = true
    isNeedChangeBleMtu = true
    mtu = BluetoothConstant.BLE_MTU_MAX
    bleScanMode = BluetoothConstant.SCAN_MODE_LOW_LATENCY
}
RCSPController.init(context, option)
```

| 配置 | 工程取值 | 说明 |
|------|----------|------|
| `isUseMultiDevice` | `false` | 单设备管理；如需同时连接多台设备改为 `true` |
| `isUseDeviceAuth` | `true` | 设备认证，需与固件工程师确认一致 |
| `isNeedChangeBleMtu` / `mtu` | `true` / `BLE_MTU_MAX` | 连接后协商 BLE MTU |
| `bleScanMode` | `SCAN_MODE_LOW_LATENCY` | 前台使用低延时扫描 |
| `isSkipNoNameDev` | `true` | 扫描时跳过无名称设备 |
| `priority` | 默认 `PREFER_BLE` | 通信方式，可选 BLE / SPP |
| `reconnect` | 默认 `true` | 异常断开后自动回连 |

### 5.2 权限配置

完整权限声明见 `app/src/main/AndroidManifest.xml`，主要权限组如下：

| 权限组 | 用途 |
|--------|------|
| `BLUETOOTH` / `BLUETOOTH_ADMIN` / `BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT` | 扫描、配对与连接眼镜；`BLUETOOTH_SCAN` 声明 `neverForLocation` |
| `ACCESS_COARSE_LOCATION` / `ACCESS_FINE_LOCATION` | Android 11 及以下蓝牙扫描所需定位权限 |
| `RECORD_AUDIO` / `MODIFY_AUDIO_SETTINGS` | AI 对话、AI 翻译、录音与音频路由 |
| `CAMERA` | AI 鉴权二维码扫描 |
| `READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO` / `READ_MEDIA_VISUAL_USER_SELECTED` / 存储权限 | 相册浏览、保存与导入 |
| `POST_NOTIFICATIONS` / `FOREGROUND_SERVICE_CONNECTED_DEVICE` | 前台服务与消息通知同步（Android 13+ 通知权限） |
| `READ_PHONE_STATE` | 通话状态与录音场景判断 |
| `READ_CALENDAR` / `WRITE_CALENDAR` | AI 对话与「日程提醒」写入手机系统日历 |
| `WAKE_LOCK` / `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | 保持长连接与 AI 会话不被系统中断 |

### 5.3 AI 服务鉴权

AI 功能统一读取「AI 鉴权二维码」导入的 `AIAuthMessage`，**有效期为 7 天**。过期或缺失时，App 会提示重新扫码，不会回退到编译期内置 Key。

| Key | 覆盖能力 | 请求头 |
|-----|----------|--------|
| **语音侧 API Key**（openspeech） | TTS / ASR / 录音文件识别 / 同声传译 / 机器翻译 | `X-Api-Key` |
| **方舟 API Key**（ark） | 大模型对话 / 图片理解 | `Authorization: Bearer <key>` |

- 代码入口：`tool/ai/doubao/basic/AiKeys.kt`、`AIAuthGate.kt`；
- 扫码入口：`ui/qrcode/QRCodeScanActivity`，由 `BaseActivity.ensureAIAuth` 统一引导；
- 客户使用自己的豆包账号接入（开通服务、创建 Key、生成鉴权二维码、验证方法），请按 [doubao-ai-access-guide.md](./code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0/docs/doubao-ai-access-guide.md) 操作。

### 5.4 功能开关

`data/constant/Config.kt` 提供少量编译期开关：

| 开关 | 默认值 | 说明 |
|------|--------|------|
| `ENABLE_APP_UPDATE` | `true` | 是否启用 App 更新检测（需配置蒲公英 Key） |
| `AI_RECORD_STREAM` | `true` | 录音转写走流式 ASR；改为 `false` 时走录音文件识别 |
| `SHOW_AI_PLAN` | `false` | 是否显示「用户体验改进计划」入口 |
| `UNFILTERED_DEVICE` | `false` | 扫描时是否不过滤设备 |
| `REUSE_SMS_CODE` | `false` | 调试用：是否复用短信验证码 |

---

## 六、调试技巧

### 6.1 开启调试模式

1. 打开 App，进入【我的】→【关于】；
2. 连续快速点击【版本信息】**5 次**（3 秒内）；
3. 进入【调试设置】，打开【进入调试模式】并保存；
4. 返回【调试设置】→【日志存储位置】→【日志管理】，可下载或分享日志文件。

> 出现异常后建议先退出 App，再导出最接近问题时间点的日志；同时附上现象描述、截图/视频、手机型号与系统版本、眼镜固件版本。

### 6.2 Logcat

App 日志统一走 `JL_Log`，TAG 为各业务类名。常用过滤：

```bash
adb logcat -v time -s AIChatManager ChatClient AITranslationImpl RecordFileManager UsbManager OTAManager RcspLinkGuard
```

### 6.3 排查资料

| 场景 | 建议 |
|------|------|
| AI 对话无应答 / 识别异常 | 查看 `AIChatManager`、`ChatClient` 日志；Debug 包可在 `Android/data/com.jieli.ai.glasses/files/asr_dump/` 找到上行音频与同名 OPUS 原始数据 |
| 设备录音导入失败 | 查看 `RecordFileManager`、`AIRecordManager` 日志，确认设备端文件可读、手机存储空间充足 |
| 蓝牙假连接 / 回连失败 | 查看 `RcspLinkGuard`、`RCSPController` 日志，确认蓝牙开关状态与 SPP/BLE 通道 |
| AI 鉴权失败 | 确认二维码是否过期（7 天）、是否覆盖当前功能所需的 Key 分片 |
| 固件升级 | 查看 `OTAManager` 日志；OTA 期间链路看门狗会让路，避免自动重连打断升级 |

更多协议与时序细节见 [工程文档](./code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0/docs/README.md)。

---

## 七、社区与支持

### 7.1 技术交流

| 平台 | 联系方式 | 状态 |
|------|----------|------|
| **官方网站** | [杰理科技](https://www.zh-jieli.com/) | ✅ 活跃 |
| **GitHub Issues** | [问题反馈](https://github.com/Jieli-Tech/Android-JL_AI_Glasses/issues) | ✅ 活跃 |

### 7.2 资源链接

| 资源 | 链接 |
|------|------|
| 📖 **杰理之家 SDK 开发文档** | [doc.zh-jieli.com](https://doc.zh-jieli.com/Apps/Android/jielihome/zh-cn/master/index.html) |
| 📖 **杰理 OTA 开发文档** | [doc.zh-jieli.com](https://doc.zh-jieli.com/Apps/Android/ota/zh-cn/master/index.html) |
| 📄 **工程业务文档** | [docs/README.md](./code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0/docs/README.md) |
| 📚 **SDK / 编解码文档** | [doc/](./doc/) |
| 🐛 **问题反馈** | [GitHub Issues](https://github.com/Jieli-Tech/Android-JL_AI_Glasses/issues) |

---

## 八、版本历史

| 版本 | 日期 | 修改记录 |
|------|------|----------|
| 1.0.0 | 2026/11/24 | 首个版本：<br />1. 相册与 USB 导入设备文件<br />2. 蓝牙设备管理与眼镜控制<br />3. 音效、音量调节<br />4. AI 录音<br />5. AI 翻译<br />6. AI 对话（含图片识别）<br />7. 用户管理<br />8. 系统设置与固件 OTA |

---

## 九、许可证

本项目采用 [Apache License 2.0](./LICENSE) 开源协议。

```
Copyright 2024 珠海市杰理科技股份有限公司

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
```

<div align="center">
<strong>© 珠海市杰理科技股份有限公司 | Licensed under Apache License 2.0</strong>
</div>
