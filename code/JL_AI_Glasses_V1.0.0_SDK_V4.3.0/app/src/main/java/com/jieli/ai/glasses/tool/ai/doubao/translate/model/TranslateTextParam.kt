package com.jieli.ai.glasses.tool.ai.doubao.translate.model

import com.jieli.ai.glasses.data.model.translation.RoleInfo

/**
 * TranslateTextParam
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 翻译文本参数
 */
class TranslateTextParam(
    mac: String,
    roleInfo: RoleInfo,
    recordId: Int,
    val srcLanguage: String,
    val targetLanguage: String,
    val srcTextList: List<String>,
    var isSkipTts: Boolean = false,
) : TranslateParam(mac, roleInfo, true, recordId) {

    override val translationWay: Int
        get() = WAY_TEXT

    override fun toString(): String {
        return "TranslateTextParam{" +
                "mac='$mac'" +
                ", roleInfo=$roleInfo" +
                ", isIdAutoInc=$isIdAutoInc" +
                ", srcLanguage='$srcLanguage'" +
                ", targetLanguage='$targetLanguage'" +
                ", srcTextList=$srcTextList" +
                ", isSkipTts=$isSkipTts" +
                '}'
    }
}
