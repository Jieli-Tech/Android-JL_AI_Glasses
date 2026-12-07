package com.jieli.ai.glasses.tool.ai.doubao.translate.model.response

import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig

/**
 * ResponseMetaData
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 响应元数据
 */
data class ResponseMetaData(
    /**
     * 请求标识
     */
    val RequestId: String?,
    /**
     * 动作
     */
    val Action: String?,
    /**
     * 版本
     */
    val Version: String?,
    /**
     * 服务器
     */
    val Service: String?,
    /**
     * 地区
     */
    val Region: String?,
    /**
     * 错误信息
     */
    val Error: Error?
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}
