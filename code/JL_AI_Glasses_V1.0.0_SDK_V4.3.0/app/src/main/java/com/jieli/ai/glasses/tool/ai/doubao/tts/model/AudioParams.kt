package com.jieli.ai.glasses.tool.ai.doubao.tts.model

import com.google.gson.annotations.SerializedName
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig

/**
 * AudioParams - V3 语音合成音频参数 (req_params.audio_params)
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/3
 * note: 对应火山引擎 V3 单向流式接口的 audio_params, 流式场景建议使用 pcm 而非 wav
 */
data class AudioParams(
    /**
     * 音频编码格式: mp3/ogg_opus/pcm
     */
    val format: String = FORMAT_PCM,
    /**
     * 音频采样率, 可选 [8000,16000,22050,24000,32000,44100,48000]
     */
    @SerializedName("sample_rate") val sampleRate: Int = SAMPLE_RATE
) {
    companion object {
        const val FORMAT_PCM = "pcm"
        const val FORMAT_MP3 = "mp3"
        const val FORMAT_OGG_OPUS = "ogg_opus"

        /** 本地播放/编码链路固定使用 16k 采样率 (与 TtsStreamPlayer 保持一致) */
        const val SAMPLE_RATE = 16000
    }

    override fun toString(): String = AIConfig.gson.toJson(this)
}
