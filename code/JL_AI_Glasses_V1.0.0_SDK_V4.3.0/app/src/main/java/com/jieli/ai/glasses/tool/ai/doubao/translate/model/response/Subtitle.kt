package com.jieli.ai.glasses.tool.ai.doubao.translate.model.response

import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig

/**
 * Subtitle
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 翻译字幕
 */
data class Subtitle(
    /**
     * 文本
     */
    val Text: String?,
    /**
     * 开始时间戳
     */
    val BeginTime: Int?,
    /**
     * 结束时间戳
     */
    val EndTime: Int?,
    /***
     * 是否命中
     */
    val Definite: Boolean?,
    /**
     * 语言
     */
    val Language: String?,
    /**
     * 序号
     */
    val Sequence: Int?
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}
