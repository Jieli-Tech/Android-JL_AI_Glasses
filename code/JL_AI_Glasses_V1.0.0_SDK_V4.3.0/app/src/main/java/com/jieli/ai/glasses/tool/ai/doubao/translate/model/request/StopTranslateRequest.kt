package com.jieli.ai.glasses.tool.ai.doubao.translate.model.request

import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig

/**
 * StopTranslateRequest
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 停止翻译请求
 */
data class StopTranslateRequest(
    /**
     * 是否发完音频数据
     */
    val End: Boolean = true
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}
