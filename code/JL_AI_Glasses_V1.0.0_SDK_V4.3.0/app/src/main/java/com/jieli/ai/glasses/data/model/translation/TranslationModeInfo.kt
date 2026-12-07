package com.jieli.ai.glasses.data.model.translation

import com.jieli.bluetooth.bean.translation.TranslationMode

/**
 * TranslationModeInfo
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 翻译模式信息
 */
data class TranslationModeInfo(
    val iconId: Int,
    val title: String,
    val desc: String,
    val mode: TranslationMode,
    val isShowIcon: Boolean = true
) {
    override fun toString(): String {
        return "TranslationModeInfo{" +
                "iconId=$iconId" +
                ", title='$title'" +
                ", desc='$desc'" +
                ", isShowIcon=$isShowIcon" +
                ", mode=$mode" +
                '}'
    }
}
