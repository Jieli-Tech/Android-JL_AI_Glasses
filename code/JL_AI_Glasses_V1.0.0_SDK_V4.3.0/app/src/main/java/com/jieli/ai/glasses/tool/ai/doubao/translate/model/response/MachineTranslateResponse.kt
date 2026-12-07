package com.jieli.ai.glasses.tool.ai.doubao.translate.model.response

import com.google.gson.annotations.SerializedName
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig

/**
 * MachineTranslateResponse
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/25
 * note: 机器翻译大模型文本翻译响应
 */
data class MachineTranslateResponse(
    /**
     * 业务状态码, 20000000 表示成功
     */
    val code: Int,
    /**
     * 状态描述
     */
    val message: String?,
    /**
     * 翻译结果数据
     */
    val data: MachineTranslateData?
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}

/**
 * 翻译结果数据
 */
data class MachineTranslateData(
    /**
     * 翻译结果列表, 与请求中的 text_list 一一对应
     */
    @SerializedName("translation_list")
    val translationList: List<MachineTranslateItem>?
)

/**
 * 单条翻译结果
 */
data class MachineTranslateItem(
    /**
     * 翻译结果文本
     */
    val translation: String?,
    /**
     * 自动检测到的源语言代码 (仅未指定 source_language 时返回)
     */
    @SerializedName("detected_source_language")
    val detectedSourceLanguage: String?,
    /**
     * Token 用量统计
     */
    val usage: MachineTranslateUsage?
)

/**
 * Token 用量统计
 */
data class MachineTranslateUsage(
    @SerializedName("prompt_tokens")
    val promptTokens: Int?,
    @SerializedName("completion_tokens")
    val completionTokens: Int?,
    @SerializedName("total_tokens")
    val totalTokens: Int?
)
