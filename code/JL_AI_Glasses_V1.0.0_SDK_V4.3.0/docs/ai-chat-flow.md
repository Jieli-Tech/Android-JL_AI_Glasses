# AI 对话：设备端交互与状态时序说明

> **读者**：设备端固件、各平台 SDK 实现方（Android / iOS）
> **视角**：设备端（**DEVICE**）↔ 手机端 SDK（**SDK**）↔ 云端服务（**SERVER**）
> **范围**：只描述**跨平台的接口契约与状态时序**，不涉及具体平台的类名、线程模型与文件结构。

**目录**

| 章节 | 内容 |
|---|---|
| [一、角色与职责边界](#roles) | DEVICE / SDK / SERVER 分工、两条交互路径对照 |
| [二、SDK ↔ 设备 协议接口](#protocol) | [命令总览](#protocol_commands) · [进入对话模式](#enter_chat_mode) · [状态通知](#chat_state_notify) · [上行音频](#uplink_audio) · [端点检测 VAD](#vad_endpoint) · [下行大数据](#downlink_big_data) · [退出与原因码](#exit_reason) |
| [三、设备状态定义与 SDK 阶段映射](#device_state) | [设备状态表](#device_state_table) · [SDK 内部阶段](#sdk_phase) · [行为状态回报](#action_state_sync) · [拍照与模式进出](#photo_modes) |
| [四、状态时序](#state_timing) | [状态迁移图](#state_transition) · [会话建立](#session_setup) · [语音单轮问答](#voice_turn_flow) · [图片理解](#image_flow) · [多轮对话](#multi_turn) · [退出](#exit_flow) |
| [五、云端调用说明](#cloud_calls) | [各阶段调用的能力](#cloud_capability) · [语音处理链路](#server_pipeline) · [关键点](#cloud_key_points) |
| [六、音频格式约定](#audio_format) | OPUS / PCM 格式对照 |
| [七、TTS 播放归属](#tts_playback) | 设备播放 vs 本机播放 |
| [八、超时与看门狗](#timeout_watchdog) | [等待看门狗（★设备端必做）](#watchdog_renew) · [轮次收尾门控](#round_drain_gate) |
| [九、异常与边界](#exceptions) | [关于「打断」](#interrupt) |
| [十、各平台实现方需实现的契约](#checklist) | [设备端](#checklist_device) · [SDK 端](#checklist_sdk) |

---

<a id="roles"></a>

## 一、角色与职责边界

```mermaid
flowchart LR
    DEVICE["<b>DEVICE 设备端</b><br/>麦克风采集 + OPUS 编码<br/>设备端 VAD（主动上报停录）<br/>按键 / 唤醒词触发<br/>TTS 解码播放<br/>状态上报"]
    SDK["<b>SDK 手机端</b><br/>协议收发（0x32 / 0x01 / 0x30）<br/>轮次状态机驱动<br/>本地 VAD（端点双保证之一）<br/>音频编解码桥接<br/>云端编排<br/>文本与 TTS 回下发"]
    SERVER["<b>SERVER 云端</b><br/>ASR 流式语音识别<br/>LLM 对话 + Function Calling<br/>TTS 流式语音合成<br/>（可选）多模态图片理解"]

    DEVICE <-->|"RCSP 协议<br/>0x32 / 0x01 / 0x04 / 0x05 / 0x30"| SDK
    SDK <-->|"云端接口"| SERVER
```

| 环节 | DEVICE | SDK | SERVER |
|---|---|---|---|
| 触发进入对话 | ✅ 本地按键 / 唤醒词 / 拍照 | — | — |
| 拍照取图 | ✅ | — | — |
| 音频采集与编码 | ✅ OPUS 16 kHz | — | — |
| 端点检测（VAD） | ✅ 设备端 VAD（主动停录上报） | ✅ **云端 VAD + 本地 VAD 双保证** | ✅ 云端 VAD（随 ASR 请求下发参数） |
| 协议编解码 | ✅ | ✅ | — |
| 语音识别 | — | ✅ 转发 | ✅ ASR |
| 图片理解 | — | ✅ 转发 | ✅ 多模态理解 |
| 对话生成 / 工具调用 | — | ✅ 编排 | ✅ LLM |
| 语音合成 | — | ✅ 转发 | ✅ TTS |
| 语音播放 | ✅ 下发模式 | ✅ 本机模式 | — |
| **状态上报** | ✅ 唯一来源 | 只读，不回报状态 | — |

**两条交互路径**（共享同一套状态机与会话，由设备的状态通知区分）：

| | 语音路径 | 图片路径 |
|---|---|---|
| 状态序列 | `WAITING → RECORDING → WAITING → (PROCESSING ⇄ WAITING)×N → PLAYING → WAITING` | `CAPTURING → WAITING → UPLOADING → WAITING → PROCESSING → WAITING → PLAYING → WAITING` |
| 云端链路 | ASR → LLM → TTS | 多模态理解 → TTS |
| 详见 | [4.3](#voice_turn_flow) | [4.4](#image_flow) |

> **关键约定：对话由设备端发起，SDK 只做响应。**
> SDK 侧虽然有主动发起接口，但当前版本不启用。设备端不发起，SDK 不会开始任何云端交互。

---

<a id="protocol"></a>

## 二、SDK ↔ 设备 协议接口

<a id="protocol_commands"></a>

### 2.1 命令总览

| 命令字 | op | flag / 子类型 | 方向 | 用途 | ACK |
|---|---|---|---|---|---|
| **0x32** `CMD_AI_OPERATION` | `0x01` | `0x00` GET_AI_CHAT_STATE | SDK → 设备 | 查询当前对话状态 | 是 |
| | | **`0x01` ENTER_AI_CHAT_MODE** | **设备 → SDK** | 进入对话模式（**唯一入口**） | 是 |
| | | **`0x02` EXIT_AI_CHAT_MODE** | 双向 | 退出对话模式 | 是 |
| | | **`0x03` NOTIFY_AI_CHAT_STATE** | **设备 → SDK** | 状态通知 | 否 |
| | | **`0x04` SYNC_ACTION_STATE** | SDK → 设备 | 行为状态同步（**等待看门狗起停**） | 是 |
| **0x01** `CMD_DATA` | — | — | 设备 → SDK | 上行音频数据流 | 否 |
| **0x04** `CMD_RECEIVE_SPEECH_START` | — | — | SDK → 设备 | 请求开始录音 | 是 |
| **0x05** `CMD_RECEIVE_SPEECH_STOP` | — | — | SDK → 设备 | 请求停止录音 | 是 |
| **0x30** `CMD_DATA_TRANSFER` | — | `TYPE_AI_CLOUD_DATA = 3` | SDK → 设备 | 下发识别 / 应答文本 | 是 |
| | | `TYPE_TTS_DATA = 4` | SDK → 设备 | 下发 TTS 语音 | 是 |
| | | *（待定义）* | 设备 → SDK | **图片数据上行**（见 [4.4](#image_flow) 待对齐项） | — |

<a id="enter_chat_mode"></a>

### 2.2 进入对话模式

**设备 → SDK**：`0x32` / `op = 0x01` / `flag = 0x01`

payload 布局（最小 4 字节）：

| 偏移 | 长度 | 字段 | 说明 |
|---|---|---|---|
| 0 | 1 | `sessionID` | 本次会话 ID，**设备生成**，全会话唯一 |
| 1 | 2 | `timeout` | **设备端等待超时（秒）**，见 [八](#timeout_watchdog) |
| 3 | 1 | `cfg` 位域 | bit0 `isNeedSendAsrText`<br/>bit1 `isNeedSendAnswerText`<br/>bit2 `isNeedAnswerTTS`<br/>bit3 `isNeedSendAnswerTTS` |

**SDK → 设备**：`EnterAIChatModeResponse(result, isNeedSendAsrText, isNeedSendAnswerText, isNeedAnswerTTS, isNeedSendAnswerTTS)`

- `result = 0` 表示接受；非 0 表示拒绝（如 SDK 正忙、设备不支持该功能）。
- **回填的 4 个能力位是 SDK 的实际能力**，可能与设备请求不同；**设备应以回填值为准**决定后续行为。

> **能力门禁**：设备需先上报「支持 AI 对话」的功能配置位，SDK 才会接受 ENTER 命令。

<a id="chat_state_notify"></a>

### 2.3 状态通知

**设备 → SDK**：`0x32` / `op = 0x01` / `flag = 0x03`

payload：`sessionID(1B) + state(1B)`

- 无需 SDK 回复。
- SDK 会校验 `sessionID`，**不匹配的通知直接丢弃**（防止上一会话的迟到通知干扰本会话）。
- 状态取值见 [三](#device_state)。

<a id="uplink_audio"></a>

### 2.4 上行音频

**设备 → SDK**：`0x01 CMD_DATA`，裸数据包（非 0x30 大数据帧）。

| 项 | 值 |
|---|---|
| 编码 | **OPUS** |
| 采样率 | **16 kHz** |
| VAD | **设备端 VAD 开启**（作为端点判定的主动上报通道，见 [2.5](#vad_endpoint)） |
| 分包 | 由设备决定，SDK 不做 count 分包判定 |

- SDK 通过 `0x04` / `0x05` 请求录音启停。
- 若设备已自行开麦（如长按按键），SDK 收到「录音已在录制中」的响应时不会失败，继续正常上行。

<a id="vad_endpoint"></a>

### 2.5 端点检测（VAD）约定

端点判定采用 **云端 VAD + 本地 VAD 双保证**：两条通道并行运行，**任一条先判定「说话结束」即触发端点**，SDK 随即停止上行并请求 ASR 返回最终结果。

| 通道 | 位置 | 机制 |
|---|---|---|
| **云端 VAD** | SERVER | SDK 在语音识别请求中下发 VAD 参数（是否启用、首部静音时长、句尾静音时长），由服务端判定说话结束并返回最终结果 |
| **本地 VAD** | SDK | SDK 侧并行跑本地 VAD，独立判定句尾静音 |
| （补充）设备端 VAD | DEVICE | 设备自行判定后停录并上报，SDK 收到后同样收尾本句 |

**双保证的意义**：云端与本地任一方失效或误判，另一方可兜住——避免退化成「等满最大拾音时长才收尾」的固定时长截断。

> **为什么要双保证**：不同云端服务商、不同模型版本对 VAD 参数的支持程度不一——有的会按参数返回端点，有的不返回，需由 SDK 侧下发参数后**按实际行为验证**。
>
> 因此 **SDK 实现方必须保证本地 VAD 独立可用**（不依赖云端 VAD 是否生效），并在接入新的云端服务时重新验证两条通道的实际表现。

**设备端实现要求**

- 按约定格式持续推送音频包，**不要自行按固定时长截断**。
- 若设备端也做 VAD 判定，停录后应上报（见 [4.3](#voice_turn_flow)），SDK 会将其视为本句正常结束。
- 设备端 VAD 不是必需项，但可作为第三条触发通道提升响应速度。

<a id="downlink_big_data"></a>

### 2.6 下行大数据

统一走 `0x30 CMD_DATA_TRANSFER`，帧内含子类型字段。

**文本下发**（子类型 `TYPE_AI_CLOUD_DATA = 3`）

| 偏移 | 长度 | 字段 | 说明 |
|---|---|---|---|
| 0 | 1 | `(type << 4) \| version` | `type`：0 = ASR 文本，1 = 应答文本，2 = 错误文本<br/>`version` = 0 |
| 1 | 1 | `platform` | 平台标识（由 SDK 填充，标识当前接入的云端平台） |
| 2 | 2 | `payloadLen` | 大端 |
| 4 | n | `payload` | UTF-8 文本 |

**TTS 语音下发**（子类型 `TYPE_TTS_DATA = 4`）

| 偏移 | 长度 | 字段 | 说明 |
|---|---|---|---|
| 0 | 1 | `(audioType << 4) \| version` | `audioType`：**2 = OPUS**<br/>`version` = 0 |
| 1 | 2 | `payloadLen` | 大端 |
| 3 | n | `payload` | OPUS 编码的语音数据 |

> ⚠️ 注意两种帧的字段偏移不同（文本帧多了 `platform` 字节）。

**分包与「结束」语义**

| 项 | 约定 |
|---|---|
| TTS 分包 | SDK 侧**流式编码** TTS 音频，按固定片长攒片 —— **首片 200 字节，之后 400 字节**；攒够一片即下发，本句末尾 flush 最后一片 |
| 片长取值依据 | OPUS 编码比例约 **16:1**（640 字节 PCM = 320 采样 = 20ms → **40 字节 OPUS**，即一个编码帧）。200 / 400 均为 40 的整数倍（**5 / 10 帧 = 100ms / 200ms 音频**），且**只在编码帧边界上攒片**，保证**每片都是完整 OPUS 帧**，设备端可直接解码。首片取小值让设备尽快有数据可播，后续取大值减少下发次数 |
| 下发方式 | 逐片 `0x30` 帧，**串行队列**保证顺序；片长取大可以**减少下发次数**，同时因为是边合成边发而不额外增加延时 |
| **无独立结束帧** | 本句结束的语义 = 该句 TTS 全部**片**已下发完毕 + SDK 上报「本轮结束」（见 [4.3](#voice_turn_flow) / [4.4](#image_flow)） |
| 设备侧判定播完 | 由设备自行管理播放队列；播完回到 `STATE_WAITING` 通知 SDK。**设备不必等收齐全部片才开始播**，收到首片即可入队起播 |
| 单片下发失败 | SDK 清空剩余队列并中止整轮，随后退出对话模式 |

<a id="exit_reason"></a>

### 2.7 退出与原因码

**双向**：`0x32` / `op = 0x01` / `flag = 0x02`，payload 带 `reason`。

| reason | 名称 | 场景 |
|---|---|---|
| `0x00` | `REASON_NORMAL` | 正常结束（单轮对话播报完毕） |
| `0x01` | `REASON_TIMEOUT` | **设备端**等待超时（设备在 `ENTER` 时给定的 `timeout` 到期） |
| `0x02` | `REASON_RECORD_FAILED` | 录音失败 |
| `0x03` | `REASON_RESOURCE_LOSS` | 资源丢失 |
| `0x04` | `REASON_NETWORK_EXCEPTION` | 网络异常 |
| `0x05` | `REASON_AUTH_FAILED` | 鉴权失败 |
| `0x06` | `REASON_CLOUD_SERVICE_ERROR` | 云端服务错误 |
| `0x07` | `REASON_SESSION_ID_MISMATCH` | 会话 ID 不匹配 |

**会话结束的两种路径**

| 发起方 | 流程 |
|---|---|
| SDK 主动 | 单轮结束 → 等下发队列排空（本机外放路径由客户端保证 TTS 已播完）→ SDK 发 `EXIT(reason)` → 设备回 `STATE_IDLE` → 会话收尾 |
| 设备主动 | 设备发 `EXIT(reason)` → SDK 停止云端任务 → 设备回 `STATE_IDLE` → 会话收尾 |

> **固件契约（与固件端协商，2026-09-23）**
> - `EXIT` **不暂停**设备正在播放的 TTS 音频：已入队的应答由设备自己播完。
> - **只有 `ENTER` 才暂停**正在播放的 TTS 音频（避免上一轮残留的应答与新会话拾音叠加）。
>
> 因此 SDK 发 `EXIT` 的时机只看「应答是否已交付完」——本机外放路径由客户端保证已播完、设备播放路径最后一包已送出——**不等**设备 `PLAYING → WAITING`。设备上报的 `PLAYING` 不区分音源（手机音乐等无关播放同样会触发），拿它当退出判据会让单轮会话卡死。

---

<a id="device_state"></a>

## 三、设备状态定义与 SDK 阶段映射

<a id="device_state_table"></a>

### 3.1 设备状态（`NOTIFY_AI_CHAT_STATE` 的 state 字段）

| 值 | 状态 | 含义 | 设备应做的 | SDK 收到后的动作 |
|---|---|---|---|---|
| `0x00` | **IDLE** | 空闲 / 会话结束 | 退出对话模式，释放相机、麦克风与播放资源 | 收尾并销毁本会话 |
| `0x01` | **WAITING** | 就绪，可开始新一轮 | 等待 SDK 开麦；或本地直接开麦 | 语音路径：建云端 ASR 连接并请求开麦<br/>图片路径：等设备发起图片上传<br/>收到 SDK 的行为状态同步 `END` 时也回到本状态 |
| `0x02` | **RECORDING** | 正在拾音（**语音路径**） | 持续推送 `0x01` 音频包 | 上行音频，等待端点 |
| `0x03` | **PROCESSING** | **云端处理中 / 数据下发中** | 等待处理或数据接收完成；**等待看门狗已取消，本状态内不计时** | 语音路径：调 ASR / LLM<br/>图片路径：调多模态理解<br/>收到 SDK 的行为状态同步 `START` 时进入本状态 |
| `0x04` | **UPLOADING** | **图片上传中**（**图片路径**） | 传输图片数据 | 接收并缓存图片，用于后续理解 |
| `0x05` | **PLAYING** | 播放 TTS 中 | 解码并播放收到的语音 | 持续下发 TTS 分片 |
| `0x06` | **CAPTURING** | **拍照中**（**图片路径**） | 启动相机、完成拍摄 | 准备接收图片（不建 ASR 连接） |

> **两条路径共享同一套状态机**，状态取值即区分当前处于哪条路径：
> - **语音路径**：`WAITING → RECORDING → WAITING →（PROCESSING ⇄ WAITING）×N → PLAYING → WAITING`
> - **图片路径**：`CAPTURING → WAITING → UPLOADING → WAITING → PROCESSING → WAITING → PLAYING → WAITING`
>
> 其中 `PROCESSING ⇄ WAITING` 的每一次往返对应一段「SDK 下发数据」或「云端处理」，由 `SYNC_ACTION_STATE` 的 START / END 驱动（见 [3.3](#action_state_sync)）。语音路径的完整时序见 [4.3](#voice_turn_flow)，图片路径见 [4.4](#image_flow)。

<a id="sdk_phase"></a>

### 3.2 SDK 内部阶段（设备无需感知，但影响行为）

SDK 内部维护三态，用于决定「收到状态通知时该做什么」：

| 阶段 | 含义 | 进入条件 | 离开条件 |
|---|---|---|---|
| **READY** | 空闲，等设备开启一轮 | 会话建立 / 上一轮结束 | 收到 `WAITING`/`RECORDING` 且云端就绪 |
| **LISTENING** | 已开麦，上行中 | 开麦成功 | 端点判定成立（云端 VAD / 本地 VAD / 设备端 VAD）→ 设备回 `WAITING` |
| **AWAIT_ANSWER** | 已收麦，等云端结果 / 下发中 | 端点触发 | 本轮 TTS 全部下发完毕（收到本轮结束） |

**只有 `WAITING` / `RECORDING` 两个设备状态会驱动 SDK 在语音路径改变阶段**，其余状态由会话层统一处理；图片路径的 `CAPTURING` / `UPLOADING` 只做数据接收与缓存，不改变轮次阶段。

<a id="action_state_sync"></a>

### 3.3 SDK 如何向设备回报「行为状态」

SDK 不上报对话状态（那是设备 → SDK 的单向通知），只下发**行为状态**：既让设备跟随切换 `PROCESSING` / `WAITING`，也用于**控制设备端等待看门狗**（起停，见 [3.3 设备端注意](#action_state_sync) 与 [八](#timeout_watchdog)）。

`0x32` / `op = 0x01` / `flag = 0x04 SYNC_ACTION_STATE`，payload 带：

| 字段 | 取值 |
|---|---|
| `action` | `0x03` = **云端处理中**（协议名 `ACTION_IMAGE_UNDERSTANDING`，AI 对话场景下复用为「大模型处理中」）<br/>`0x01` = 大数据传输中（`ACTION_BIG_DATA_TRANSFER`） |
| `state` | `0x01` = START，`0x00` = END |

SDK 每次开始下发数据、或云端开始处理前，都会先下发一次 `START`；结束后下发 `END`。**设备收到后应相应切换状态**：

| 场景 | action | state | 设备应回传 |
|---|---|---|---|
| 下发识别文本前 / 后 | 大数据传输 | START / END | `STATE_PROCESSING` / `STATE_WAITING` |
| 下发应答文本前 / 后 | 大数据传输 | START / END | `STATE_PROCESSING` / `STATE_WAITING` |
| 下发 TTS 音频前 / 后 | 大数据传输 | START / END | `STATE_PROCESSING` / `STATE_WAITING` |
| 语音：开始 / 结束调用大模型 | 云端处理 | START / END | `STATE_PROCESSING` / `STATE_WAITING` |
| 图片：开始 / 结束多模态理解 | 云端处理 | START / END | `STATE_PROCESSING` / `STATE_WAITING` |

> **设备端注意**
> - 收到 `START` 应**取消（停止）等待看门狗** —— 进入 `PROCESSING` 后设备不再计时。因此**一段云处理只需要开始时那一次 `START`**：
>   SDK 不会在大模型处理过程中反复下发 `START` 续期，处理拖多久都不会被设备自己的等待看门狗打断。
> - `START` / `END` 必须成对：`END` 到达即表示该段已结束、设备回到 `WAITING`，并**重新启动**等待看门狗。
>   所以 `END` 之后必须尽快接上下一次下发（应答文本 / TTS），这期间设备是**在计时**的。

> **SDK 端注意（2026-10-13 追加）**
> `SYNC_ACTION_STATE` 必须**串行下发**：同一条 action 的 `START` 要先于 `END` 被设备受理。
> 设备 `BUSY` 时 RCSP 会按协议重发同一条命令，若 `START` / `END` 各自 fire-and-forget，`START` 的重发
> 可能落到 `END` 之后 —— 设备被推回 `PROCESSING` 且**再没有 `END` 拉它回来**，之后的开麦会被固件拒绝
> （实测连续多轮后 30s 零音频被停滞看门狗强杀）。
> 实现口径：发一条 → 等它的回调（成功或明确失败）→ 才发下一条；**失败（含重发耗尽的
> `SUB_ERR_SEND_TIMEOUT`）视为致命**，按 [2.6](#downlink_big_data)「单片下发失败 → 清空剩余队列并
> 中止整轮」同一条规则退出会话。SDK 侧**不另设单条等待超时** —— RCSP 层保证会出回调，驱动再猜一个
> 超时只会引入「把正常同步误判成失败」的风险（命令超时是可外部配置的，最坏等待还要叠加 BUSY 重试）。

---

<a id="photo_modes"></a>

### 3.4 拍照场景与 AI 对话模式的进出

设备端拍照有**两种语义完全不同的场景**，与 AI 对话模式的进出关系正好相反：

| 场景 | 用途 | 是否需要 AI 对话模式 | 前置动作 |
|---|---|---|---|
| **[普通拍照](#normal_photo)** | 用户单纯拍照（拍照键 / 拍照指令） | **不需要** | 若当前**在** AI 对话模式 → **先退出**，再拍照 |
| **[图片理解拍照](#image_photo)** | 用户提问「这是什么」类问题，需云端识图并播报 | **需要** | 若当前**不在** AI 对话模式 → **先进入**，再拍照 |

**为什么必须这样**

- **普通拍照**：AI 对话模式会占用麦克风与播放通道，SDK 同时在跑云端任务、会话也可能正处在「等云端结果」的窗口（该窗口内设备的 `timeout` 看门狗在计时）。此时拍照会与 TTS 播报、录音抢占资源。所以必须**先退出，并等会话真正收尾（收到 `STATE_IDLE`）**再拍。
- **图片理解拍照**：识图结果需要通过 AI 对话通道回传设备并播报，**没有会话就没有下发与播放的通道**，所以必须**先建立会话**。

<a id="normal_photo"></a>

#### 3.4.1 普通拍照

```mermaid
sequenceDiagram
    autonumber
    participant D as DEVICE
    participant S as SDK

    alt 当前在 AI 对话模式
        D->>S: 0x32 op=1 flag=2 EXIT(REASON_NORMAL)
        S->>S: 停止云端任务、排空下发队列、释放麦克风与播放资源
        D-->>S: 0x32 flag=3 NOTIFY STATE_IDLE
        Note over D: 收到 STATE_IDLE 才表示会话已收尾、资源已释放
        D->>D: 执行拍照
    else 当前不在 AI 对话模式
        D->>D: 直接拍照
    end
```

**设备端注意**

- 必须**等到 `STATE_IDLE`**，而不是发完 `EXIT` 就拍 —— `EXIT` 之后 SDK 还需排空 TTS 下发队列、释放资源，提前拍照会与之抢占资源。
- 若发出 `EXIT` 后长时间未收到 `STATE_IDLE`，SDK 侧有超时兜底会强制收尾（见 [8](#timeout_watchdog)），设备端**不必重发 `EXIT`**。
- 下次要进入 AI 对话模式时需重新发 `ENTER`（`sessionID` 可复用或新建，以设备侧生成为准）。

<a id="image_photo"></a>

#### 3.4.2 图片理解拍照

```mermaid
sequenceDiagram
    autonumber
    participant D as DEVICE
    participant S as SDK

    alt 当前不在 AI 对话模式
        D->>S: 0x32 op=1 flag=1 ENTER<br/>sessionID, timeout, 4 个能力位
        S-->>D: EnterAIChatModeResponse(result, 能力位回填)
        Note over D: 必须等到 result == 0 才能继续
    else 当前已在 AI 对话模式
        Note over D: 复用当前会话，不要重复 ENTER
    end

    D-->>S: 0x32 flag=3 NOTIFY STATE_CAPTURING
    D->>D: 拍照 / 取图
    D-->>S: 0x32 flag=3 NOTIFY STATE_WAITING
    Note over D,S: 之后走图片上传与理解，见 4.4
```

**设备端注意**

- **必须先收到 `result == 0`** 再拍照。`result` 非 0（SDK 正忙 / 设备不支持该功能）时应提示失败，**不要进入 `CAPTURING`**。
- 已在 AI 对话模式时**不要重复发 `ENTER`** —— 同会话内重复 `ENTER` 会被 SDK 拒绝。
- `CAPTURING` 只表示「设备正在拍照」，SDK 收到后**不建云端连接、不请求开麦**。

---

<a id="state_timing"></a>

## 四、状态时序

<a id="state_transition"></a>

### 4.1 状态迁移图

```mermaid
stateDiagram-v2
    [*] --> IDLE
    IDLE --> CAPTURING: ENTER 被接受<br/>(图片理解模式)
    IDLE --> WAITING: ENTER 被接受<br/>(语音模式)
    CAPTURING --> WAITING: 拍照完成
    WAITING --> RECORDING: 设备本地开麦<br/>(按键 / 唤醒词 / VAD 起音)
    RECORDING --> WAITING: ① 端点判定成立<br/>(云端 VAD / 本地 VAD / 设备端 VAD)
    WAITING --> UPLOADING: 读取图片<br/>(图片理解模式)
    UPLOADING --> WAITING: 图片上传完成
    WAITING --> PROCESSING: ②④⑤⑥ 收到 SYNC_ACTION_STATE(START) ——<br/>SDK 开始下发数据 / 云端开始处理
    PROCESSING --> WAITING: 收到 SYNC_ACTION_STATE(END)
    WAITING --> PLAYING: ⑦ 设备检测到 TTS 音频播放
    PLAYING --> WAITING: 播放结束
    WAITING --> IDLE: 设备主动 EXIT(0x02)
    WAITING --> IDLE: 会话正常结束<br/>SDK 发 EXIT(REASON_NORMAL)
    WAITING --> IDLE: 等待看门狗到期<br/>REASON_TIMEOUT(1)<br/>(等云端结果期间没等到 START)
    RECORDING --> IDLE: 录音失败 REASON_RECORD_FAILED(2)
    PROCESSING --> IDLE: 云端异常 EXIT(4/5/6)
    IDLE --> [*]
```

> **状态迁移的两个驱动源**：
> - **设备自身行为**：开麦（→ `RECORDING`）、检测到播放（→ `PLAYING`）、播放结束 / 拍照完成 / 上传完成（→ `WAITING`）、退出（→ `IDLE`）。
> - **SDK 的行为状态同步**：`WAITING ⇄ PROCESSING` 由 `SYNC_ACTION_STATE` 的 START / END 驱动——**SDK 每次开始下发数据或云端开始处理，设备都应转 `PROCESSING`；同步结束后回到 `WAITING`**。同一套 `START` / `END` 还负责起停设备端等待看门狗（见 [8.1](#watchdog_renew)）。

<a id="session_setup"></a>

### 4.2 会话建立

**关键约定：`ENTER` 只做握手与能力协商，不建立任何云端连接。** 与云端的 ASR 连接在设备进入 `WAITING`、准备开始一轮交互时才创建——因为一次对话模式可能只用到图片理解（不需要 ASR），提前建连会造成无谓的资源占用。

```mermaid
sequenceDiagram
    autonumber
    participant D as DEVICE
    participant S as SDK
    participant V as SERVER

    Note over D: 用户按键 / 唤醒词 / 拍照
    D->>S: 0x32 op=1 flag=1 ENTER<br/>sessionID, timeout, 4 个能力位
    S->>S: 校验功能支持 + 忙闲状态
    S-->>D: EnterAIChatModeResponse(result, 能力位回填)
    alt result != 0
        D->>D: 提示失败, 结束
    else result == 0
        Note over S: 仅记录会话配置<br/>不建云端连接、不请求开麦
        alt 图片理解模式
            D-->>S: 0x32 flag=3 NOTIFY STATE_CAPTURING
            D->>D: 拍照 / 取图
            D-->>S: 0x32 flag=3 NOTIFY STATE_WAITING
            Note over D,S: 之后走图片上传与理解，见 4.4
        else 语音模式
            D-->>S: 0x32 flag=3 NOTIFY STATE_WAITING
            Note over S,V: 此刻才建立 ASR 连接
            S->>V: 建立 ASR 连接
            S-->>D: 0x04 请求开始录音
            D->>D: 开麦
            D-->>S: 0x32 flag=3 NOTIFY STATE_RECORDING
            D->>S: 0x01 音频包 (OPUS 16k) 持续上行
        end
    end
```

> **时序要求**
> - 设备可以在 SDK 尚未就绪时上报状态，SDK 会缓存该状态并在就绪后继续。
> - **上行音频必须晚于 ENTER 被接受**。
> - **云端连接按需建立**：语音路径在 `WAITING` 建 ASR 连接；图片理解路径**不建 ASR 连接**，`CAPTURING` 时也不请求开麦。


<a id="voice_turn_flow"></a>

### 4.3 语音单轮问答（完整时序）

**核心机制：SDK 的每一次「行为状态同步」都会驱动设备切换状态。**

| SDK 下发 | 设备回传状态 | 含义 |
|---|---|---|
| `SYNC_ACTION_STATE(大数据传输, START)` | `STATE_PROCESSING` | SDK 开始下发文本 / TTS 数据 |
| `SYNC_ACTION_STATE(大数据传输, END)` | `STATE_WAITING` | 本次下发结束，设备可继续下一轮 |
| `SYNC_ACTION_STATE(云端处理, START)` | `STATE_PROCESSING` | 云端开始处理（LLM / 多模态） |
| `SYNC_ACTION_STATE(云端处理, END)` | `STATE_WAITING` | 云端处理结束 |

> 该同步同时承担**起停设备端等待看门狗**的作用：`START` 取消计时、`END` 回到 `WAITING` 并重新开始计时（见 [八](#timeout_watchdog)）。

```mermaid
sequenceDiagram
    autonumber
    participant D as DEVICE
    participant S as SDK
    participant V as SERVER

    Note over D,S: 已处于 RECORDING，音频持续上行
    loop 每包音频
        D->>S: 0x01 音频包 (OPUS 16k)
        S->>S: 解码 → PCM → 增益 → VAD 端点检测
    end

    rect rgb(240,240,240)
    Note over D,S: ① 端点判定成立
    S->>S: 停止上行、冲最后一块音频
    D-->>S: 0x32 flag=3 NOTIFY STATE_WAITING
    S->>V: 语音识别（末包），取最终识别文本
    V-->>S: 识别结果
    end

    alt ② 有识别文本
        opt 能力位 isNeedSendAsrText（需要下发识别文本）
            S-->>D: 0x32 flag=4 SYNC_ACTION_STATE(大数据传输, START)
            D-->>S: 0x32 flag=3 NOTIFY STATE_PROCESSING
            S-->>D: 0x30 TYPE_AI_CLOUD_DATA / 识别文本
            S-->>D: 0x32 flag=4 SYNC_ACTION_STATE(大数据传输, END)
            D-->>S: 0x32 flag=3 NOTIFY STATE_WAITING
        end
    else ③ 无识别文本
        S-->>D: 下发「没听清，请重说」并提示重试
        Note over D,S: 重试上限 2 次，超过则结束本会话
    end

    rect rgb(240,240,240)
    Note over D,S: ④ 调用大模型
    S-->>D: 0x32 flag=4 SYNC_ACTION_STATE(云端处理, START)
    D-->>S: 0x32 flag=3 NOTIFY STATE_PROCESSING
    S->>V: 对话请求（流式）
    V-->>S: 流式返回应答
    S-->>D: 0x32 flag=4 SYNC_ACTION_STATE(云端处理, END)
    D-->>S: 0x32 flag=3 NOTIFY STATE_WAITING
    end

    opt ⑤ 有应答文本 且 能力位 isNeedSendAnswerText
        S-->>D: 0x32 flag=4 SYNC_ACTION_STATE(大数据传输, START)
        D-->>S: 0x32 flag=3 NOTIFY STATE_PROCESSING
        S-->>D: 0x30 TYPE_AI_CLOUD_DATA / 应答文本
        S-->>D: 0x32 flag=4 SYNC_ACTION_STATE(大数据传输, END)
        D-->>S: 0x32 flag=3 NOTIFY STATE_WAITING
    end

    rect rgb(240,240,240)
    Note over D,S: ⑥ 应答 TTS
    opt 能力位 isNeedAnswerTTS
        S->>V: 流式合成 TTS
        alt 能力位 isNeedSendAnswerTTS（需要下发应答 TTS）
            S->>S: 流式合成 → 流式编码为 OPUS → 攒够一片（首片 200 / 后续 400 字节）即发
            S-->>D: 0x32 flag=4 SYNC_ACTION_STATE(大数据传输, START)
            D-->>S: 0x32 flag=3 NOTIFY STATE_PROCESSING
            S-->>D: 0x30 TYPE_TTS_DATA / OPUS 分片（逐片，边合成边发）
            S-->>D: 0x32 flag=4 SYNC_ACTION_STATE(大数据传输, END)
            D-->>S: 0x32 flag=3 NOTIFY STATE_WAITING
        else 不需要下发（本机播放）
            S->>S: 本机流式播放，不下发任何 TTS 数据
        end
    end
    end

    Note over D: ⑦ 设备检测到音频播放
    D-->>S: 0x32 flag=3 NOTIFY STATE_PLAYING
    Note over D: 播放结束
    D-->>S: 0x32 flag=3 NOTIFY STATE_WAITING

    Note over S: 本轮全部下发完毕，本轮结束
    alt 继续多轮
        Note over S,D: 设备已 WAITING → 直接开始下一轮（见 4.5）
    else 会话结束
        S-->>D: 0x32 flag=2 EXIT(REASON_NORMAL)
        D-->>S: 0x32 flag=3 NOTIFY STATE_IDLE
        S->>S: 会话收尾
    end
```

**分步说明**

| # | 阶段 | SDK 动作 | 设备状态 |
|---|---|---|---|
| ① | 端点判定 | VAD 判停 → 停止上行、冲末包 → 取识别结果 | 上报 `WAITING` |
| ② | 下发识别文本 | **可选**（能力位决定）。下发前同步「大数据传输开始」、下发后同步「结束」 | `PROCESSING` → `WAITING` |
| ③ | 识别为空 | 下发「没听清，请重说」，**重试上限 2 次**，超过则结束会话 | — |
| ④ | 调用大模型 | 同步「云端处理开始 / 结束」（含 Function Calling 循环） | `PROCESSING` → `WAITING` |
| ⑤ | 下发应答文本 | **可选**（能力位决定），同步方式同 ② | `PROCESSING` → `WAITING` |
| ⑥ | 应答 TTS | `isNeedAnswerTTS` 才合成；`isNeedSendAnswerTTS` 才下发——**流式编码、攒片即发**；否则仅本机播放 | 下发时 `PROCESSING` → `WAITING` |
| ⑦ | 设备播放 | 设备自行解码播放 | `PLAYING` → `WAITING` |

> **② / ⑤ / ⑥ 三段共用同一套「大数据传输」同步**：先同步开始 → 设备转 `PROCESSING` → 下发数据 → 同步结束 → 设备回 `WAITING`。设备端可用这一对同步来界定「一段数据接收的起止」。

> **能力位的组合效果**（`isNeedAnswerTTS` / `isNeedSendAnswerTTS`）决定 ⑥ 走哪条分支：只合成不下发时，设备**不会收到任何 TTS 数据**，⑦ 的 `PLAYING` 也不会出现。详见 [七](#tts_playback)。

<a id="image_flow"></a>

### 4.4 图片理解时序

图片理解是一次**「拍 → 传 → 理解 → 播报」**的完整轮次。与语音路径的区别：**不涉及麦克风、不建 ASR 连接**，输入是图片而不是语音。

> **前置条件**：本节只描述「已经进入 AI 对话模式、且设备已拍照」之后的时序。设备如何在「普通拍照」与「图片理解拍照」之间选择、以及拍照前要不要先进/退 AI 对话模式，见 [3.4 拍照场景与 AI 对话模式的进出](#photo_modes)。

设备状态序列（`PROCESSING ⇄ WAITING` 的每次往返同样由 `SYNC_ACTION_STATE` 驱动，规则与 [4.3](#voice_turn_flow) 一致）：

```
ENTER 被接受 → CAPTURING → WAITING → UPLOADING → WAITING → (PROCESSING ⇄ WAITING)×N → PLAYING → WAITING
             └─ 拍照 ─┘          └─ 读取/上传图片 ─┘        └─ 理解 + 下发应答 ─┘
```

```mermaid
sequenceDiagram
    autonumber
    participant D as DEVICE
    participant S as SDK
    participant V as SERVER

    D->>S: 0x32 op=1 flag=1 ENTER
    S-->>D: EnterAIChatModeResponse(result=0, 能力位)

    D-->>S: 0x32 flag=3 NOTIFY STATE_CAPTURING
    D->>D: 启动相机 / 完成拍摄
    D-->>S: 0x32 flag=3 NOTIFY STATE_WAITING

    Note over D,S: 触发读取图片流程
    D-->>S: 0x32 flag=3 NOTIFY STATE_UPLOADING
    D->>S: 图片数据传输
    S->>S: 接收并缓存图片
    D-->>S: 0x32 flag=3 NOTIFY STATE_WAITING

    rect rgb(240,240,240)
    Note over D,S: ① 图片理解
    S-->>D: 0x32 flag=4 SYNC_ACTION_STATE(云端处理, START)
    D-->>S: 0x32 flag=3 NOTIFY STATE_PROCESSING
    S->>V: 多模态理解请求（图片 + 提示词）
    V-->>S: 理解结果文本
    S-->>D: 0x32 flag=4 SYNC_ACTION_STATE(云端处理, END)
    D-->>S: 0x32 flag=3 NOTIFY STATE_WAITING
    end

    opt ② 有应答文本 且 能力位 isNeedSendAnswerText
        S-->>D: 0x32 flag=4 SYNC_ACTION_STATE(大数据传输, START)
        D-->>S: 0x32 flag=3 NOTIFY STATE_PROCESSING
        S-->>D: 0x30 TYPE_AI_CLOUD_DATA / 应答文本
        S-->>D: 0x32 flag=4 SYNC_ACTION_STATE(大数据传输, END)
        D-->>S: 0x32 flag=3 NOTIFY STATE_WAITING
    end

    rect rgb(240,240,240)
    Note over D,S: ③ 应答 TTS
    opt 能力位 isNeedAnswerTTS
        S->>V: 流式合成 TTS
        alt 能力位 isNeedSendAnswerTTS（需要下发应答 TTS）
            S->>S: 流式合成 → 流式编码为 OPUS → 攒够一片（首片 200 / 后续 400 字节）即发
            S-->>D: 0x32 flag=4 SYNC_ACTION_STATE(大数据传输, START)
            D-->>S: 0x32 flag=3 NOTIFY STATE_PROCESSING
            S-->>D: 0x30 TYPE_TTS_DATA / OPUS 数据（逐包）
            S-->>D: 0x32 flag=4 SYNC_ACTION_STATE(大数据传输, END)
            D-->>S: 0x32 flag=3 NOTIFY STATE_WAITING
        else 不需要下发（本机播放）
            S->>S: 本机流式播放，不下发任何 TTS 数据
        end
    end
    end

    Note over D: ④ 设备检测到音频播放
    D-->>S: 0x32 flag=3 NOTIFY STATE_PLAYING
    Note over D: 播放结束
    D-->>S: 0x32 flag=3 NOTIFY STATE_WAITING
```

**与语音路径的对照**

| | 语音路径 | 图片路径 |
|---|---|---|
| 输入 | 设备麦克风音频 | 设备图片数据 |
| 云端连接 | 语音识别连接（`WAITING` 时建立） | 不建语音识别连接；直接走多模态理解 |
| 状态序列 | `WAITING → RECORDING → WAITING →（PROCESSING ⇄ WAITING）×N → PLAYING → WAITING` | `CAPTURING → WAITING → UPLOADING → WAITING →（PROCESSING ⇄ WAITING）×N → PLAYING → WAITING` |
| 端点检测 | 需要（云端 VAD + 本地 VAD 双保证） | 不需要 |
| 云端服务 | ASR → LLM → TTS | 多模态理解 → TTS |
| 看门狗 | 等结果期间计时；收到 `START` 取消、`END` 重启（处理期间无需续期） | 同左（理解耗时同样可能远长于设备 `timeout`） |

> **设备端注意**
> - `CAPTURING` / `UPLOADING` 是**图片路径专用**状态。SDK 在收到 `CAPTURING` 时**不建 ASR 连接、不请求开麦**。
> - 图片传完后**必须回到 `WAITING`**。注意 `PROCESSING` 由 SDK 的 `SYNC_ACTION_STATE(START)` 驱动，语义是「云端处理中 / 数据下发中」，**不是「上传中」**——上传阶段用 `UPLOADING`。
> - 若设备能力位不含 `isNeedSendAnswerTTS`，则不会收到 `TYPE_TTS_DATA`，`PLAYING` 阶段可跳过。
> - 图片理解轮同样适用 [4.5 多轮对话](#multi_turn) 的判定：理解结果末尾的控制标签决定本轮之后**是否继续**。判定为继续时，设备播完应答回 `STATE_WAITING`，SDK 会像语音轮一样**重新请求开麦**（此时输入变成用户语音，即"追问"，`sessionID` 与轮次序号照常沿用）；判定为结束时按单轮收尾发 `EXIT`。设备端无需区分语音轮与图片轮，照常走同一套状态机。

> ⚠️ **待对齐项**：图片数据的上行通道（复用 `0x30` 大数据传输的某个子类型，还是新增命令）**尚未在本协议中定义**，需设备端与各平台 SDK 实现方另行约定后补充到本节。

<a id="multi_turn"></a>

### 4.5 多轮对话

设备与 SDK 各自维护「是否继续」的判定，**两者必须一致**：

| 角色 | 判定依据 | 行为 |
|---|---|---|
| **SDK** | 依据应答内容判定本轮是否需要用户补充信息 | 在「本轮结束」时告知会话层是否继续 |
| **DEVICE** | 收到 SDK 是否继续的信号（通过后续是否发起退出 / 是否开麦） | 若继续，播完 TTS 后回 `STATE_WAITING`；否则 SDK 发 `EXIT` 时回 `STATE_IDLE`（不要求先回 `STATE_WAITING`） |

**多轮流程**：

```
本轮 TTS 播放完毕
  → 设备回 STATE_WAITING
  → SDK 判定继续 → 直接请求开麦（设备回到 RECORDING）
  → 开始下一轮，sessionID 不变
```

**判定规则（SDK 侧）**：
1. **优先**：应答文本末尾携带控制标签 —— `<KEEP>` 表示继续，`<END>` 表示结束（标签由系统提示词约束生成，不会出现在下发设备的文本中）。
2. **兜底**（模型漏输出标签时）：以疑问语气结尾（`?` / `？` / `吗` / `呢`），或句首 / 句内含追问词 → 继续。

> **设备端注意**：控制标签在 SDK 侧会被剥离，**设备收到的文本不包含 `<KEEP>` / `<END>`**。

**单轮 vs 多轮**

- `sessionID` 在整个对话模式期间不变，多轮共享同一会话。
- 每轮有独立的**轮次序号**（从 1 递增），用于记录与统计。
- 单轮结束：SDK 等下发队列排空后主动发 `EXIT(REASON_NORMAL)`。
- 多轮结束：同样由 `EXIT(REASON_NORMAL)` 结束，或由设备 `timeout` / 主动 `EXIT` 结束。

<a id="exit_flow"></a>

### 4.6 退出

```mermaid
sequenceDiagram
    autonumber
    participant D as DEVICE
    participant S as SDK

    alt SDK 主动退出
        S->>S: 本轮结束 且 不继续多轮
        S->>S: 等待下发队列排空（保证 TTS 不截断）
        S-->>D: 0x32 flag=2 EXIT(REASON_NORMAL)
        D->>D: 停止播放 / 释放麦克风
        D-->>S: 0x32 flag=3 NOTIFY STATE_IDLE
    else 设备主动退出
        D-->>S: 0x32 flag=2 EXIT(reason)
        S->>S: 停止云端任务，清空下发队列
        D-->>S: 0x32 flag=3 NOTIFY STATE_IDLE
    else 设备端超时
        Note over D: 等结果期间未收到 SYNC_ACTION_STATE(START)<br/>ENTER 时给定的 timeout 到期
        D-->>S: 0x32 flag=2 EXIT(REASON_TIMEOUT)
        S->>S: 停止云端任务
    end
    S->>S: 会话收尾，释放云端资源
    Note over S: SDK 侧兜底: 发出 EXIT 后若 5s 内未收到 STATE_IDLE<br/>则本地强制收尾，避免会话挂死
```

---

<a id="cloud_calls"></a>

## 五、云端调用说明

> 本节只说明 **SDK 在各个阶段调用了哪一类云端能力、上下行什么内容**。
> 云端服务商与模型可由 SDK 侧替换（替换后需重新验证 [2.5](#vad_endpoint) 的双 VAD 实际行为），具体接口协议、参数名与鉴权方式属于 SDK 内部实现，不在本文范围内。

<a id="cloud_capability"></a>

### 5.1 各阶段调用的能力

| 阶段 | 调用能力 | 交互形态 | 上行内容 | 下行内容 |
|---|---|---|---|---|
| 语音识别 | **ASR** 语音识别 | 流式（边发边收） | PCM 16 kHz 音频分片 | 增量识别文本 + 最终文本 |
| 对话生成 | **LLM** 对话补全 | 流式（增量返回） | 多轮消息历史 + 系统提示词 + 工具定义 | 增量文本 + 结束原因 + 工具调用 |
| 工具执行 | **LLM** Function Calling | 同上 | 工具执行结果回填 | 最终应答文本 |
| 语音合成 | **TTS** 语音合成 | 流式（逐句） | 待合成文本（**按句切分**） | PCM 音频分片 |
| 图片理解（可选） | **多模态理解** | 一次性（非流式） | 图片 + 提示词 | 理解结果文本 |

<a id="server_pipeline"></a>

### 5.2 语音处理链路（SERVER 视角）

> **建立时机**：ASR 连接在设备进入 `WAITING`、准备开始一轮语音交互时才建立；`ENTER` 阶段不建任何云端连接。

```mermaid
flowchart LR
    subgraph DEV["DEVICE"]
        MIC["麦克风"]
        SPK["扬声器"]
    end
    subgraph SDK["SDK"]
        DEC["OPUS 解码"]
        ENC["OPUS 编码"]
        VAD["本地 VAD"]
        SPLIT["按句切分"]
    end
    subgraph SERVER["SERVER"]
        ASR["ASR 流式识别<br/>（含云端 VAD）"]
        LLM["LLM 对话 + FC"]
        TTS["TTS 流式合成"]
    end

    MIC -->|"OPUS 16k"| DEC --> VAD
    DEC -->|"PCM 16k"| ASR
    ASR -->|"识别文本"| LLM
    LLM -->|"应答文本"| SPLIT
    SPLIT -->|"逐句文本"| TTS
    TTS -->|"PCM 分片"| ENC
    LLM -->|"应答文本"| ENC
    ENC -->|"OPUS 分包"| SPK
```

<a id="cloud_key_points"></a>

### 5.3 关键点

| 点 | 说明 |
|---|---|
| **云端连接何时建立** | **按需**：`ENTER` 只做握手与能力协商；语音路径在设备进入 `WAITING` 建 ASR 连接，图片路径不建 ASR |
| **ASR 端点由谁判** | **云端 VAD + 本地 VAD 双保证**（详见 [2.5](#vad_endpoint)）：SDK 随 ASR 请求下发 VAD 参数由服务端判定，同时 SDK 侧并行跑本地 VAD；任一方先判定即触发端点。设备端 VAD 上报停录作为第三条触发通道 |
| **LLM 流式** | 增量返回，SDK 累积后按句切分，句一完整就可以开始 TTS（边生成边合成） |
| **TTS 流式** | 逐句请求、逐句返回 PCM 分片，**不等全文生成完再合成**，降低首包延迟 |
| **边合成边播放** | TTS 返回的分片会立即进入播放队列（本机播放模式），或立即编码下发（设备播放模式） |
| **Function Calling** | LLM 可返回工具调用；工具执行完毕后**再问一次 LLM** 生成自然语言回复。多轮 FC 循环只算一个对话轮次 |
| **图片理解** | 一次性请求（非流式），输入为图片 + 提示词；开始理解前同步一次 `START` 取消设备端等待看门狗（理解耗时远长于 `timeout`，但处理期间不需要反复下发） |
| **控制标签** | 系统提示词要求 LLM 在应答末尾输出 `<KEEP>` / `<END>`；SDK 剥离后再下发设备与落库 |
| **鉴权** | 由 SDK 侧负责云端鉴权，**设备端无需感知**密钥与鉴权方式 |

---

<a id="audio_format"></a>

## 六、音频格式约定

| 环节 | 格式 | 方向 |
|---|---|---|
| 设备麦克风 → SDK | **OPUS** / 16 kHz | 上行 |
| SDK → ASR 服务 | **PCM** / 16 kHz / 16 bit / 单声道 | 上行 |
| TTS 服务 → SDK | **PCM** / 16 kHz / 16 bit / 单声道 | 下行 |
| SDK → 设备 | **OPUS** / 16 kHz | 下行 |

- SDK 需在设备音频与云端音频之间做 **OPUS ↔ PCM 双向转换**。
- SDK 侧会对上行 PCM 做增益补偿后送 ASR（设备侧解码出的 PCM 电平偏低）。

---

<a id="tts_playback"></a>

## 七、TTS 播放归属

设备在 `ENTER` 时通过两个能力位决定 TTS 的处理方式：

| `isNeedAnswerTTS` | `isNeedSendAnswerTTS` | SDK 行为 | 谁播放 |
|---|---|---|---|
| `false` | 任意 | 不合成 TTS | — |
| `true` | `true` | 合成 → 编码 OPUS → **下发设备** | **设备播放** |
| `true` | `false` | 合成 → **本机播放** | SDK 所在手机播放（如 A2DP） |

**设备播放模式**（`isNeedSendAnswerTTS = true`）：

1. SDK **流式合成 + 流式编码** TTS，**攒够一片即下发**（首片 200 字节、之后 400 字节）——不必等整句合成完，降低首片延时。
2. 下发前后用一对「大数据传输」同步包住（见 [4.3](#voice_turn_flow) ⑥）：同步 `START` → 设备转 `PROCESSING`；逐片下发 `TYPE_TTS_DATA`；同步 `END` → 设备回 `WAITING`。
3. 设备收到 `TYPE_TTS_DATA` 后解码入播放队列。
4. 设备**检测到音频开始播放**时上报 `STATE_PLAYING`，播放完毕上报 `STATE_WAITING`。

> **设备端注意**：SDK 判断「本轮是否结束」时，会等 TTS 分片全部下发完毕。设备如果在播放中收到 SDK 的开麦请求，说明时序异常，应上报异常而不是一边播放一边录音。

**本机播放模式**（`isNeedSendAnswerTTS = false`）：SDK 只合成不向设备下发任何 TTS 数据，设备不会收到 `TYPE_TTS_DATA`，也不会进入 `STATE_PLAYING`。

> **播放互斥**：SDK 若同时存在其他语音播放任务（如实时翻译），AI 对话的播报会抢占播放通道。

---

<a id="timeout_watchdog"></a>

## 八、超时与看门狗

| # | 名称 | 值 | 归属 | 说明 |
|---|---|---|---|---|
| 1 | **设备端等待超时 `timeout`** | **设备自行设定**（建议 ≥ 5s） | **设备端** | 设备在 `ENTER` 时把 `timeout` 告知 SDK。设备把音频/图片交出去、**正在等云端结果**期间计时，到期仍未拿到结果 → 设备发 `EXIT(REASON_TIMEOUT)`，整轮作废。计时由 `SYNC_ACTION_STATE` 起停，见 #2 |
| 2 | **行为状态同步（看门狗起停）** | — | SDK → 设备 | **#1 的对策**：SDK 在**开始 / 结束**一段云端处理或数据下发时各下发一次 `SYNC_ACTION_STATE(START / END)`。**收到 `START` → 取消 #1 的计时；收到 `END` → 回到 `WAITING` 并重新开始计时**。一段云处理**只需开始时那一次 `START`**，处理期间不会反复下发 |
| 3 | SDK 轮次停滞看门狗 | 语音轮 30 s；<br/>图片路径 60 s | SDK | 从开麦到本轮结束的超时保护。上行音频每包、下发每包都会重置计时；超时则中止本轮并退出会话。**图片路径**（设备 `CAPTURING`/`UPLOADING` 或上报图片资源起）自动放宽到 60 s —— 拍照 + 蓝牙传图 + 云端识图任一段都可能几十秒；云端还可经 `AIChatCallback.onServiceProcessingStatusChange(start, timeout)` 的 `timeout` 声明本轮预算（>0 用该值，≤0 用默认值），本轮结束时自动回到默认值 |
| 4 | SDK 退出兜底 | 5 s | SDK | 发出 `EXIT` 后若未收到设备 `STATE_IDLE`，本地强制收尾，防止会话挂死 |
| 5 | 端点检测兜底（未开口） | 5 s | SDK | 一声语音都没检测到时收尾，避免长时间占用麦克风 |
| 6 | 端点检测兜底（总时长） | 20 s | SDK | 单轮拾音的计时上限 |

<a id="watchdog_renew"></a>

### 8.1 ★ 设备端必须实现：等待看门狗（由 `SYNC_ACTION_STATE` 起停）

这是**设备端最容易踩的坑**。设备的 `timeout` 兜的是「App / 链路没动静」这类异常，**不是**正常的长耗时：
只要 App 在开始处理时下发过一次 `START`，云端跑多久都不该被这个看门狗打断。

```
设备交出音频/图片、开始等云端结果 → 启动等待看门狗（ENTER 时给定的 timeout）
   │
   │ 收到 SYNC_ACTION_STATE(START) → 取消计时（进入 PROCESSING，处理期间不计时）
   │ 收到 SYNC_ACTION_STATE(END)   → 回到 WAITING，重新开始计时
   │
   └── 一直没等到 START（App 未声明「处理中」）→ 到期 → EXIT(REASON_TIMEOUT)
```

**设备端实现要点**：
- `timeout` 保护的是「设备在等结果、而 App 又没有声明处理中」的窗口，起点由设备自己定义（通常是拾音结束 /
  图片上传完成之后）。
- 收到 `SYNC_ACTION_STATE(START)` → **取消**计时，进入 `PROCESSING`；**一段云处理只需要这一次**，
  App 不会在处理过程中反复续期，设备也不要把「很久没收到 START」当成异常。
- 收到 `END` → 回到 `WAITING`，**重新启动**计时。所以 `END` 之后应尽快接上下一次下发（应答文本 / TTS），
  这中间设备是在计时的。
- 处理完回到 `WAITING` 等用户开口时不计时（那是用户自己的节奏）。
- 进入 `PLAYING` 后不参与 `timeout` 计时（播放时长由设备自己控制）。

<a id="round_drain_gate"></a>

### 8.2 SDK 侧如何保证「不一边录音一边播 TTS」

SDK 的分层门控链路：

```
TTS 全部合成完毕
  → 本机播放模式: 等播放队列播空
  → 设备播放模式: 等 OPUS 编码队列排空（即所有 onTtsData 已下发给设备）
  → 此时才「本轮结束」
  → 设备播放完毕回 STATE_WAITING 后，SDK 才请求开麦开始下一轮
```

**设备端配合要求**：播放完毕应上报 `STATE_WAITING`，SDK 依赖该通知决定何时开下一轮。

**SDK 侧的两处状态门控（2026-10-13 追加）**

| 门控 | 判据 | 等不到时 |
|---|---|---|
| 应答文本下发前 | 设备**已上报** `WAITING`（协议 [4.3](#voice_turn_flow) ④→⑤：云端处理 `END` → 设备回 `WAITING` → 才下发应答文本） | 3s 超时 → 中止本轮 + 退出会话 |
| 请求开麦前 | 设备**已上报** `WAITING`/`RECORDING` | 不开麦，等下一次状态上报 |

两点实现口径：

- 判据必须是**设备实时上报的状态**，不能用设备上报的缓存副本 —— 副本在判定时可能已被后续上报覆盖，
  实测出现过「SDK 以为设备 `WAITING`、设备最后一次真实上报其实是 `PROCESSING`」，据此开麦会被固件拒绝
  （`PROCESSING` 下不受理开麦，命令被 `DEVICE_BUSY` 挡回）。
- 设备处于 `PLAYING` 时不开麦 —— 这正是「TTS 播完回 `WAITING` 再开下一轮」的落点。

---

<a id="exceptions"></a>

## 九、异常与边界

| 场景 | 处理 |
|---|---|
| SDK 正忙时收到 `ENTER` | 回 `result` 非 0（设备应提示并放弃） |
| 设备重复 `ENTER` | 同会话内被拒 |
| `NOTIFY_AI_CHAT_STATE` 的 `sessionID` 与当前会话不符 | SDK **丢弃**该通知 |
| 识别结果为空（`②③`） | SDK 不下发空文本，改为提示「没听清，请重说」并重试，**上限 2 次**；超过则结束本会话 |
| 单包 TTS 下发失败 | SDK 清空剩余下发队列并中止整轮，随后退出会话 |
| 云端本轮失败 | SDK 下发错误 → 退出会话（`REASON_NETWORK_EXCEPTION` / `AUTH_FAILED` / `CLOUD_SERVICE_ERROR`） |
| 设备直接跳到 `STATE_IDLE` | SDK 视为会话结束，不再重复发 `EXIT` |
| 设备在 `WAITING` 就上报 `RECORDING` | SDK 直接进入上行，不重复请求开麦 |
| 设备在 SDK 未就绪前上报 `WAITING` | SDK 缓存状态，就绪后补开麦 |

<a id="interrupt"></a>

### 9.1 关于「打断」

当前版本的语义如下，设备端实现时请注意：

- 设备端**按键打断**的效果是**结束本句拾音**（设备停录 → 上报端点），SDK 会把这当作正常的一句话结束，**继续走 ASR → LLM → TTS**。
- **没有「取消本轮云端请求」的通道**：SDK 不会因设备停录而中止已发出的 ASR / LLM 请求。
- 若要真正「打断并重新提问」，设备需先 `EXIT` 再重新 `ENTER`（可复用或新建 `sessionID`）。

---

<a id="checklist"></a>

## 十、各平台实现方需实现的契约（Checklist）

<a id="checklist_device"></a>

### 设备端

**公共**
- [ ] 上报「支持 AI 对话」的功能配置位
- [ ] 在**每一次状态切换**中都携带正确的 `sessionID`
- [ ] 实现 `ENTER` / `EXIT` / `NOTIFY_STATE` / `SYNC_ACTION_STATE` 的收发与 ACK
- [ ] 生成并维护 `sessionID`，在整个对话模式期间保持不变，且在所有状态通知中携带
- [ ] 实现 `timeout` 看门狗（等云端结果期间计时），**收到 `SYNC_ACTION_STATE(START)` 时取消计时、收到 `END` 时重新开始计时**
- [ ] 解析 `TYPE_AI_CLOUD_DATA`（文本）与 `TYPE_TTS_DATA`（OPUS 语音）两类大数据帧
- [ ] TTS 播放完毕上报 `STATE_WAITING`
- [ ] 会话结束上报 `STATE_IDLE`
- [ ] 在收到 `EXIT` 后释放相机、麦克风与播放资源

**语音路径**
- [ ] OPUS 16 kHz 编码上行，通过 `0x01` 推送音频包
- [ ] 如有设备端 VAD，判停后上报 `STATE_WAITING`；**不要自行按固定时长截断音频**
- [ ] 进入 `WAITING` 后才允许 SDK 建立云端 ASR 连接（`ENTER` 阶段不建连）
- [ ] 收到 `SYNC_ACTION_STATE(START)` 切到 `STATE_PROCESSING`，收到 `END` 切回 `STATE_WAITING`
- [ ] 检测到 TTS 开始播放时上报 `STATE_PLAYING`，播放结束回 `STATE_WAITING`

**拍照与模式进出**（见 [3.4](#photo_modes)）
- [ ] **普通拍照**：若在 AI 对话模式，先发 `EXIT` 并**等到 `STATE_IDLE`** 再拍照；不在则直接拍
- [ ] **图片理解拍照**：若不在 AI 对话模式，先发 `ENTER` 并**等到 `result == 0`** 再拍照；已在则复用会话、不重复 `ENTER`
- [ ] 拍照前上报 `STATE_CAPTURING`，拍完上报 `STATE_WAITING`

**图片路径**
- [ ] `ENTER` 被接受后上报 `STATE_CAPTURING`，拍照完成后上报 `STATE_WAITING`
- [ ] 读取图片时上报 `STATE_UPLOADING`，传输完成后**回到 `STATE_WAITING`**
- [ ] 收到 `SYNC_ACTION_STATE(START)` 切到 `STATE_PROCESSING`，收到 `END` 切回 `STATE_WAITING`（理解与下发应答各算一次）

<a id="checklist_sdk"></a>

### SDK 端（各平台）

- [ ] 实现 `0x32` 各 flag 的编解码与 ACK
- [ ] 实现轮次状态机（READY / LISTENING / AWAIT_ANSWER）
- [ ] OPUS ↔ PCM 双向转换
- [ ] 接入 ASR / LLM / TTS，三者均为流式
- [ ] 实现本地 VAD（端点双保证之一，**必须可用**，不能依赖云端 VAD 单独工作）与增益补偿
- [ ] TTS 流式编码、按 40 字节帧边界攒片（首片 200 / 后续 400 字节），串行下发
- [ ] 实现「本轮结束」门控：TTS 全部下发完毕后才能请求开下一轮
- [ ] 在**开始 / 结束**调用大模型时各下发一次 `SYNC_ACTION_STATE`（`START` 即取消设备端等待看门狗，处理期间**不需要**反复下发）
- [ ] 实现会话超时兜底与退出兜底
- [ ] 多轮判定（控制标签 + 关键词兜底），并剥离标签后再下发设备
