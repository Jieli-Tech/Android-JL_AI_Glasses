package com.jieli.ai.glasses.tool.ai.doubao.translate.model.response

import com.google.gson.annotations.SerializedName
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig

/**
 * TextTranslation
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 文本翻译结果
 */
data class TextTranslation(
    /**
     * 检测到的源语言
     */
    @SerializedName("DetectedSourceLanguage")
    val SourceLanguage: String?,
    /**
     * 翻译文本
     */
    @SerializedName("Translation")
    val Translation: String?
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}
