package com.jieli.ai.glasses.tool.ai.doubao.basic

import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.translation.ai_auth.AIAuthMessage
import com.jieli.ai.glasses.tool.config.ConfigKit

/**
 * AIAuthGate - AI 服务鉴权判定与扫码结果解析
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/14
 * note: 所有依赖 AI 云端能力的入口(翻译 / 录音转写 / AI对话)在发起请求前都应经本类判定,
 *       缺失或过期时由 UI 层弹出扫码认证引导(见 [com.jieli.ai.glasses.ui.base.BaseActivity.ensureAIAuth])。
 *
 *       判定按 [Purpose] 区分: 同一条 [AIAuthMessage] 可能只下发了部分功能的分片,
 *       因此不能只看 [AIAuthMessage.isValid] (它只校验时间戳), 否则会出现
 *       "时间有效但缺少该功能分片" 被放行、底层再报缺 Key 的情况。
 */
object AIAuthGate {

    /**
     * 鉴权用途 --- 不同功能依赖的分片不同
     */
    enum class Purpose {
        /** AI翻译: 依赖 translation + tts 分片 */
        TRANSLATION,

        /** 录音文件转写: 依赖 openspeech 语音侧 key */
        TRANSCRIBE,

        /** AI对话: 依赖 openspeech 语音侧 key (ASR/TTS) 与方舟 key (LLM) */
        CHAT
    }

    /**
     * 鉴权状态
     */
    enum class State {
        /** 鉴权有效 */
        VALID,

        /** 没有认证信息或缺少该功能的分片 */
        MISSING,

        /** 有认证信息但已过期 */
        EXPIRED
    }

    /**
     * 判定指定用途的鉴权状态
     */
    @JvmStatic
    fun state(purpose: Purpose): State {
        val message = ConfigKit.getInstance().getAIAuthMessage() ?: return State.MISSING
        if (!message.isValid()) return State.EXPIRED
        return if (isSupported(message, purpose)) State.VALID else State.MISSING
    }

    /**
     * 状态对应的提示文案
     */
    @JvmStatic
    fun contentRes(state: State): Int = when (state) {
        State.EXPIRED -> R.string.translation_auth_msg_expired
        else -> R.string.missing_translation_auth_msg
    }

    /**
     * 解析扫码结果并落库
     *
     * @param raw 二维码原始内容
     * @param purpose 当前用途, 用于校验扫到的信息是否覆盖该功能
     * @return true 表示解析成功且已保存
     */
    @JvmStatic
    fun handleScanResult(raw: String?, purpose: Purpose): Boolean {
        if (raw.isNullOrEmpty()) return false
        return try {
            val message = AIConfig.gson.fromJson(raw, AIAuthMessage::class.java)
            if (null == message || !message.isValid() || !isSupported(message, purpose)) {
                return false
            }
            ConfigKit.getInstance().updateAIAuthMessage(message)
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * 指定用途所需的分片是否齐全
     */
    private fun isSupported(message: AIAuthMessage, purpose: Purpose): Boolean = when (purpose) {
        Purpose.TRANSLATION -> null != message.getDoubaoTranslationMessage()
                && null != message.getDoubaoTTSMessage()

        Purpose.TRANSCRIBE -> AiKeys.speechOf(message).isNotEmpty()

        Purpose.CHAT -> AiKeys.speechOf(message).isNotEmpty() && AiKeys.arkOf(message).isNotEmpty()
    }
}
