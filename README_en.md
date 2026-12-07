[tag download]:https://github.com/Jieli-Tech/Android-JL_AI_Glasses/tags
[tag_badgen]:https://img.shields.io/github/v/tag/Jieli-Tech/Android-JL_AI_Glasses?style=plastic&logo=android&labelColor=ffffff&color=informational&label=Tag&logoColor=blue

# Android-JL_AI_Glasses [![tag][tag_badgen]][tag download]

<div align="center">

**JieLi AI Glasses Android App — A Reference Implementation of Smart Glasses Control and AI Capabilities Based on the RCSP Protocol**

[Chinese](./README.md) · [English](./README_en.md) · [Documentation Center](https://doc.zh-jieli.com/Apps/Android/jielihome/en-us/master/index.html) · [Version History](#8-version-history) · [Report Issues](https://github.com/Jieli-Tech/Android-JL_AI_Glasses/issues)

</div>

---

## 📋 Table of Contents

- [1. Overview](#1-overview)
- [2. Environment Requirements](#2-environment-requirements)
- [3. Quick Start](#3-quick-start)
- [4. Project Structure](#4-project-structure)
- [5. Configuration Guide](#5-configuration-guide)
- [6. Debugging Tips](#6-debugging-tips)
- [7. Community & Support](#7-community--support)
- [8. Version History](#8-version-history)
- [9. License](#9-license)

---

## 1. Overview

`Android-JL_AI_Glasses` is the **Android App reference project for JieLi AI Glasses** provided by **Zhuhai JieLi Technology Co., Ltd.** The app communicates with JieLi AI glasses over the <strong style="color:red">RCSP (Remote Control System Protocol)</strong>. Beyond Bluetooth pairing, device control, and media browsing, it integrates **Volcano Engine's Doubao LLM and speech technologies** to deliver cloud-based AI chat, AI translation, and AI recording transcription.

This repository is both a complete, buildable app and an integration reference for customers and developers building on it: device protocols, audio codec bridging, cloud AI orchestration, and local data persistence are all provided as source code.

### 1.1 Application Features

| Module | Key Capabilities | Code Entry |
|--------|------------------|------------|
| **Device Connection & Management** | Search/pairing, device history, automatic reconnect, device authentication, unpairing, connection state and battery display | `ui/glasses`, `ui/widget/dialog/pair`, `tool/device` |
| **Glasses Control** | Media volume, multi-channel volume (system/call/media), EQ sound modes and custom gain, USB/recording status | `ui/glasses`, `ui/eq`, `ui/volume` |
| **Capture & Interaction Settings** | Video recording duration, schedule reminders (written to the phone calendar); gesture settings UI is reserved but the entry is disabled in the current version | `ui/function/camera`, `ui/function/gesture`, `ui/function/schedule`, `tool/schedule` |
| **Gallery** | Device media browsing, pull-to-sync, local pagination, photo/video preview, save to phone, favorite/delete, auto-save, USB OTG import | `ui/gallery`, `tool/usb` |
| **AI Chat** | Device-triggered conversations, streaming ASR → LLM → TTS, multi-turn sessions, image understanding, web search, Function Calling device control, chat history persistence | `tool/chat`, `tool/ai/doubao/chat`, `ui/ai/chat` |
| **AI Translation** | Face-to-face translation, simultaneous interpretation, language selection, on-device TTS playback or Opus/JLA-encoded delivery to the glasses, translation records and playback | `tool/translate`, `tool/ai/doubao/translate`, `ui/function/translation` |
| **AI Recording** | Device recording query/deduplication/download/decoding/persistence, streaming or file-based transcription, subtitle translation, export audio/Word/zip | `tool/record`, `tool/ai/doubao/recognition`, `ui/ai/record` |
| **Account & User** | Phone number + SMS code/password login, registration, password recovery, profile and avatar, change phone number/password, delete account, log out | `ui/login`, `ui/mine`, `tool/http` |
| **System Settings** | Firmware OTA, message notification sync, device information, factory reset, app update, debug mode and log export | `ui/settings`, `ui/mine`, `tool/ota` |

> Some capabilities depend on the glasses firmware and device capability flags (such as AI translation, gesture settings, schedule reminders, and multi-channel volume). The app shows entries dynamically based on the feature list reported by the device; unsupported entries are hidden.

### 1.2 AI Capabilities and Cloud Services

| Capability | Cloud Service / API | Description |
|------------|---------------------|-------------|
| **Speech Recognition (ASR)** | Doubao streaming ASR (WebSocket) | AI chat uplink and AI recording transcription |
| **LLM Chat** | Volcano Ark Chat Completions | Doubao LLM with multi-turn and Function Calling support |
| **Image Understanding (VLM)** | Volcano Ark multimodal API | AI chat "photo understanding" path |
| **Text-to-Speech (TTS)** | Doubao TTS V3 (`seed-tts-2.0`) | Streaming synthesis; play locally or encode and deliver to the glasses |
| **Simultaneous Interpretation (AST)** | Volcano Simultaneous Interpretation v2 / speech stream translation | Translate while speaking; returns source-language and translated subtitles |
| **Machine Translation (MT)** | Doubao machine translation LLM | Translates existing text (recording subtitles, history records) |
| **Web Search** | Ark Responses API + web search plugin | Real-time information such as weather, news, and sports |

All cloud capabilities are encapsulated under `tool/ai/doubao/`, with `tool/ai/doubao/basic/AiKeys.kt` as the authentication entry point.

---

## 2. Environment Requirements

| Category | Requirement | Description |
|----------|-------------|-------------|
| **Operating System** | Android 7.0 (API 24) or later | `minSdk = 24` |
| **Compile / Target SDK** | compileSdk / targetSdk 37 | Targets Android 17 (API 37) |
| **Hardware** | JieLi AI glasses with RCSP support | Requires firmware that supports AI translation/recording/chat |
| **Development Platform** | Android Studio (latest) | AGP 9.2.1, Gradle 9.4.1 |
| **JDK** | JDK 21 or later | `libaums` is compiled with Java 21; the Gradle daemon toolchain is declared as 25, and Gradle will attempt to download it automatically if missing |
| **Languages** | Kotlin 2.3.10 / Java | Kotlin JVM target and Java compatibility level are both 11 |
| **Network** | Account service + Volcano Engine | Login, AI authentication, and cloud AI capabilities require network access |

> Bluetooth scanning, device connection, and AI features require a physical device; emulators cannot complete Bluetooth pairing.

---

## 3. Quick Start

### 3.1 Clone the Repository

```bash
git clone https://github.com/Jieli-Tech/Android-JL_AI_Glasses.git
cd Android-JL_AI_Glasses
```

### 3.2 Import the Project

1. Open Android Studio and select **Open an existing project**;
2. Select the `code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0` directory;
3. Wait for Gradle Sync to complete (the first sync downloads Gradle 9.4.1 and dependencies).

For command-line builds, verify the JDK first:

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

### 3.3 Add Dependencies

The required AARs are already included in `code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0/app/libs/` and are automatically imported by `fileTree` in `app/build.gradle.kts`:

```kotlin
implementation(fileTree("libs") { include("*.aar", "*.jar") })
```

The `libs/` directory at the repository root is the **redistributable copy** of the JieLi core libraries:

| Library | Version | Description |
|---------|---------|-------------|
| `jl_bluetooth_rcsp` | 4.3.0 | JieLi Home SDK based on RCSP, supporting earphones, speakers, color-screen charging cases, AI glasses, and more |
| `jl_bt_ota` | 1.12.0 | JieLi OTA library implementing the firmware upgrade flow |
| `jl_audio_decode` | 2.2.0 | Audio codec library: SPEEX, OPUS, OGG |
| `jl_audio_v2` | 1.0.1 | JieLi's proprietary JLA_V2 codec library |
| `jldecryption` | 0.4 | JieLi decryption algorithm library |

To integrate into another project, place these AARs in the target module's `libs/` and add the same `fileTree` dependency.

### 3.4 Configure `local.properties`

Create `local.properties` in the project root (next to `settings.gradle.kts`). This file is ignored by `.gitignore` — **do not commit it**.

```properties
# Android SDK path (usually generated automatically by Android Studio)
sdk.dir=D\:\\Android\\Sdk

# Optional: app update check (Pgyer)
pgyer.api.key=
pgyer.app.key=

# App identifier used by the account API
app.uuid=
```

| Item | Required | Purpose |
|------|----------|---------|
| `sdk.dir` | Yes | Android SDK path |
| `pgyer.api.key` | No | Pgyer API Key; when not configured, "Check Update" reports "not configured" instead of a misleading network error |
| `pgyer.app.key` | No | Pgyer App Key, used together with the item above |
| `app.uuid` | No | `AppUuid` in login/registration requests; fill as needed when using the official account service, otherwise an empty string is sent |

> **AI service keys are NOT configured in `local.properties`.** The current version imports them exclusively via the AI authentication QR code. See [5.3 AI Service Authentication](#53-ai-service-authentication).

### 3.5 Run the App

1. Enable Bluetooth and location on the phone, then install and open **JieLi AI Glasses**;
2. On first launch, accept the privacy policy → sign in → enter the main page;
3. On the **Glasses** tab, search for and pair the device;
4. The first time you use an AI feature, follow the prompt to scan the AI authentication QR code;
5. Download the test APK from Pgyer: https://www.pgyer.com/jlaiglasses (choose the version by version number).

---

## 4. Project Structure

```
Android-JL_AI_Glasses/
├── apk/                                                   # Test version notes (APK hosted on Pgyer)
│   ├── UpdateContent.txt                                  # Release notes and Pgyer download link
│   └── 杰理AI眼镜调试设置说明.pdf                            # Debug mode and log export guide
├── code/
│   └── JL_AI_Glasses_V1.0.0_SDK_V4.3.0/                  # Android source project
│       ├── app/
│       │   ├── libs/                                      # Bundled AARs (via fileTree)
│       │   └── src/main/
│       │       ├── java/com/jieli/ai/glasses/
│       │       │   ├── data/                              # Data layer: Room v8, DAO, Repository, models
│       │       │   ├── service/                           # Foreground service: notification listener and message sync
│       │       │   ├── tool/                              # Business capability layer
│       │       │   │   ├── ai/doubao/                     # Doubao cloud: ASR/LLM/TTS/AST/MT/VLM/VAD
│       │       │   │   ├── chat/                          # AI chat orchestration (AIChatManager)
│       │       │   │   ├── translate/                     # AI translation codec and playback
│       │       │   │   ├── record/                        # Device recording import, transcription, export
│       │       │   │   ├── usb/                           # OTG USB drive file sync
│       │       │   │   ├── http/                          # Account, token, app update
│       │       │   │   ├── ota/                           # Glasses firmware OTA
│       │       │   │   ├── schedule/                      # Schedule (system calendar)
│       │       │   │   └── device/                        # RCSP link guard, device data cleanup
│       │       │   ├── ui/                                # MVVM UI layer
│       │       │   │   ├── launcher/ login/               # Launch page, login and registration
│       │       │   │   ├── MainActivity.kt                # Main page: Glasses / AI / Gallery / Mine
│       │       │   │   ├── glasses/                       # Glasses connection and control
│       │       │   │   ├── ai/                            # AI chat history, AI recording, translation records
│       │       │   │   ├── function/                      # Camera, gestures, schedule, translation
│       │       │   │   ├── gallery/                       # Gallery and media preview
│       │       │   │   ├── eq/ volume/                    # EQ sound and multi-channel volume
│       │       │   │   ├── settings/                      # Device settings, OTA, factory reset
│       │       │   │   └── mine/                          # User, account security, feedback, about, debug
│       │       │   └── util/                              # Common utilities
│       │       ├── proto/                                 # Volcano AST protobuf definitions
│       │       └── res/                                   # Resources (English default, values-zh-rCN for Chinese)
│       ├── docs/                                          # Design and troubleshooting docs
│       ├── gradle/libs.versions.toml                      # Centralized dependency versions
│       └── settings.gradle.kts
├── docs/
│   └── images/                                            # Images used by public docs
│       ├── architecture_zh.png                             # Chinese layered architecture
│       └── architecture_en.png                             # English layered architecture
├── doc/                                                   # SDK / codec development docs
│   ├── 杰理之家SDK(Android)开发文档.url
│   ├── 杰理OTA外接库(Android)开发文档.url
│   ├── JieLi Home SDK development documentation(Android).url
│   ├── 杰理音频编码库开发说明.pdf
│   └── JLA_V2编解码库开发说明.pdf
├── libs/                                                  # Core library distribution copy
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

### 4.1 Layered Design

The project follows **MVVM**:

- The **UI layer** (`ui/`) only renders LiveData and forwards user actions and lifecycle events. It does not directly call the SDK, network, database, or files;
- The **ViewModel / tool layer** handles business decisions, orchestration, and asynchronous tasks;
- The **data layer** uses Room (`ai_glasses_db`, v8) to persist translation sessions/records, AI chat sessions/records, recording metadata, and media duration cache;
- Bluetooth control goes through `RCSPController`, AI capabilities are encapsulated under `tool/ai/doubao/`, and the `tool/` layer bridges the two.

![Layered architecture](./docs/images/architecture_en.png)

### 4.2 Key Data Flows

| Feature | Flow |
|---------|------|
| **AI Chat** | Device (0x32 command) → SDK `AIChatImpl` → `AIChatManager` → `ChatClient` (ASR → LLM/FC → TTS) → SDK sends back to the device or plays locally → Room persistence |
| **AI Translation** | Device/phone microphone → `AITranslationImpl` → AST v2 → translated text → streaming TTS → local playback or Opus/JLA-encoded delivery → translation record persistence |
| **AI Recording** | Device recording file → RCSP file browse/download → OPUS decode → WAV → Room → ASR (streaming/file) → subtitle translation → detail page playback/export |
| **Gallery / USB** | Device media files ↔ phone storage; OTG USB drive → `UsbManager` → sync manifest deduplication → `gallery/<yyyyMMdd>/` |

### 4.3 Business Documentation

`code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0/docs/` contains the public design and integration documents (currently written in Chinese). Internal implementation and audit documents are not distributed with this repository:

| Document | Description |
|----------|-------------|
| [ai-chat-flow.md](./code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0/docs/ai-chat-flow.md) | [External] AI chat device interaction and state timing: protocol contract, device state machine, end-to-end sequence, cloud calls, watchdogs |
| [chat-client-flow.md](./code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0/docs/chat-client-flow.md) | ChatClient voice/image conversation orchestration flow |
| [ai-translation-streaming-flow.md](./code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0/docs/ai-translation-streaming-flow.md) | AI translation TTS streaming and delivery concurrency fixes |
| [record-file-8dot3-naming-spec.md](./code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0/docs/record-file-8dot3-naming-spec.md) | Recording file 8.3 naming specification |
| [doubao-ai-access-guide.md](./code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0/docs/doubao-ai-access-guide.md) | Doubao LLM integration guide: account registration, service activation, authentication, and quick validation |

---

## 5. Configuration Guide

### 5.1 SDK Initialization

The app initializes the Bluetooth core in `GlassesApplication.initSDK()`:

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

| Configuration | Value in Project | Description |
|---------------|------------------|-------------|
| `isUseMultiDevice` | `false` | Single-device management; set to `true` to connect multiple devices simultaneously |
| `isUseDeviceAuth` | `true` | Device authentication; must match the firmware configuration |
| `isNeedChangeBleMtu` / `mtu` | `true` / `BLE_MTU_MAX` | Negotiate BLE MTU after connection |
| `bleScanMode` | `SCAN_MODE_LOW_LATENCY` | Low-latency scanning in the foreground |
| `isSkipNoNameDev` | `true` | Skip unnamed devices during scanning |
| `priority` | Default `PREFER_BLE` | Communication mode; BLE or SPP |
| `reconnect` | Default `true` | Automatically reconnect after an unexpected disconnection |

### 5.2 Permissions

See `app/src/main/AndroidManifest.xml` for the complete declarations. The main permission groups are:

| Permission Group | Purpose |
|------------------|---------|
| `BLUETOOTH` / `BLUETOOTH_ADMIN` / `BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT` | Scan, pair, and connect to the glasses; `BLUETOOTH_SCAN` declares `neverForLocation` |
| `ACCESS_COARSE_LOCATION` / `ACCESS_FINE_LOCATION` | Location permissions required for Bluetooth scanning on Android 11 and below |
| `RECORD_AUDIO` / `MODIFY_AUDIO_SETTINGS` | AI chat, AI translation, recording, and audio routing |
| `CAMERA` | AI authentication QR code scanning |
| `READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO` / `READ_MEDIA_VISUAL_USER_SELECTED` / storage permissions | Gallery browsing, saving, and import |
| `POST_NOTIFICATIONS` / `FOREGROUND_SERVICE_CONNECTED_DEVICE` | Foreground service and message notification sync (notification permission on Android 13+) |
| `READ_PHONE_STATE` | Call state and recording scenario detection |
| `READ_CALENDAR` / `WRITE_CALENDAR` | AI chat and Schedule Reminders write to the phone calendar |
| `WAKE_LOCK` / `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Keep the long-lived connection and AI sessions from being interrupted by the system |

### 5.3 AI Service Authentication

AI features read the `AIAuthMessage` imported from the AI authentication QR code. The imported authorization is **valid for 7 days**. When it is missing or expired, the app prompts the user to scan again and never falls back to compile-time built-in keys.

| Key | Covered Capabilities | Request Header |
|-----|----------------------|----------------|
| **Speech-side API Key** (openspeech) | TTS / ASR / recording file transcription / simultaneous interpretation / machine translation | `X-Api-Key` |
| **Volcano Ark API Key** (ark) | LLM chat / image understanding | `Authorization: Bearer <key>` |

- Code entry: `tool/ai/doubao/basic/AiKeys.kt`, `AIAuthGate.kt`;
- Scan entry: `ui/qrcode/QRCodeScanActivity`, guided by `BaseActivity.ensureAIAuth`;
- To integrate with your own Doubao account (enable services, create keys, generate the authentication QR code, and validate), follow [doubao-ai-access-guide.md](./code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0/docs/doubao-ai-access-guide.md) (Chinese).

### 5.4 Feature Switches

`data/constant/Config.kt` provides a few compile-time switches:

| Switch | Default | Description |
|--------|---------|-------------|
| `ENABLE_APP_UPDATE` | `true` | Enable app update checks (requires Pgyer keys) |
| `AI_RECORD_STREAM` | `true` | Use streaming ASR for recording transcription; set to `false` to use file-based recognition |
| `SHOW_AI_PLAN` | `false` | Show the "User Experience Improvement Plan" entry |
| `UNFILTERED_DEVICE` | `false` | Whether to skip device filtering during scanning |
| `REUSE_SMS_CODE` | `false` | Debug only: reuse the SMS verification code |

---

## 6. Debugging Tips

### 6.1 Enable Debug Mode

1. Open the app and go to **[Mine]** → **[About]**;
2. Tap **[Version Information]** quickly **5 times** (within 3 seconds);
3. Enter **[Debugging Settings]**, turn on **[Do you want to enter debug mode?]**, and save;
4. Go back to **[Debugging Settings]** → **[Log Storage Location]** → **[Log File]** to download or share log files.

> After an issue occurs, exit the app first, then export the log file closest to the issue time. Also provide a description of the symptoms, screenshots/video, phone model and OS version, and glasses firmware version.

### 6.2 Logcat

App logs use `JL_Log` with the business class name as the TAG. Common filter:

```bash
adb logcat -v time -s AIChatManager ChatClient AITranslationImpl RecordFileManager UsbManager OTAManager RcspLinkGuard
```

### 6.3 Troubleshooting Resources

| Scenario | Suggestion |
|----------|------------|
| No response / recognition issues in AI Chat | Check `AIChatManager` and `ChatClient` logs; in debug builds, uplink audio and the matching raw OPUS data can be found under `Android/data/com.jieli.ai.glasses/files/asr_dump/` |
| Device recording import fails | Check `RecordFileManager` / `AIRecordManager` logs; verify the device file is readable and phone storage is sufficient |
| Fake Bluetooth connection / reconnect failure | Check `RcspLinkGuard` / `RCSPController` logs; verify Bluetooth state and the SPP/BLE channel |
| AI authentication failure | Check whether the QR code has expired (7 days) and whether it covers the key segments required by the current feature |
| Firmware update | Check `OTAManager` logs; the link watchdog yields during OTA to avoid interrupting the upgrade with an automatic reconnect |

For more protocol and timing details, see the [project documentation](./code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0/docs/README.md) (Chinese).

---

## 7. Community & Support

### 7.1 Technical Exchange

| Platform | Contact | Status |
|----------|---------|--------|
| **Official Website** | [JieLi Technology](https://www.zh-jieli.com/) | ✅ Active |
| **GitHub Issues** | [Issue Tracker](https://github.com/Jieli-Tech/Android-JL_AI_Glasses/issues) | ✅ Active |

### 7.2 Resource Links

| Resource | Link |
|----------|------|
| 📖 **JieLi Home SDK Development Docs** | [doc.zh-jieli.com](https://doc.zh-jieli.com/Apps/Android/jielihome/en-us/master/index.html) |
| 📖 **JieLi OTA Development Docs** | [doc.zh-jieli.com](https://doc.zh-jieli.com/Apps/Android/ota/en-us/master/index.html) |
| 📄 **Project Documentation** | [docs/README.md](./code/JL_AI_Glasses_V1.0.0_SDK_V4.3.0/docs/README.md) |
| 📚 **SDK / Codec Docs** | [doc/](./doc/) |
| 🐛 **Issue Tracker** | [GitHub Issues](https://github.com/Jieli-Tech/Android-JL_AI_Glasses/issues) |

---

## 8. Version History

| Version | Date | Change Log |
|---------|------|------------|
| 1.0.0 | 2026/11/24 | Initial release:<br />1. Gallery and USB device file import<br />2. Bluetooth device management and glasses control<br />3. Sound effects and volume adjustment<br />4. AI recording<br />5. AI translation<br />6. AI chat (including image understanding)<br />7. User management<br />8. System settings and firmware OTA |

---

## 9. License

This project is licensed under the [Apache License 2.0](./LICENSE).

```
Copyright 2024 Zhuhai JieLi Technology Co., Ltd.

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
<strong>© Zhuhai Jieli Technology Co., Ltd. | Licensed under Apache License 2.0</strong>
</div>
