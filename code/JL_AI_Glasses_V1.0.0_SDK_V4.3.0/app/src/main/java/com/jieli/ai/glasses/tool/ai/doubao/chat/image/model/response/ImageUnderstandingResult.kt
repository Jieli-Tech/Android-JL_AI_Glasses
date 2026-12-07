package com.jieli.ai.glasses.tool.ai.doubao.chat.image.model.response

/**
 * ImageUnderstandingResult - 图片理解结果
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: 图片理解结果
 */
data class ImageUnderstandingResult(
    /**
     * 回复文本内容
     */
    val content: String,
    /**
     * 结束原因: stop / length / ...
     */
    val finishReason: String?,
    /**
     * 输入 Token 数
     */
    val promptTokens: Int?,
    /**
     * 输出 Token 数
     */
    val completionTokens: Int?,
    /**
     * 总 Token 数
     */
    val totalTokens: Int?
)