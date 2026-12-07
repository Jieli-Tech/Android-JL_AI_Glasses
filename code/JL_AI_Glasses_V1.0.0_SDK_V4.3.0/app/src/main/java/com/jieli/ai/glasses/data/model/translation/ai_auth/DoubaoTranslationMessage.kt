package com.jieli.ai.glasses.data.model.translation.ai_auth

import com.google.gson.Gson

/**
 * DoubaoTranslationMessage
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 豆包云翻译鉴权信息
 */
data class DoubaoTranslationMessage(
    /**
     * 访问密钥
     */
    var accessKey: String = "",
    /**
     * 加密密钥
     */
    var secretKey: String = "",
    /**
     * 同声传译V2的 API KEY
     */
    var apiKey: String = "",
) {
    override fun toString(): String {
        return Gson().toJson(this)
    }
}
