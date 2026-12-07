package com.jieli.ai.glasses.tool.ai.doubao.translate.model.request

import com.google.gson.annotations.SerializedName
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig

/**
 * MachineTranslateRequest
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/25
 * note: 机器翻译大模型文本翻译请求
 */
data class MachineTranslateRequest(
    /**
     * 源语言代码, 为空则自动检测源语言
     */
    @SerializedName("source_language")
    val sourceLanguage: String?,
    /**
     * 目标语言代码
     */
    @SerializedName("target_language")
    val targetLanguage: String,
    /**
     * 待翻译文本列表 (不超过 16 条, 单条不超过 1024 Tokens)
     */
    @SerializedName("text_list")
    val textList: List<String>
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}
