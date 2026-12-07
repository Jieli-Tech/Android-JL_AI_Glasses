package com.jieli.ai.glasses.tool.ai.doubao.tts

import com.jieli.ai.glasses.tool.ai.doubao.translate.model.language.Language
import com.jieli.ai.glasses.tool.config.ConfigKit

/**
 * VoiceGender - AI 语音助手声音角色
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/4
 */
enum class VoiceGender {
    FEMALE,
    MALE;

    companion object {
        /**
         * 按存储名解析角色, 无法识别返回 null
         */
        fun parse(value: String?): VoiceGender? {
            if (value.isNullOrEmpty()) return null
            return entries.firstOrNull { it.name == value }
        }
    }
}

/**
 * AssistantVoice - AI 语音助手声音角色管理器
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/4
 * note: 男女角色各自维护一套"语种 -> 音色"表 (火山 V3, 均为 seed-tts-2.0 2.0 音色 *_uranus_bigtts)。
 *       [setGender] 切换当前角色并持久化到 ConfigKit (后续由用户配置的用户信息读取后调用)。
 *       一个性别 = 一套统一音色: 翻译播报 ([voiceFor]) 与 AI 对话助手 ([defaultVoice]) 共用同一默认音色。
 */
object AssistantVoice {

    /** 女声默认音色: 知性灿灿 2.0 (支持中英; 翻译播报与 AI 对话助手共用) */
    private const val DEFAULT_FEMALE = "zh_female_cancan_uranus_bigtts"

    /** 男声默认音色: 云舟 2.0 (支持中英; 翻译播报与 AI 对话助手共用) */
    private const val DEFAULT_MALE = "zh_male_m191_uranus_bigtts"

    /** 女声音色表 (语种 -> 音色), 未命中语种回退 [DEFAULT_FEMALE] */
    private val FEMALE_VOICES: Map<String, String> = mapOf(
        Language.LANG_JA to "ja_female_bv522_uranus_bigtts",      // Hana (女)
        Language.LANG_ES to "es_female_bv084_uranus_bigtts",      // Gracie (女)
        Language.LANG_ID to "id_female_bv161_uranus_bigtts",      // Clara (女)
        Language.LANG_PT_BR to "pt_female_bv173_uranus_bigtts",   // Diana (女)
        Language.LANG_PT to "pt_female_bv173_uranus_bigtts"       // Diana (女)
    )

    /** 男声音色表 (语种 -> 音色), 未命中语种回退 [DEFAULT_MALE] */
    private val MALE_VOICES: Map<String, String> = mapOf(
        Language.LANG_JA to "ja_male_bv524_uranus_bigtts",        // Ken (男)
        Language.LANG_ES to "es_male_dani_uranus_bigtts",         // Dani (男)
        Language.LANG_ID to "id_male_han_uranus_bigtts",          // Han (男)
        Language.LANG_PT_BR to "pt_male_martins_uranus_bigtts",   // Toby (男)
        Language.LANG_PT to "pt_male_martins_uranus_bigtts"       // Toby (男)
    )

    @Volatile
    private var cachedGender: VoiceGender? = null

    /**
     * 切换声音角色, 持久化到 ConfigKit (重启保持)
     */
    fun setGender(gender: VoiceGender) {
        cachedGender = gender
        ConfigKit.getInstance().setAssistantVoiceGender(gender.name)
    }

    /**
     * 当前声音角色 (默认女声, 首次读取时从 ConfigKit 加载)
     */
    fun getGender(): VoiceGender {
        cachedGender?.let { return it }
        return (VoiceGender.parse(ConfigKit.getInstance().getAssistantVoiceGender())
            ?: VoiceGender.FEMALE).also { cachedGender = it }
    }

    /**
     * 按目标语种解析当前角色对应的音色 (翻译播报 / 原文存档)
     */
    fun voiceFor(language: String?): String {
        val isMale = getGender() == VoiceGender.MALE
        val table = if (isMale) MALE_VOICES else FEMALE_VOICES
        return table[language ?: ""]
            ?: if (isMale) DEFAULT_MALE else DEFAULT_FEMALE
    }

    /**
     * AI 对话助手默认音色 (与翻译播报共用同一默认, 跟随当前角色)
     */
    fun defaultVoice(): String {
        return if (getGender() == VoiceGender.MALE) DEFAULT_MALE else DEFAULT_FEMALE
    }
}
