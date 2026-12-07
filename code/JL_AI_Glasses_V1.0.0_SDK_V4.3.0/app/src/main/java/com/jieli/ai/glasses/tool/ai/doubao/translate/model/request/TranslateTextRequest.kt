package com.jieli.ai.glasses.tool.ai.doubao.translate.model.request

import com.google.gson.annotations.SerializedName
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig

/**
 * TranslateTextRequest
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 文本翻译请求 — 仅 TargetLanguage + TextList (对奇PiHome)
 */
data class TranslateTextRequest(
    @SerializedName("TargetLanguage")
    val TargetLanguage: String,
    @SerializedName("TextList")
    val TextList: List<String>
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}
