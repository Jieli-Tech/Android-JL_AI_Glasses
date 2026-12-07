package com.jieli.ai.glasses.tool.ai.doubao.translate.model.request

import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig

/**
 * TranslateConfigRequest
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 翻译配置请求
 */
data class TranslateConfigRequest(
    /**
     * 配置信息
     */
    val Configuration: Configuration
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}
