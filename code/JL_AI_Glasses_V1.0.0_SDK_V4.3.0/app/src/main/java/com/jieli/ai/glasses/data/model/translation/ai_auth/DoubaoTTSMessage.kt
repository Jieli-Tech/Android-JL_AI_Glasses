package com.jieli.ai.glasses.data.model.translation.ai_auth

import com.google.gson.Gson

/**
 * DoubaoTTSMessage
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 豆包语音合成鉴权信息
 */
data class DoubaoTTSMessage(
    /**
     * 应用标识 (旧版控制台预留, AST/MT/TTS 已统一改走 [apiKey], 不再使用)
     */
    var appId: String = "",
    /**
     * 访问凭证 (旧版控制台预留, 不再使用)
     */
    var accessToken: String = "",
    /**
     * 加密密钥 (旧版控制台预留, 不再使用)
     */
    var secretKey: String = "",
    /**
     * 豆包大模型统一语音侧 API KEY (openspeech: TTS/ASR/AST/MT 共用)
     */
    var apiKey: String = "",
) {
    override fun toString(): String {
        return Gson().toJson(this)
    }
}
