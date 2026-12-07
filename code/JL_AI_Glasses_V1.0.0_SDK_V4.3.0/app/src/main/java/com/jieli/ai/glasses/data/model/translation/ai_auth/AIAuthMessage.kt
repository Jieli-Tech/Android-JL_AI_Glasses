package com.jieli.ai.glasses.data.model.translation.ai_auth

import com.google.gson.Gson
import com.google.gson.JsonSyntaxException

/**
 * AIAuthMessage
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: AI认证信息
 */
data class AIAuthMessage(
    /**
     * 平台
     */
    var platform: String = PLATFORM_DOUBAO,
    /**
     * 翻译功能认证信息
     */
    var translation: String = "",
    /**
     * TTS功能认证信息
     */
    var tts: String = "",
    /**
     * AI对话认证信息
     */
    var chat: String = "",
    /**
     * 更新时间戳 (毫秒)
     */
    var updateTime: Long = 0L,
    /**
     * 有效期 (秒)
     */
    var validity: Long = VALIDITY
) {
    companion object {
        /**
         * 豆包火山大模型
         */
        const val PLATFORM_DOUBAO = "doubao"

        /**
         * 有效期 --- 7天
         */
        const val VALIDITY: Long = 3600 * 24 * 7L

        private val gson = Gson()
    }

    fun isValid(): Boolean {
        val validityTime = updateTime + validity * 1000
        val currentTime = System.currentTimeMillis()
        return currentTime <= validityTime
    }

    fun getDoubaoTranslationMessage(): DoubaoTranslationMessage? {
        if (translation.isEmpty() || platform != PLATFORM_DOUBAO) return null
        return try {
            gson.fromJson(translation, DoubaoTranslationMessage::class.java)
        } catch (_: JsonSyntaxException) {
            null
        }
    }

    fun getDoubaoTTSMessage(): DoubaoTTSMessage? {
        if (tts.isEmpty() || platform != PLATFORM_DOUBAO) return null
        return try {
            gson.fromJson(tts, DoubaoTTSMessage::class.java)
        } catch (_: JsonSyntaxException) {
            null
        }
    }

    fun getDoubaoChatMessage(): DoubaoChatMessage? {
        if (chat.isEmpty() || platform != PLATFORM_DOUBAO) return null
        return try {
            gson.fromJson(chat, DoubaoChatMessage::class.java)
        } catch (_: JsonSyntaxException) {
            null
        }
    }

    override fun toString(): String {
        return gson.toJson(this)
    }
}
