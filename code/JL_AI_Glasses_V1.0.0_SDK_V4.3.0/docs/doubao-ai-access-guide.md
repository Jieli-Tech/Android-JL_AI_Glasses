# 豆包大模型功能接入说明（杰理 AI 眼镜）

> 本文档面向需要在「杰理 AI 眼镜」App / 工程中接入豆包（火山引擎）大模型能力的开发者与合作方，说明**如何注册账号、开通云服务、各 AI 功能的工作流程**，以及**如何在杰理 AI 眼镜工程中做端到端快速验证**。
>
> 适用工程：`JL_AI_Glasses`（Android，蓝牙连接杰理 AI 眼镜）。
> 更新时间：2026-09-04。

---

## 0. 功能与鉴权总览

本工程使用火山引擎（Volcano Engine）的 **豆包大模型 + 语音技术**能力，共涉及三大 AI 功能，外加贯穿其间的语音合成（TTS）：

| # | 功能 | 主要云能力 | 代码入口（工程内） |
|---|---|---|---|
| 1 | AI 翻译 | 同声传译 AST v2、机器翻译大模型、语音合成 | `tool/ai/doubao/translate/*`、`tool/ai/doubao/tts/*` |
| 2 | AI 录音文件识别 | 大模型语音识别（流式 / 录音文件识别）+ 字幕翻译 | `tool/record/*`、`tool/ai/doubao/recognition/*` |
| 3 | AI 对话 | 火山方舟 LLM（豆包）、流式语音识别、语音合成、图片理解 | `tool/ai/doubao/chat/*`、`tool/ai/doubao/vlm/*` |

工程内所有云端鉴权统一收敛在 `tool/ai/doubao/basic/AiKeys.kt`：运行时**只读取「扫码导入的 AI 鉴权二维码」**（默认有效期 7 天），未扫码或已过期时返回空 Key 并提示重新扫码，**不再回退编译期内置的 Key**（见 [5.2 配置鉴权信息](#52-配置鉴权信息)）。**实际只使用两个 Key：**

| Key | 覆盖能力 | 请求头 | 说明 |
|---|---|---|---|
| **语音侧 API Key**（openspeech） | TTS / ASR / 录音文件识别 / 同声传译 / 文本翻译 | `X-Api-Key` | openspeech 语音接口统一鉴权 |
| **方舟 API Key**（ark） | 大模型对话 / 图片理解 | `Authorization: Bearer <key>` | 火山方舟大模型接口统一鉴权 |

---

## 1. 注册账号

### 1.1 官方链接

| 用途 | 链接 |
|---|---|
| 火山引擎官网 | https://www.volcengine.com/ |
| 火山引擎控制台（注册 / 登录 / 实名认证） | https://console.volcengine.com/ |
| 语音技术（语音合成/识别/翻译）产品页 | https://docs.volcengine.com/docs/6561/1756902?lang=zh |
| 语音技术文档中心 | https://www.volcengine.com/docs/6561 |
| 火山方舟（豆包大模型）产品页 | https://www.volcengine.com/product/ark |
| 火山方舟文档中心 | https://www.volcengine.com/docs/82379 |

> 各云服务的“开通”操作入口位于上述控制台内，开通路径可能随火山引擎控制台版本更新而变化；如页面路径不一致，可直接在控制台顶部搜索框中搜索服务名称（如“语音技术”“火山方舟”）。

### 1.2 注册与实名认证步骤

1. 打开 [火山引擎官网](https://www.volcengine.com/)，点击右上角「注册」，按引导完成账号注册（手机号 / 邮箱均可）。
2. 登录 [火山引擎控制台](https://console.volcengine.com/)。
3. 完成 **实名认证**（个人或企业）。开通语音技术 / 大模型的计费或试用服务通常要求先完成实名认证。
4. 准备支付 / 代金券：部分能力开通后按量计费，火山引擎一般提供免费试用额度，建议先用试用额度做功能验证。

### 1.3 需要准备的两个 Key

> 详细“开通哪些服务”见第 2~4 章各功能小节；此处先说明 Key 的最终形态，便于对照后续步骤。

- **语音侧 API Key**：在火山引擎控制台开通「豆包语音」相关服务后，在语音技术控制台的 **API Key / 应用凭证** 页面创建。
  - 注意：本 Key 采用“资源授权”模式，**开通了哪个服务，Key 才有对应资源的使用权**。若未开通而直接调用，会返回 `403 [resource_id=...] requested resource not granted`。
- **方舟 API Key**：进入 [火山方舟控制台](https://console.volcengine.com/ark)，左侧「API Key 管理」中创建**API Key / 应用凭证** 。需先在方舟开通豆包大模型（见 4.3）。

两个 Key 与工程代码的映射、下发到 App 的方式，见 [第 5 章 · 杰理 AI 眼镜项目快速验证](#5-杰理-ai-眼镜项目快速验证)。

---

## 2. AI 翻译功能

### 2.1 功能简介

AI 翻译把“识别到的一句话”实时翻译为目标语言，并**通过 TTS 语音合成播报 / 下发到眼镜端播放与显示**。工程内翻译支持多条路径（代码见 `tool/ai/doubao/translate/`）：

- **同声传译 v2（AST v2，当前主路径）**：麦克风语音 → AST v2（识别 + 翻译）→ 译文 → TTS 合成播报。
- **语音流翻译 SpeechTranslate（预留兼容）**：走旧版 AK/SK 签名 WebSocket 通道，字段仍保留在鉴权消息中，新工程一般不再使用。
- **机器翻译大模型（文本，HTTP）**：对已产生的文本（例如录音字幕、历史记录）批量翻译。

### 2.2 工作流程（简述）

```mermaid
flowchart LR
    A["眼镜 / 手机麦克风采集语音"] -->|PCM 16k 音频| B["MachineTranslation / SimultaneousTranslationV2"]
    B -->|"AST v2：识别+翻译"| C["译文文本 TranslationResult"]
    C --> D{"本地播报 or 下发眼镜?"}
    D -->|本地| E["TtsManager → TtsStreamPlayer 边合成边播"]
    D -->|下发眼镜| F["流式编码 Opus/JLA → 按包下发眼镜播放/显示"]
    E --> G["翻译记录落库"]
    F --> G
```

关键实现要点（供联调参考）：

- 实时翻译先进入翻译模式（`GlassesFragment` → 选择翻译模式 → 选择语言），随后持续把麦克风音频 `writeAudio()` 送入翻译引擎。
- AST v2 按“句”返回源语言/译文字幕（`TranslationSubtitleEnd`），命中一句即触发 TTS。
- TTS 采用**流式合成（seed-tts-2.0，V3 单向流式 WebSocket）**，边合成边播/边编码下发，降低首句时延（详见 `docs/ai-translation-streaming-flow.md`）。

### 2.3 官方链接

| 用途 | 链接 |
|---|---|
| 语音技术文档中心（含同声传译 / 机器翻译 / 语音合成接口文档） | 同声传译V2: https://docs.volcengine.com/docs/6561/1756902?lang=zh<br />语音合成V3: https://docs.volcengine.com/docs/6561/2528925?lang=zh |
| 语音技术控制台（开通服务、管理 API Key） | https://console.volcengine.com/speech/new/setting/apikeys |
| 语音合成大模型 2.0 音色表（如自定义发音人） | https://www.volcengine.com/docs/6561/1257544 |

### 2.4 需要开通的服务与如何开通

翻译链路实际调用以下 openspeech 资源（`AIConfig.kt` 中可见），需在「语音技术」控制台分别开通，并确保**语音侧 API Key 具备对应资源授权**：

| 云能力 | 调用端点（代码内） | 资源 ID | 开通入口 |
|---|---|---|---|
| 同声传译 AST v2 | `wss://openspeech.bytedance.com/api/v4/ast/v2/translate` | `volc.service_type.10053` | 语音技术控制台 → 开通「同声传译2.0」 |
| 机器翻译大模型 | `POST https://openspeech.bytedance.com/api/v3/machine_translation/matx_translate` | `volc.speech.mt` | 语音技术控制台 → 开通「机器翻译 / 大模型翻译」 |
| 语音合成大模型 | `wss://openspeech.bytedance.com/api/v3/tts/unidirectional/stream` | `seed-tts-2.0` | 语音技术控制台 → 开通「语音合成2.0」 |

开通步骤：

1. 登录语音技术控制台（[console.volcengine.com/speech/new/setting/apikeys](https://console.volcengine.com/speech/new/setting/apikeys)）。
2. 在服务列表中找到上述能力，点击「开通」/「申请试用」，按引导完成（部分能力需审核并发额度）。
3. 开通后回到控制台创建/查看 **API Key**，确认该 Key 已获得对应资源授权。
4. 将语音侧 API Key 填入 App 鉴权信息（见 [5.2 配置鉴权信息](#52-配置鉴权信息)）。

> 联调提示：
> - 未开通资源直接调用会返回 `403 requested resource not granted`（资源 ID 见错误信息）。
> - 音色必须使用 seed-tts-2.0 配套的 2.0 音色（国内版 `*_uranus_bigtts`）。若误配 1.0 音色（`*_mars_bigtts` 等），会返回错误帧 `55000000 resource ID is mismatched with speaker related resource`；本套语音 Key 若未开通 1.0 语音合成，使用 `seed-tts-1.0` 会直接握手 403。

---

## 3. AI 录音文件识别功能

### 3.1 功能简介

AI 录音文件识别把眼镜端录制的**录音文件**转写成文字字幕，并支持对字幕进一步翻译。对应工程代码：

- 录音/识别业务封装：`tool/record/*`（`AIRecordManager`、`AIRecordRecognitionImpl` 等）。
- 云端识别客户端：`tool/ai/doubao/recognition/*`。

工程支持三种识别模式（`AIRecordRecognitionImpl.RecognitionMode`）：

1. `DOUBAO_STREAM_RECOGNITION`：**豆包流式语音识别（当前录音文件默认路径）**——把解码后的音频文件按流式分块送入识别 WebSocket，服务端回推逐句字幕。
2. `DOUBAO_FILE_RECOGNITION`：**豆包录音文件识别（AUC 离线模式，代码已具备/预留）**——先上传音频获取 URL，再提交离线识别任务并轮询结果。
3. `IFLYTEK_FILE_RECOGNITION`：讯飞录音文件识别（预留给定制方案）。

> 说明：目前 App 对眼镜录音文件走 **模式 1（流式识别）**，把文件解码成 16k/16bit/单声道音频后流式上送，避免先上传文件的复杂度；`AudioFileRecognition`（AUC 离线识别）也已实现好 submit/query，适合后续需要“传 URL 离线转写”的场景。

### 3.2 工作流程（简述）

```mermaid
flowchart LR
    A["眼镜端录音"] -->|文件传输/同步到手机| B["录音文件（自有格式）"]
    B --> C["AudioDecoder 解码<br/>→ 16k 16bit 单声道 PCM/WAV"]
    C --> D["AudioStreamRecognition<br/>流式语音识别 seedasr"]
    D -->|逐句结果| E["字幕列表 SubtitleInfo"]
    E --> F{"需要字幕翻译?"}
    F -->|是| G["机器翻译大模型 / 字幕翻译"]
    F -->|否| H["上屏展示 + 字幕/识别记录落库"]
    G --> H
```

关键实现要点：

- 录音识别任务经 `AIRecordManager.transcribeAudio()` 排队 FIFO 串行执行，防止并发占用。
- 流式识别回调会把豆包返回的原始 JSON 解析为统一字幕列表（`SubtitleUtil.parseDouBaoStreamRawJsonToSubtitleList`），上层不感知云协议差异。
- 字幕翻译复用文本翻译/字幕翻译通道（`tool/record/impl/AIRecordTranslateImpl.java`）。

### 3.3 官方链接

| 用途 | 链接 |
|---|---|
| 语音技术文档中心（语音识别接口文档） | 语音识别: https://docs.volcengine.com/docs/6561/2628951?lang=zh |
| 语音技术控制台（开通语音识别） | https://console.volcengine.com/speech/new/setting/apikeys |

### 3.4 需要开通的服务与如何开通

录音文件识别链路使用的 openspeech 资源：

| 云能力 | 调用端点（代码内） | 资源 ID | 当前用途 |
|---|---|---|---|
| 流式语音识别（大模型） | `wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_nostream` | `volc.seedasr.sauc.duration` | 录音文件识别默认路径 |
| 录音文件识别（离线 AUC） | `POST /api/v3/auc/bigmodel/submit`、`/api/v3/auc/bigmodel/query` | `volc.seedasr.auc` | 预留 / 后续“上传 URL 离线转写” |

开通步骤：

1. 在语音技术控制台找到「语音识别（大模型 / 流式识别）」，点击开通/申请试用。
2. 确认语音侧 API Key 已获得 `volc.seedasr.*` 资源授权（流式识别 + 录音文件识别）。
3. 将语音侧 API Key 填入 App 鉴权信息（同 [5.2 配置鉴权信息](#52-配置鉴权信息)）。

> 如需对录音字幕做“字幕翻译”，该能力走机器翻译大模型，开通方式见 [2.4 需要开通的服务与如何开通](#24-需要开通的服务与如何开通)。

---

## 4. AI 对话功能

### 4.1 功能简介

AI 对话是 App 侧的“豆包助手”客户端，支持：

- **语音对话**：用户说话 → 流式语音识别成文本 → 送入火山方舟豆包 LLM 生成回答 → 回答经 TTS 流式合成并播报/下发。
- **图片理解（多模态）**：拍照/相册图片 → Base64 或 URL 送入豆包多模态模型 → 返回对图片的理解文本（同样可 TTS）。
- **Function Calling**：LLM 按需调用内置工具（`tool/ai/doubao/chat/fc/*`），再综合工具结果作答。
- **对话记录落库**：用户问题、助手回答、图片结果均按会话持久化（`ChatRepository`）。

核心编排器：`tool/ai/doubao/chat/ChatClient.kt`（完整流程图见 `docs/chat-client-flow.md`）。

### 4.2 工作流程（简述）

**语音对话主流程：**

```mermaid
flowchart LR
    A["用户说话"] -->|PCM 音频| B["ASR 流式识别<br/>volc.seedasr.sauc.duration"]
    B -->|最终文本| C["拼装 messages 历史"]
    C --> D["方舟豆包 LLM 流式生成<br/>(chat/completions)"]
    D --> E{"需要 Function Calling?"}
    E -->|是| F["执行工具 → 回填结果 → 再问一轮 LLM"]
    E -->|否| G["回答文本"]
    F --> G
    G --> H["TTS 流式合成<br/>seed-tts-2.0"]
    G --> I["回答上屏 + 落库"]
    H --> J["边合成边播报 / 下发眼镜"]
```

**图片理解流程：**

```mermaid
flowchart LR
    A["拍照 / 选图"] -->|Base64 / URL| B["豆包多模态模型（方舟 chat/completions）"]
    B --> C["图片理解文本"]
    C --> D["上屏 + 落库"]
    C --> E["可选 TTS 播报"]
```

### 4.3 官方链接

| 用途 | 链接 |
|---|---|
| 火山方舟控制台（开通豆包大模型、创建 API Key） | https://console.volcengine.com/ark<br />https://console.volcengine.com/ark/region:cn-beijing/apiKey |
| 火山方舟文档中心（Chat API / 多模态 / 开通模型） | https://www.volcengine.com/docs/82379 |
| 语音技术控制台（AI 对话的 ASR/TTS 能力，同翻译） | https://console.volcengine.com/speech/new/setting/apikeys |

### 4.4 需要开通的服务与如何开通

AI 对话同时依赖“火山方舟（大模型）”和“语音技术（ASR/TTS）”两类服务：

| 云能力 | 调用端点（代码内） | Key / 模型 | 开通入口 |
|---|---|---|---|
| 豆包大模型对话 | `POST https://ark.cn-beijing.volces.com/api/v3/chat/completions` | 方舟 Key（Bearer）+ 模型 ID（默认 `doubao-seed-2-0-mini-260428`） | 火山方舟控制台 → 开通豆包大模型 → 创建 API Key |
| 图片理解（多模态） | 同上 chat/completions（image_url 传图） | 方舟 Key + 多模态模型 | 同上 |
| 流式语音识别（ASR） | `wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_nostream` | 语音侧 Key（`X-Api-Key`），资源 `volc.seedasr.sauc.duration` | 语音技术控制台开通语音识别 |
| 语音合成（TTS） | `wss://openspeech.bytedance.com/api/v3/tts/unidirectional/stream` | 语音侧 Key，资源 `seed-tts-2.0` | 语音技术控制台开通语音合成 |

开通步骤：

1. 进入 [火山方舟控制台](https://console.volcengine.com/ark)。
2. 在「模型 / 开通管理」中开通本次要用到的豆包模型（对话 + 多模态图片理解各一个）。
3. 在「API Key 管理」中创建方舟 API Key（请求时作为 `Authorization: Bearer <key>`）。
4. 语音侧（ASR / TTS）按 [2.4](#24-需要开通的服务与如何开通) 在语音技术控制台开通即可（可共用同一语音侧 Key）。
5. 将**方舟 Key 与语音侧 Key**一并填入 App 鉴权信息（见 [5.2](#52-配置鉴权信息)）。

> 注意：
> - 工程默认模型 ID 配置在 `AIConfig.ARK_DEFAULT_MODEL`；若在方舟控制台使用的是自定义推理接入点（endpoint），需对应修改该常量或下发的配置。
> - AI 对话默认发音人/性别跟随 `AssistantVoice` 设置（默认女声），切换后下一句生效。

---

## 5. 杰理 AI 眼镜项目快速验证

本章说明拿到工程后，**用自己开通好的火山 Key，在真机上端到端跑通三大 AI 功能**的步骤。

### 5.1 前置条件

| 项 | 说明 |
|---|---|
| 硬件 | 杰理 AI 眼镜一副（支持 AI 翻译/录音/AI 对话的固件）、Android 手机 |
| 软件 | `JL_AI_Glasses` 工程（dev_zzc 分支）；Android Studio 构建 |
| 云端账号 | 已按第 1~4 章注册账号并开通：语音合成、语音识别、同声传译、机器翻译、火山方舟豆包模型 |
| 两个 Key | 语音侧 API Key、方舟 API Key |

> 编译提示：本工程依赖以 **Java 21** 编译的 `libaums` 库，需使用 JDK 21 做 kapt/编译，否则 `:app:kaptDebugKotlin` 会报 `UsbFile` 版本错误。本机可用的 JDK 21 参考路径 `C:/Program Files/Java/jdk-21`，构建时显式设置 `JAVA_HOME`。

### 5.2 配置鉴权信息

#### 5.2.1 鉴权机制说明

- App 的 AI 鉴权信息以 **AI 鉴权二维码** 为载体：App 内扫码导入，默认有效期 7 天，过期后需重新扫码。
- **local.properties 说明**：`local.properties` 用于本机 SDK 路径等私有配置，**外发工程不携带**。当前版本的豆包 Key 不再从 `local.properties` 注入，必须通过扫码导入。

#### 5.2.2 客户可选的四条接入路径

| # | 接入路径 | 说明 | 是否需重新编译 |
|---|---|---|---|
| ① | 使用我司官方二维码 | 杰理官方签发的演示 / 测试二维码，App 扫码导入即可使用（二维码内含真实 Key，请勿外传） | 否 |
| ② | 自备火山 Key，由我司生成加密二维码 | 客户用自己的火山引擎账号开通服务后，把 **语音侧 Key + 方舟 Key** 提供给杰理对接人，由我司生成「加密 AI 鉴权二维码」返回，App 扫码导入（适合不改代码、用自己的账号独立计费的客户） | 否 |
| ③ | 修改源码填入自己的 Key | 客户基于开源代码，在源码 Key 配置处填入自己的语音侧 Key 与方舟 Key，重新编译 | 是 |
| ④ | 新建 local.properties 填入自己的 Key | 客户在工程根目录自行创建 `local.properties`，写入自己的 Key（格式见下），构建时注入后重新编译 | 是 |

> 说明：
> - 路径 ③ 与 ④ 为历史版本支持的编译期内置方式；**当前版本不再读取编译期内置 Key**，未扫码时 `AiKeys.speech()` / `AiKeys.ark()` 返回空串并提示扫码。
> - 若客户打开**实时翻译（同声传译）入口**时提示 “Missing AI translation authorization”，说明该入口要求“已扫码导入的有效鉴权信息”；请使用路径 ①/② 由我司生成二维码，或按 5.5 排查。
> - 两个 Key 的能力分工：**语音侧 Key** → AI 翻译 / 录音文件识别（ASR）/ 语音合成（TTS）等 openspeech 接口；**方舟 Key** → AI 对话 / 图片理解（请求头 `Authorization: Bearer`）。
> - 代码统一读取入口：`tool/ai/doubao/basic/AiKeys.kt`（`AiKeys.speech()` / `AiKeys.ark()`）。

**方式④ 的 local.properties 写入格式（仅历史版本支持，当前版本不再读取）：**

```properties
doubao.translate.api_key=<语音侧 API Key>
doubao.ark.api_key=<方舟 API Key>
```

> 注：`local.properties` 中其余字段（`doubao.translate.access_key_id/secret_access_key`、`doubao.tts.*` 等）为旧版 AK/SK 鉴权预留。当前版本统一走扫码导入，以上编译期字段不再生效。

### 5.3 编译安装

```bash
export JAVA_HOME="C:/Program Files/Java/jdk-21"
./gradlew :app:installDebug --console=plain
```

> 注：外发工程**不携带 `local.properties`**。若客户采用 5.2 方式④，请先在工程根目录新建 `local.properties` 并填入自己的 Key 再编译；鉴权信息的完整配置方式见 [5.2 配置鉴权信息](#52-配置鉴权信息)。

### 5.4 验证用例

#### 用例 1：AI 翻译

| 步骤 | 操作 | 预期结果 |
|---|---|---|
| 1 | App 连接眼镜，进入实时翻译入口（主界面选择翻译模式 → 选择语言） | 无“缺鉴权”提示，进入翻译模式 |
| 2 | 对准眼镜/手机说一句源语言 | 手机端出现识别文本与译文 |
| 3 | 等待 1~2 秒 | 眼镜端/外放听到译文语音，眼镜屏（如有）显示译文；翻译记录生成 |

> 说明：若音频走眼镜下发，译文语音经流式编码（Opus/JLA）下发设备，接收即播放。

#### 用例 2：AI 录音文件识别

| 步骤 | 操作 | 预期结果 |
|---|---|---|
| 1 | App 进入「AI 功能区 → AI 录音」 | 进入录音列表 |
| 2 | 开始一次录音（可佩戴眼镜录制一段语音），结束后同步/保存到手机 | 生成一条录音文件 |
| 3 | 打开该录音详情，点击「识别 / 转写」 | 等待识别完成，出现逐句字幕文本 |
| 4 | （可选）点击「字幕翻译」 | 字幕追加目标语言译文 |

#### 用例 3：AI 对话

| 步骤 | 操作 | 预期结果 |
|---|---|---|
| 1 | App 进入「AI 功能区 → AI 对话」 | 进入对话页 |
| 2 | 按对话页提示开始说话（佩戴眼镜或使用手机麦克风） | 先显示识别文本，随后出现豆包流式回答，并以 TTS 播报（说话间可打断） |
| 3 | 点击“图片理解”，选一张图片并输入提示词 | 返回对图片的描述/回答文本（可 TTS 播报） |
| 4 | 回到历史记录 | 该会话的用户问题与助手回答均已落库 |

### 5.5 常见问题排查

| 现象 | 原因 / 处理 |
|---|---|
| 提示 “Missing AI translation authorization” | App 内尚无鉴权二维码信息，按 [5.2 配置鉴权信息](#52-配置鉴权信息) 扫码导入 |
| 提示 “AI authorization has expired” | 鉴权有效期（默认 7 天）已过，重新向后台申请并扫码 |
| 调用报错 “Missing … API Key” | App 取到的 Key 为空：确认后台签发的二维码已同时包含**语音侧 Key** 与**方舟 Key**，且未过期 |
| 握手/请求返回 `403 … requested resource not granted` | 该语音侧 Key 未开通对应资源（如 `seed-tts-2.0`、`volc.seedasr.*`、`volc.speech.mt`、`volc.service_type.10053`），按第 2~4 章到语音技术控制台开通对应服务 |
| TTS 返回错误帧 `55000000 resource ID is mismatched…` | 使用了模型 1.0 音色（`*_mars/moon/wvae_bigtts`）却请求 `seed-tts-2.0`；改用 2.0 音色（`*_uranus_bigtts`） |
| AI 对话无回答/回答失败 | 确认方舟 Key 有效且已开通对应豆包模型；<br />多模态请求需使用支持图片输入的模型；<br />检查方舟控制台模型 ID/接入点与 `AIConfig.ARK_DEFAULT_MODEL` 一致 |
| 翻译到文本却无语音 | 检查是否开通语音合成且 Key 有 `seed-tts-2.0` 授权；查看翻译模式是否启用了播报/下发路由 |

---

## 附：云端调用端点与资源速查

| 功能 | 方法 | 端点 | 资源 ID / Key |
|---|---|---|---|
| 语音合成 TTS | WS 单向流式 | `wss://openspeech.bytedance.com/api/v3/tts/unidirectional/stream` | `seed-tts-2.0`（语音侧 Key） |
| 同声传译 AST v2 | WS | `wss://openspeech.bytedance.com/api/v4/ast/v2/translate` | `volc.service_type.10053` |
| 机器翻译大模型 | HTTP POST | `https://openspeech.bytedance.com/api/v3/machine_translation/matx_translate` | `volc.speech.mt` |
| 流式语音识别 | WS | `wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_nostream` | `volc.seedasr.sauc.duration` |
| 录音文件识别（离线） | HTTP POST + 轮询 | `https://openspeech.bytedance.com/api/v3/auc/bigmodel/submit` `/query` | `volc.seedasr.auc` |
| 豆包大模型对话/图片 | HTTP POST | `https://ark.cn-beijing.volces.com/api/v3/chat/completions` | 方舟 Key（`Bearer`）+ 豆包模型 ID |

