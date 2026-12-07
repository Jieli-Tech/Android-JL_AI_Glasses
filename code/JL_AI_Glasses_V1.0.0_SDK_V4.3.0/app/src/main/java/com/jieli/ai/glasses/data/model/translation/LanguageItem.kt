package com.jieli.ai.glasses.data.model.translation

/**
 * LanguageItem
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/11 14:16
 * note: 语言选项
 */
data class LanguageItem(
    val code: String,
    val name: String,
    val firstLetter: String,
    var isShowLetter: Boolean = false
){

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as LanguageItem

        return code == other.code
    }

    override fun hashCode(): Int {
        return code.hashCode()
    }
}
