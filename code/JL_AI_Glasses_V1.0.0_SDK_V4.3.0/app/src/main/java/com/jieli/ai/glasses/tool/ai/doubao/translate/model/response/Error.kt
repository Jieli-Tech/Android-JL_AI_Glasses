package com.jieli.ai.glasses.tool.ai.doubao.translate.model.response

import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig

/**
 * Error
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: API错误信息
 */
data class Error(
    /**
     * 数值错误码
     */
    val CodeN: Int?,
    /**
     * 错误码
     */
    val Code: String?,
    /**
     * 错误信息
     */
    val Message: String?
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}
