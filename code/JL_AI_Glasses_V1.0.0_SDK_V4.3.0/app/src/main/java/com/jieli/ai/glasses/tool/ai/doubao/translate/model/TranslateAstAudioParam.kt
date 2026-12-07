package com.jieli.ai.glasses.tool.ai.doubao.translate.model

import com.jieli.ai.glasses.data.model.translation.RoleInfo
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.request.Configuration

/**
 * TranslateAstAudioParam
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/20
 * note: 同声传译 AST v2.0 音频流参数 (S2T 字幕 → 复用现有 TTS/记录管线)
 */
class TranslateAstAudioParam(
    mac: String,
    roleInfo: RoleInfo,
    val configuration: Configuration,
    val audioType: Int,
    isIdAutoInc: Boolean = true,
    recordId: Int = 0
) : TranslateParam(mac, roleInfo, isIdAutoInc, recordId) {

    override val translationWay: Int
        get() = WAY_AST_AUDIO_STREAM

    override fun toString(): String {
        return "TranslateAstAudioParam{" +
                "mac='$mac'" +
                ", roleInfo=$roleInfo" +
                ", isIdAutoInc=$isIdAutoInc" +
                ", configuration=$configuration" +
                ", audioType=$audioType" +
                '}'
    }
}
