package com.jieli.ai.glasses.tool.ai.doubao.chat.vad

/**
 * LocalVad - 本地端点检测 (语音活动检测)
 *
 * 「端点」= 用户一句话说完了。判定为: 本轮检测到过语音, 且此后静音已达阈值。
 *
 * 为什么需要本地判: `bigmodel_nostream` 这个 ASR 端点本身不做服务端 VAD —— 实测即使下发了
 * `vad_signal` / `start_silence_time` / `vad_silence_time`, 服务端全程(20000ms)一次端点都没给,
 * 只有收到 `last=true` 才吐出最终结果。所以端点必须由本地或设备端给出, 否则只能靠
 * `ChatClientConfig.maxListenMillis` 硬等 (实测出现过「用户 2.5s 说完、干等到 20s 才收尾」)。
 *
 * 实现见 [WebRtcVad]。
 */
interface LocalVad {

    /**
     * 「开始说话」回调 (未说话 → 说话 跳变时触发一次, 仅用于日志/UI)
     */
    var onSpeechStart: (() -> Unit)?

    /**
     * 「一句话说完」回调 —— 即端点。
     *
     * 只在「已检测到说话 → 静音达阈值」跳变时触发一次, 不会随之后的静音帧反复触发。
     */
    var onSpeechEnd: (() -> Unit)?

    /**
     * 引擎是否可用。
     *
     * false 表示 [accept] 只是空转 (native 库加载失败等), 调用方应退回纯计时兜底。
     */
    val isReady: Boolean

    /**
     * 本轮是否检测到过语音。
     *
     * 用于区分「用户开口后停顿」(静音超时=句尾) 与「用户压根没开口」(静音超时=白等):
     * 后者要用更长的等待上限, 否则又会退化成「固定时长截断」。
     */
    val hasSpeech: Boolean

    /**
     * 开始新一轮拾音前复位。
     *
     * 只清「本轮」状态 (分帧残留、说话锁存), 不清环境自适应量 (噪声底) —— 噪声底是环境属性,
     * 跨轮保留可让下一轮更快收敛。
     */
    fun reset()

    /**
     * 送入一片 PCM 音频 (16k / mono / 16bit), 长度任意, 内部自行切帧
     */
    fun accept(pcm: ByteArray)

    /**
     * 释放资源; 调用后本实例不可再用
     */
    fun close()
}
