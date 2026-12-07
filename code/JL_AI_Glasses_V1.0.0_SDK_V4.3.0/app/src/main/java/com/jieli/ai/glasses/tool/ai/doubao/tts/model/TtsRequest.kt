package com.jieli.ai.glasses.tool.ai.doubao.tts.model

import com.google.gson.annotations.SerializedName
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig

/**
 * TtsRequest - V3 TTS 单向流式请求 (sendText 帧负载)
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 对应 V3 unidirectional/stream 接口的请求体
 * {
 *   "user": {"uid": "..."},
 *   "req_params": {
 *     "text": "...",
 *     "speaker": "...",
 *     "audio_params": {"format": "pcm", "sample_rate": 16000}
 *   }
 * }
 */
data class TtsRequest(
    /**
     * 用户信息
     */
    val user: User,
    /**
     * 请求参数
     */
    @SerializedName("req_params") val reqParams: RequestParams
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}
