# ChatClient 流程图

> 对应代码：`app/src/main/java/com/jieli/ai/glasses/tool/ai/doubao/chat/ChatClient.kt`
> 更新说明：本文档随 ChatClient 演进持续更新，供 review 使用。

## 一、总体结构：两种启动方式 + 阶段状态机

```mermaid
flowchart TD
    subgraph 启动方式
        A1["start(callback)"] --> A2["ASR → LLM → FC → LLM → finish"]
        B1["startImageUnderstanding(images, prompt, cb)"] --> B2["IMAGE_UNDERSTANDING → finish"]
    end

    subgraph 阶段状态机 phase
        S0["IDLE=0"]
        S1["ASR=1"]
        S2["LLM=2"]
        S3["FC=3"]
        S4["ANSWERED=4"]
        S5["IMAGE=5"]
    end

    A2 --> S1 --> S2 --> S3 --> S4 --> S0
    B2 --> S5 --> S0
```

阶段切换统一走 `enterPhase(newPhase, name)`，打印「阶段耗时 + 累计耗时」。

---

## 二、语音主流程 `start()`

```mermaid
flowchart TD
    ST["start(cb)"] --> R{released?}
    R -- 是 --> R1["onStop(OP_FAILED)"]
    R -- 否 --> W{isWorking?}
    W -- 是 --> W1["onStop(IN_PROGRESS)"]
    W -- 否 --> RESET["重置 state/phase/ttsCancelled/<br/>fcCalls/fcResults/turnStartTime"]
    RESET --> K{asrApiKey / arkApiKey 空?}
    K -- 是 --> K1["finishTurn(参数错误)"]
    K -- 否 --> PROMPT["addSystemPromptIfNeeded()"]
    PROMPT --> LISTEN["listening=true, state=WORKING<br/>enterPhase(ASR), onStart()"]
    LISTEN --> ASR["asr.start()"]

    ASR --> AUD["writeAudio(data) 循环"]
    AUD --> AUD1["asr.sendAudio(data,false)"]
    AUD --> VAD{useClientVad?}
    VAD -- 是 --> VAD1["handleClientVad()<br/>静音超时→triggerEndpoint"]
    VAD -- 否 --> VAD2["finishAudio(data)"]
    VAD1 --> EP["asr.sendAudio(last,true)"]
    VAD2 --> EP

    EP --> FIN["asrCallback.onRecognitionResult(final)"]
    FIN --> FIN1{text 为空?}
    FIN1 -- 是 --> FB["handleAnswerFailed()"]
    FIN1 -- 否 --> SAVEU["messages.add(user)<br/>🔴saveUserRecord(text)"]
    SAVEU --> LLM["enterPhase(LLM) → runLlmTurn()"]
    LLM --> LLCB["llmCallback 流式回调"]
    LLCB --> FC{有 toolCalls?}
    FC -- 否 --> FINAL["handleFinalAnswer()"]
    FC -- 是 --> FCSUB["进入 FC 子流程 (见第三节)"]
```

`asrCallback.onError/onStop` → `finishTurn(code, msg)`。

---

## 三、Function Calling 子流程

```mermaid
flowchart TD
    F1["llmCallback.onFinish 返回 toolCalls"] --> F2["enterPhase(FC)<br/>pendingToolCalls=toolCalls<br/>pendingAssistantMessage=assistant(content,toolCalls)"]
    F2 --> F3["llmCallback.onStop(ERR_NONE)<br/>→ executeToolsAndContinue(toolCalls)"]
    F3 --> F4["messages.add(assistant 含 tool_calls)"]
    F4 --> F5["遍历 toolCall: executeTool()"]
    F5 --> F6["messages.add(tool)<br/>🔴fcCalls.add / fcResults.add"]
    F6 --> F7{result.isFinal?}
    F7 -- 是 --> F8["finalResult=result (取首个)"]
    F8 --> F9{遍历完, finalResult!=null?}
    F7 -- 否 --> F9
    F9 -- 是 --> F10["handleToolFinalAnswer()"]
    F9 -- 否 --> F11["runLlmTurn() 再问一轮 LLM<br/>(phase 保持 FC)"]
    F11 --> F1
```

`handleToolFinalAnswer`：空内容→兜底；否则 `saveAssistantRecord` + `onAnswer` + `finishTurn(ERR_NONE)` + TTS。

**落库字段与回填模型的内容可以不同**：`fcResults`（→ `buildFcResult()` → `ChatRecord.fcResult`）取 `ChatToolResult.fcResult ?: content`；回给模型的 `ChatMessage.tool(...)` 恒用 `content`。拍照识图就是这么用的（`content`=识图答案给人听，`fcResult`=`{"success","imagePath","imageResult"}` 给记录列表与删图逻辑）。

**成败都走「直接播报」**：`ChatToolResult.failure(code, message)` 也是 `isFinal=true` —— `content` 就是那句失败话术（直接 TTS），错误码与 JSON 只进 `fcResult` 落库；成功侧对应的构造器是 `ChatToolResult.successFinal(message, data)`。**凡是 isFinal 的结果都必须带结构化 `fcResult`**（`{"success":true,"data":{…}}` / `{"success":false,"error","message"}`），否则记录里会退化成一句 `content`、复盘时分不出成功失败。所以工具里凡是交给 `failure(...)` 的 `message` 都必须是能念出来的口语短句，而不是内部错误描述。

**工具可以阻塞**：`executeTool()` 跑在 ChatLlm 的工作线程上，`take_photo` 会在这里等设备回图 + 云端识图（拍照 40s + 识图 15s，见 `DefaultToolHandler`），期间 `phase=PHASE_FC`。因此工具体必须自带超时；慢路径还要在下发命令前放宽 SDK 轮次看门狗（`onServiceProcessingStatusChange(START, timeout)`，图片路径默认已放宽到 60s）。会话若在工具阻塞期间被拆除（`ChatClient.release`），`executeToolsAndContinue` 的 `released` 守卫会终止 FC 循环，不再发起下一轮；`releasePendingPhoto` 会立刻放行还在等图的工具线程。

---

## 四、图片理解流程 `startImageUnderstanding()`

```mermaid
flowchart TD
    I1["startImageUnderstanding(images, prompt, cb)"] --> I2["released / isWorking / images空 /<br/>prompt空 / arkApiKey空 校验"]
    I2 --> I3["重置 state, state=WORKING<br/>enterPhase(IMAGE), onStart()"]
    I3 --> I4["🔴saveUserRecord(prompt)  ← 复用设备会话ID/轮次ID"]
    I4 --> I5["imageUnderstanding.start(param, callback)"]
    I5 --> I6["onResult: 成功"]
    I6 --> I7["🔴saveImageAssistantRecord(images, result)<br/>fcResult={success,imagePath,imageResult}"]
    I7 --> I8["onAnswer(result)  ← 主线程"]
    I8 --> I9{needTts?}
    I9 -- 是 --> I10["ttsExecutor: synthesizeAndDeliver(content)"]
    I5 --> I11["onStop(code)"]
    I11 --> I12{code==ERR_NONE?}
    I12 -- 否 --> I13["handleAnswerFailed(code,msg)  ← 兜底"]
    I12 -- 是 --> I14["finishTurn(ERR_NONE)"]
```

---

## 五、TTS 子流程（流式：边合成边播放）

```mermaid
flowchart TD
    T1["synthesizeAndDeliver(text)<br/>(ttsExecutor 单线程, 合成串行)"] --> T2["创建 Sentence"]
    T2 --> T3{playTts?}
    T3 -- 是 --> T4["streamPlayer.enqueue(sentence)"]
    T3 -- 否 --> T5["仅回调 PCM, 不入播放队列"]
    T4 --> T6["buildTtsRequest → tts.start(callback)"]
    T5 --> T6
    T6 --> T7["callback(ws 线程): STATE_WORKING<br/>sentence.putChunk(pcm) 分片播放"]
    T7 --> T8["latch.await(30s) 等合成完成<br/>(STATE_STOP 才 countDown)"]
    T8 --> T9{成功? (code==ERR_NONE && !ttsCancelled && !timedOut)}
    T9 -- 否 --> T10["sentence.finish(false)"]
    T9 -- 是 --> T11["sentence.finish(true)"]
    T11 --> T12["onTtsAudio(完整 PCM ByteArray) ← 主线程"]
    T7 -.->|"设备下发路径<br/>playTts=false"| T13["onTtsAudioChunk(seq, pcm) ← 主线程<br/>分片实时上抛, 上层边收边编码"]
    T12 -.-> T14["onTtsAudioFinished(seq) ← 主线程<br/>句结束, 上层冲刷编码尾片"]
```

播放线程（`TtsStreamPlayer`，独立于合成线程，句间流水线）：

```mermaid
flowchart TD
    P1["playThread: playQueue.take()"] --> P2["首块写前 preemptHook<br/>(AudioPlayer.stop() 抢占翻译等)"]
    P2 --> P3["audioTrack.play + 逐块 write"]
    P3 --> P4["EndOfSentence → 下一句<br/>(队列空则缓冲播空后 pause)"]
```

- `onTtsAudio(pcm: ByteArray)` 回调**完整 PCM**（16k/mono/16bit），内部不落盘 WAV。
- **设备下发路径**（`playTts=false`）额外流式上抛：`STATE_WORKING` 每个分片经 `onTtsAudioChunk(seq, pcm)` 实时交给上层（边收边编码下发，不必等整句）；句结束（成功/失败都）经 `onTtsAudioFinished(seq)` 通知收尾。两回调带 `seq` 句序号，供上层隔离跨句/跨轮的编码会话。
- `TtsManager`（翻译）仍走 `TtsGenerator` 的整段 ByteArray 路径（`STATE_STOP` 时 `data` 为完整 PCM），流式分片由 `STATE_WORKING` 的 `data` 提供，翻译不受影响。

---

## 六、打断：只有会话级，没有轮内通道

**0x32 协议里没有「打断」命令**（AI 对话只有 `GET_STATE` / `ENTER` / `EXIT` / `NOTIFY_STATE` / `SYNC_ACTION_STATE`
四个 flag）。设备端按键打断 = 设备停录 + 上报端点，SDK 当作**正常说完**，继续走 ASR → LLM → TTS
（见 [ai-chat-flow.md §9.1](ai-chat-flow.md#interrupt)）。真正的打断只有一条路：

```
设备 EXIT(0x32 flag=2)
  → SDK AIChatImpl.handleSessionEnd → 驱动 handleStop
    → App AIChatManager.stopChat(reason) → endSession(reason)
         ├─ releaseCloudResources() → ChatClient.release()
         │     停 ASR / llm.release() / tts.stop() / streamPlayer.release() / 掐流式编码器 / 放行等图工具线程
         └─ 落库收尾: NORMAL、TIMEOUT → finishChatSession(补结束时间); 其它 reason → 删会话及其记录
设备重新 ENTER → App startChat() → releaseCloudResources() + createDbSession() + 新建 ChatClient
       （sessionID、轮次号、库内会话行全部换新）
```

所以打断走的是 **`release()` + 重建**，不是「轮内中止」——`release()` 的清理动作已经覆盖了
`asr.stop()` / `llm.release()` / `tts.stop()` / `streamPlayer.release()`，与会话级换新所需的
「换 sessionID / 重置轮次 / 结束库内会话行」也正好对上。

> ℹ️ 曾经有一个阶段感知的 `ChatClient.stop()`（轮内中止 + 删本轮 user 记录 + 回滚 LLM 上下文，
> FC 阶段拒绝打断）。它**没有任何调用方**，协议里也没有对应的信号，已按内部问题清单 #16 删除。
> 若以后要支持「不退出 AI 模式、只中止当前这一轮」，需要设备侧先给出信号，再从 git 历史取回实现接上。

---

## 七、落库（对话记录）

| 方法 | role | 关键字段 |
|---|---|---|
| `saveUserRecord(text)` | user | `chatContent=text` |
| `saveAssistantRecord(content, resultCode, resultMessage)` | assistant | `fcContent`/`fcResult`(FC) + `resultCode`/`resultMessage` |
| `saveImageAssistantRecord(images, result)` | assistant | `fcResult={"success","imagePath","imageResult"}`（与 FC 拍照识图同构） |

> 回滚类记录删除的入口在 `ChatRepository.removeLastChatRecord(mac, sessionID, roundID, role)`：
> 原先是打断路径用来撤销本轮提问的，打断按协议删除后**暂无调用方**（见内部问题清单 #16）。

- 每条记录写入 `mac` + `sessionID`(设备侧会话ID, 绑定 `ChatSession.sessionID`, 由 `startChat(config)` 从 `config.sessionID` 提取) + `roundID`(轮次ID, 从1开始)。
- `roundID` 在 `start()` / `startImageUnderstanding()` 内自增，一轮问答（可能含多次 FC 循环）共用一个轮次ID。
- 前置条件 `isRecordEnabled()`：`config.mac 非空 && sessionID > -1 && roundID > 0`（会话ID由上层 `startChat` 注入 `setSessionID()`）。
- 会话单轮/多轮不落库：由 `ChatSessionRecord.roundCount` 从记录派生（>1 为多轮）。
- 兜底记录：`resultCode=真实错误码, resultMessage=错误描述`，`finishTurn` 仍返回 `ERR_NONE`。
- 兜底话术：`FALLBACK_ANSWER = "小主人，我暂时还理解不了呢"`。
- 控制标签 `<KEEP>`/`<END>` 不落库：`stripTurnToken()` 会先把标签剥掉，再写入记录/多轮上下文。

---

## 七·五、追问检测（turn-taking / keepConversation）

设备侧时序约定（一轮次）：

```
进入模式 → WAITING{APP开云端轮} → SDK开麦 → RECORDING{写音频} →
onAsrResult → 写文本 → PROCESSING → WAITING →
onAnswerResult → 写文本 → PROCESSING → WAITING →
{APP播TTS} → PLAYING → 播放完毕 → WAITING
（keep=true → 设备回 WAITING 重开麦 = 下一轮）
```

`keepConversation` 决定「本轮答完后是否重开麦等用户继续」，判定在 `ChatClient.shouldKeepConversation(content, tokenOnly)`：

- **方案三（token，最准）**：回答末尾 `<KEEP>` → true；`<END>` → false。约定由 `ChatPrompts.SYSTEM_PROMPT` / `ChatPrompts.VISION_SYSTEM_PROMPT` 注入（要求标签在末尾、不跟标点、不写进正文）—— 语音轮与 FC 识图各用各的系统提示词，但**标签约定同源**（都引用 `ChatClient.TURN_TOKEN_*`）；看图缺省提问语两条看图路径共用 `ChatPrompts.IMAGE_PROMPT`。
- **方案二（兜底）**：模型漏输出标签时，以 `?`/`？`/`吗`/`呢` 结尾，或句首命中「请问/请告诉我/请补充/您想/能否/能不能/是不是」，或句内含「哪个/哪一/多少/几点/什么时候/什么时间」→ true；否则 false。
- **`tokenOnly=true`（图片理解轮专用）**：只认控制标签，跳过方案二。识图回答天然爱带反问（"需要我帮你找找吗？"），关键词兜底会把「看图描述」误判成「要追问」→ 设备干等用户开口直到 timeout。代价是模型漏标签时退回单轮（改造前行为），属安全降级。语音轮仍用默认 `tokenOnly=false`。

数据流：`finishTurn(code, msg, keep)` → `onStop(code, msg, keep)` → `AIChatManager.handleClientRoundEnd` → `cb.onFinish(sessionID, REASON_NORMAL, keep)`。FC 场景自动衔接：工具 `isFinal=false` → 再问一次 LLM → 最终答案照常判定；`isFinal=true` 的确认语无 token → 关键词兜底 → false。

**TTS 门控**：`onStop` 在本轮 TTS 全部合成完成后才回调（`submitTts` 计数 + `maybeEmitRoundStop`），保证 `onTtsAudio` / `onTtsAudioFinished` 先于 `onStop`；`AIChatManager` 再往编码线程投 drain marker，等本轮 OPUS 全部 `onTtsData` 下发后才 `cb.onFinish`，避免 SDK 在 TTS 未入队时就回 READY 重开麦。

---

## 八、回调时序（统一主线程）

`postToMain { }` 统一投递主线程（`onAsrText` 例外——ASR 内部已 `uiHandler.post` 到主线程，直接调用）。

正常流顺序：

```
onStart → onAsrText(增量/最终) → onAnswerDelta* → onAnswer
       → [设备下发路径] onTtsAudioChunk*（分片, 可能多句）… onTtsAudioFinished（每句一次）
       → onTtsAudio*（完整 PCM, 异步, 可能多句）→ onStop
```

- `onStop` 带 `keepConversation` 参数（本轮 TTS 全部合成后才回调）。

---

## 九、关键状态字段（review 速查）

| 字段 | 说明 |
|---|---|
| `phase` | 阶段状态机（@Volatile） |
| `workState` | 工作状态 + 回调 Wrapper（`StateResult.state` 已 @Volatile） |
| `ttsCancelled` | 丢弃后续 TTS 分片（会话拆除 / 不再需要播报时置位，@Volatile） |
| `streamPlayer` | 流式播放器（独立 AudioTrack + 播放线程 + 句队列） |
| `released` | release 后拒绝再启动（@Volatile） |
| `sessionID` | 设备侧会话ID，上层注入（@Volatile） |
| `roundID` | 当前轮次ID，每次 `start()` 自增（@Volatile） |
| `pendingTtsCount` | 本轮待完成 TTS 合成数（onStop 门控，`ttsCounterLock` 保护） |
| `stopEmitted` | 本轮 onStop 是否已回调（防重复） |
| `messages` | 多轮对话历史（synchronized） |
| `answerBuffer` | LLM 流式缓冲（仅 LLM 线程访问） |
| `fcCalls`/`fcResults` | 本轮 FC 累积 |
| `turnStartTime`/`phaseStartTime` | 耗时统计 |

---

## 十、资源与释放

- `release()`：停止 ASR/LLM/ImageUnderstanding，`streamPlayer.release()` + `tts.stop()` + `AudioPlayer.stop()`，`ttsExecutor.shutdownNow()`，置 `released=true`；release 后 `start`/`startImageUnderstanding` 拒绝。
- 播放互斥：`TtsStreamPlayer` 首句首块写前通过 `preemptHook` 调 `AudioPlayer.stop()` 抢占翻译等播放。
- 不落盘 WAV：`onTtsAudio(pcm: ByteArray)` 回调完整 PCM，由消费方自行决定是否转存/播放。
- 分片上抛只在需要下发给设备时开启（`!config.playTts`）：本机播放路径的分片只喂 `TtsStreamPlayer`，不额外上抛。
- `onTtsAudioFinished(seq)` 在 `submitTts` 的 `finally` 中发射，且在 `pendingTtsCount--` / `maybeEmitRoundStop()` **之前**入队 —— 保证「句收尾」先于「本轮 onStop」，漏发会导致上层编码器尾片永不冲刷。
