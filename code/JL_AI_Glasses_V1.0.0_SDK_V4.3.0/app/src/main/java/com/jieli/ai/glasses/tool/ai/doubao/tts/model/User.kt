package com.jieli.ai.glasses.tool.ai.doubao.tts.model

import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig

/**
 * User - TTS用户信息
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 */
data class User(
    val uid: String
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}
