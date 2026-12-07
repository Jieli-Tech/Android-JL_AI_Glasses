package com.jieli.ai.glasses.tool.ai.doubao.tts.model

import com.jieli.ai.glasses.data.model.translation.RoleInfo
import com.jieli.ai.glasses.tool.ai.doubao.tts.AssistantVoice
import com.jieli.ai.glasses.tool.ai.doubao.tts.OnTtsResultCallback
import com.jieli.bluetooth.bean.translation.TranslationResult

/**
 * TtsTask
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: TTS任务
 */
data class TtsTask(
    val mac: String,
    val roleInfo: RoleInfo,
    val isUseA2DP: Boolean,
    val translationResult: TranslationResult,
    val callback: OnTtsResultCallback?
) {
    fun getMacSanitized(): String = mac.replace(":", "_")

    /**
     * 按目标语种解析当前 AI 助手声音角色 (男女) 对应的音色
     *
     * @see AssistantVoice.voiceFor
     */
    fun getVoiceType(language: String?): String = AssistantVoice.voiceFor(language)

    fun buildTtsRequest(language: String?, text: String?): TtsRequest? {
        if (text.isNullOrEmpty()) return null
        return TtsRequest(
            User(mac),
            RequestParams(text = text, speaker = getVoiceType(language))
        )
    }
}
