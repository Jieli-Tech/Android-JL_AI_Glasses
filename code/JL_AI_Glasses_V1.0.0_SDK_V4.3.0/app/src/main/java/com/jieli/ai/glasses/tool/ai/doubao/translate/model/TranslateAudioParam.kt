package com.jieli.ai.glasses.tool.ai.doubao.translate.model

import com.jieli.ai.glasses.data.model.translation.RoleInfo
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.request.Configuration

/**
 * TranslateAudioParam
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 翻译音频流参数
 */
class TranslateAudioParam(
    mac: String,
    roleInfo: RoleInfo,
    val configuration: Configuration,
    val audioType: Int,
    isIdAutoInc: Boolean = true,
    recordId: Int = 0
) : TranslateParam(mac, roleInfo, isIdAutoInc, recordId) {

    override val translationWay: Int
        get() = WAY_AUDIO_STREAM

    override fun toString(): String {
        return "TranslationAudioParam{" +
                "mac='$mac'" +
                ", roleInfo=$roleInfo" +
                ", isIdAutoInc=$isIdAutoInc" +
                ", configuration=$configuration" +
                ", audioType=$audioType" +
                '}'
    }
}
