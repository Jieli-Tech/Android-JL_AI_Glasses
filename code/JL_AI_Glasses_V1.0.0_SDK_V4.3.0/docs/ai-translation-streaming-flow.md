# AI 翻译 TTS 流式化 + 下发并发修复 + 文件翻译兜底

> 对应代码（App）：`tool/ai/doubao/tts/TtsManager.kt`、`TtsGenerator.kt`、`TtsStreamPlayer.kt`、
> `tool/translate/AITranslationImpl.kt`、`tool/ai/doubao/translate/MachineTranslation.kt`、`tool/translate/codec/*.kt`
> 对应代码（SDK，源码依赖）：`PiHome/.../jl_bluetooth_rcsp/.../TranslationImpl.java`
> 更新说明：本文档随 AI 翻译（同传/录音文件）TTS 链路演进持续更新。

## 一、目标与约束

- 目标：TTS **边合成边播放/边编码下发**，减少端到端翻译延时。
- 约束（已拍板）：
  1. 翻译音频编码统一走抽象类 `AudioCodec`（新增流式编码能力）。
  2. 流式下发复用 SDK 现有 `AITranslationCallback.onTranslateResult`（文档注明「可以多次回调」），每次携带 ≤ 分包阈值的小 `AudioData`，SDK 队列串行下发；设备**收到即播放**，暂不做按句/结束包语义。
  3. 分包阈值 **没有 40~230 上限**：`TtsManager.setStreamBlockMtu(mtu)` 支持很大的设备端接收 MTU；产物 `AudioData` 保留默认 `blockMtu`（OPUS=200/JLA=210）由 SDK 拆空中包。
  4. 设备端接收 MTU 通过 `DeviceStatusManager.getMaxReceiveMtu(device)` 获取并注入（`TranslateViewModel.enterMode`，仅当值 >0 且 != `DEFAULT_PROTOCOL_MTU`(530) 占位时注入）。

## 二、播报方式分流（TtsManager.synthesizedDestText）

```mermaid
flowchart TD
    S["译文合成 start(request)"] --> W{是否本地播报?}
    W{isUseA2DP || isUseSpeaker}
    W -- 本地 --> P["Sentence → TtsStreamPlayer<br/>(首片即播 / useSpeaker 外放路由)"]
    W -- 下发设备 --> E["StreamEncodeSession<br/>AudioCodec 流式编码 → 按 batchSize 攒包"]
    E --> CB["onAudioData → 轻量 TranslationResult<br/>onTranslateResult 逐包上抛"]

    subgraph TTS 回调
        ST["STATE_WORKING"] --> F["分片: sentence.putChunk / codec.writePcmData"]
        ST2["STATE_STOP"] --> SV["完整 PCM → dest WAV(记录/落库)"]
        SV --> EF["下发: encodeSession.finish()<br/>本地: sentence.finish()"]
    end
```

- **本地播报**：整段作为一个 `Sentence` 送入翻译专用 `TtsStreamPlayer`，边合成边播；
  `useSpeaker=true` 时 `AudioTrack.setPreferredDevice(内置扬声器)` 规避 A2DP 抢占。
- **下发设备**：`StreamEncodeSession` 内部 `AudioCodec`（`OpusCodec`/`JLAV2Codec`）流式编码，
  编码字节攒够 `batchSize`（注入的设备 MTU 或默认 200/210）才回调 `OnTtsResultCallback.onAudioData`；
  TTS `STATE_STOP` 后 `finish()` flush 末包（不足阈值也发）。
- 收尾：先 `onStop(result, null)` 即时上屏 → 合成原文 → `onStop(result, [destWav, srcWav])` 落库；
  下发路径把 `translationTTSData = null` 防 SDK 再收整块大包。任务最终走 `finishTtsTask`（兜底解锁防死锁）。

## 三、TTS 流式播放器要点（TtsStreamPlayer）

- AudioTrack **懒加载**：只在播放线程真正要出声时 `ensureTrack()` 创建，避免“编码下发设备/仅持有播放器”路径白白创建并在网络回调线程上卡顿/打系统错误。
- `onPlayCompleted`：播放队列清空且缓冲播空后回调（stop/release 打断不触发）。
- 外放路由每句应用并重置（`setPreferredDevice(speaker/null)`），避免上一句外放残留。

## 四、文件翻译（writeAudioFile）收尾兜底

时序风险：喂完全部文件后若**立即** `codec.stopDecodeStream()` → 解码 onStop 链 → `stopAiTranslation` → AST 立刻发 StopSession，服务器还没 flush 尾句译文时会被丢弃。

现改为「宽限 + 超时兜底」：

```mermaid
sequenceDiagram
    participant T as writeAudioFile线程
    participant D as PcmCodec/解码
    participant A as AST服务器
    T->>D: 喂完全部PCM (writeFileData, 不再stop)
    Note over T,A: downLatch.await(1500ms) 宽限
    A-->>T: 宽限内 SessionFinished/尾句译文
    T-->>A: 自然收尾
    Note over T: 若 1500ms 超时仍无结束回调
    T->>D: codec.stopDecodeStream() 触发会话收尾
    T->>T: 再 await(1000ms) 兜底
```

- 常量：`WRITE_AUDIO_FILE_GRACE_MS=1500`、`WRITE_AUDIO_FILE_STOP_TIMEOUT_MS=1000`。

## 五、SDK 下发并发修复（TranslationImpl）

**现象**：流式改成高频小包上抛后，主线程（`onTranslateResult` 提交）与 `RcspDataHandler`（发送完成回调）
并发执行 `executePushTask()`，busy 检查与 `remove(0)` 之间存在竞态 → 后到者拿到 `remove(0)` 后
`writeAudioData` 返回 `SUB_ERR_OPERATION_IN_PROGRESS(12305)`：日志刷屏 + 可能丢尾包。

**修复**：把“busy 检查 + 出队 + 占位”整体包进 `synchronized(pushDataWrapper)`；
`writeAudioData()` 的 busy 检查 + `setAudioData` 也加同一把锁。
Java synchronized 可重入，`executePushTask` 持锁调 `writeAudioData` 安全；`transferAudioData/autoSendData` 只发首个异步命令即返回，不会长持锁。

```java
// TranslationImpl.executePushTask()（示意）
synchronized (pushDataWrapper) {
    if (pushDataWrapper.isSendAudioData()) return;      // busy：让别人发
    AudioData audioData = translationResults.remove(0);  // 出队
    writeAudioData(audioData, callback);                 // 占位，完成后回调里再 executePushTask()
}
```

## 六、流式编码看门狗（停滞式，勿做硬超时）

`StreamEncodeSession.finish()` 后若编码线程仍在产出编码帧（正常 drain），必须在 `append()` 里
`armStallWatchdog()`（`removeCallbacks + postDelayed(2s)`）重置计时；否则 2s 后仍正常编码的数据会被误中断。
`onEncodeFinished/onEncodeFailed/abort` 统一 `disarmStallWatchdog()`。

## 七、验证清单

1. 本地播报（A2DP/扬声器/外放）：首片即出声、无「整句等完才播」停顿；外放路由正确。
2. 下发设备（BLE 已连、非 A2DP）：日志为流式多包、每包 ≤ 阈值、末包 flush；设备从首包即出声。
3. 录音文件翻译（`writeAudioFile`）：松手后尾句译文能出（宽限窗口内），不再出现 19:22 那种提前 Stop 丢尾句；超时能自动收尾不卡线程。
4. 回归：通话翻译（OPUS/JLA_V2 双声道）、面对面、打断/停止不卡死；无 `Operation in progress` 刷屏。
