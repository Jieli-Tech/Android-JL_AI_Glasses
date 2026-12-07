package com.jieli.ai.glasses.tool.ai.doubao.translate.model.request

import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig

/**
 * Configuration
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 翻译配置
 */
data class Configuration(
    /**
     * 源语言
     */
    val SourceLanguage: String,
    /**
     * 目标语言
     */
    val TargetLanguages: List<String>,
    /**
     * 热词列表
     */
    val HotWordList: List<HotWord> = emptyList()
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}
