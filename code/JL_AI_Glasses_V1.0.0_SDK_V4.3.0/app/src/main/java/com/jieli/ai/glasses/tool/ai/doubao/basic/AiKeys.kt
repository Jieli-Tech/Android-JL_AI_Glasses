package com.jieli.ai.glasses.tool.ai.doubao.basic

import com.jieli.ai.glasses.data.model.translation.ai_auth.AIAuthMessage
import com.jieli.ai.glasses.tool.config.ConfigKit

/**
 * AiKeys - AI 服务鉴权 Key 统一入口
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/4
 * note: 所有 key 只读服务端下发的 [com.jieli.ai.glasses.data.model.translation.ai_auth.AIAuthMessage]:
 *       - openspeech 语音侧 (TTS / ASR / 同声传译V2 AST / 机器翻译 MT) 共用 [speech];
 *       - 火山方舟 (LLM / 图片理解) 共用 [ark]。
 *       取不到/过期一律返回空串, 由调用方报"缺 Key"错误, 不再回退本地 local.properties。
 *       需要在落库前校验某条待保存的认证信息时, 用 [speechOf] / [arkOf] 直接传入该对象。
 */
object AiKeys {

    /**
     * openspeech 统一 API Key (X-Api-Key)
     *
     * 取值优先级: DoubaoTTSMessage.apiKey → DoubaoTranslationMessage.apiKey
     * (服务端下发时两者应为同一个语音侧 key, 兼容只下发其中一处的历史数据)。
     */
    @JvmStatic
    fun speech(): String = speechOf(ConfigKit.getInstance().getAIAuthMessage())

    /**
     * 火山方舟 (ark) 统一 API Key (LLM / 图片理解共用, 请求头 Authorization: Bearer)
     */
    @JvmStatic
    fun ark(): String = arkOf(ConfigKit.getInstance().getAIAuthMessage())

    /**
     * 从指定的认证信息中取 openspeech 语音侧 Key, 空串表示不可用
     */
    @JvmStatic
    fun speechOf(message: AIAuthMessage?): String {
        if (null == message || !message.isValid()) return ""
        return message.getDoubaoTTSMessage()?.apiKey?.takeIf { it.isNotEmpty() }
            ?: message.getDoubaoTranslationMessage()?.apiKey?.takeIf { it.isNotEmpty() }
            ?: ""
    }

    /**
     * 从指定的认证信息中取方舟 Key, 空串表示不可用
     */
    @JvmStatic
    fun arkOf(message: AIAuthMessage?): String {
        if (null == message || !message.isValid()) return ""
        return message.getDoubaoChatMessage()?.apiKey.orEmpty()
    }
}
