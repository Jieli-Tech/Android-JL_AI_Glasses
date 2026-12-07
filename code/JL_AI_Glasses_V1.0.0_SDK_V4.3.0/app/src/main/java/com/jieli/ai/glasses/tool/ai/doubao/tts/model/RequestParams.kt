package com.jieli.ai.glasses.tool.ai.doubao.tts.model

import com.google.gson.annotations.SerializedName
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig

/**
 * RequestParams - V3 语音合成请求参数 (req_params)
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/3
 */
data class RequestParams(
    /**
     * 输入文本
     */
    val text: String,
    /**
     * 发音人
     */
    val speaker: String,
    /**
     * 音频参数
     */
    @SerializedName("audio_params") val audioParams: AudioParams = AudioParams(),
    /**
     * 用户自定义参数 (JSON 字符串), 如 {"disable_markdown_filter": true}
     */
    val additions: String? = null
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}
