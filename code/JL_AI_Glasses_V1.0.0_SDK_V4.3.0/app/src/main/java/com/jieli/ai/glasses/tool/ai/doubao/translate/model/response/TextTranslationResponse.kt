package com.jieli.ai.glasses.tool.ai.doubao.translate.model.response

import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig

/**
 * TextTranslationResponse
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 文本翻译响应
 */
data class TextTranslationResponse(
    /**
     * 翻译列表
     */
    val TranslationList: List<TextTranslation>?,
    /**
     * 回复元数据
     */
    val ResponseMetadata: ResponseMetaData?
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}
