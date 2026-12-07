package com.jieli.ai.glasses.tool.ai.doubao.translate.model.request

import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig

/**
 * HotWord
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 热词
 */
data class HotWord(
    /**
     * 热词
     */
    val Word: String,
    /**
     * 占比
     */
    val Scale: Int
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}
