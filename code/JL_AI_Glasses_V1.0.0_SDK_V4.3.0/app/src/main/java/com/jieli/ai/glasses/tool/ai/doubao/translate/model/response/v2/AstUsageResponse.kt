package com.jieli.ai.glasses.tool.ai.doubao.translate.model.response.v2

import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig

/**
 * AstUsageResponse — AST v2.0 用量统计响应 (event=154)
 * @author zqjasonZhong
 * @since 2026/7/20
 * @email zhongzhuocheng@zh-jieli.com
 */
data class AstUsageResponse(
    val event: Int = 154,
    val responseMeta: AstResponseMeta? = null
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}

/** 响应元数据 */
data class AstResponseMeta(
    val session_id: String? = null,
    val status_code: Int = 0,
    val message: String? = null,
    val billing: AstBillingInfo? = null
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}

/** 计费/用量信息 */
data class AstBillingInfo(
    /** 计费项列表 */
    val items: List<AstBillingItem>? = null,
    /** 音频时长 (ms) */
    val duration_msec: Int = 0
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}

/** 计费项 */
data class AstBillingItem(
    /** 计费单位类型: output_text_tokens / output_audio_tokens / input_audio_tokens */
    val unit: String? = null,
    /** 数量 */
    val quantity: Double = 0.0
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}
