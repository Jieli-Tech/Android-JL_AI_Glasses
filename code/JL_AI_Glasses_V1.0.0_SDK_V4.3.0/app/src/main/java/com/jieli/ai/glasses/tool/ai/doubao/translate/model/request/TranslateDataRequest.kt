package com.jieli.ai.glasses.tool.ai.doubao.translate.model.request

import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig

/**
 * TranslateDataRequest
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 翻译音频数据请求
 */
data class TranslateDataRequest(
    /**
     * 音频数据
     */
    val AudioData: String
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}
