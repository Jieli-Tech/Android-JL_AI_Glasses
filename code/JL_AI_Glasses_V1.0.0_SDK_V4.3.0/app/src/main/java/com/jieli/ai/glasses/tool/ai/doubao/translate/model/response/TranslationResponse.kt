package com.jieli.ai.glasses.tool.ai.doubao.translate.model.response

import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig

/**
 * TranslationResponse
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 翻译结果回复
 */
data class TranslationResponse(
    /**
     * 字幕
     */
    val Subtitle: Subtitle?,
    /**
     * 回复元数据
     */
    val ResponseMetaData: ResponseMetaData?
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}
