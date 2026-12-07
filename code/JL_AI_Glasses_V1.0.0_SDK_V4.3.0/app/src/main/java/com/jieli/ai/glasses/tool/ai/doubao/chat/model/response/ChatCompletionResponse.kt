package com.jieli.ai.glasses.tool.ai.doubao.chat.model.response

import com.google.gson.annotations.SerializedName
import com.jieli.ai.glasses.tool.ai.doubao.chat.fc.ToolCall

/**
 * ChatCompletionResponse - 豆包方舟 Chat Completions 非流式响应
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: 对应 stream=false 的响应体
 */
data class ChatCompletionResponse(
    /**
     * 请求 ID
     */
    val id: String?,
    /**
     * 生成结果列表
     */
    val choices: List<ChatChoice>?,
    /**
     * Token 用量统计
     */
    val usage: ChatUsage?,
    /**
     * 错误信息 (请求失败时返回)
     */
    val error: ChatError?
)

/**
 * 单条生成结果
 */
data class ChatChoice(
    /**
     * 结果序号
     */
    val index: Int?,
    /**
     * 生成消息
     */
    val message: ChatResponseMessage?,
    /**
     * 结束原因: stop / length / tool_calls / ...
     */
    @SerializedName("finish_reason")
    val finishReason: String?
)

/**
 * 生成消息
 */
data class ChatResponseMessage(
    /**
     * 消息角色
     */
    val role: String?,
    /**
     * 回复文本内容
     */
    val content: String?,
    /**
     * 模型发起的工具调用
     */
    @SerializedName("tool_calls")
    val toolCalls: List<ToolCall>?,
    /**
     * 思考内容 (推理模型返回)
     */
    @SerializedName("reasoning_content")
    val reasoningContent: String?
)

/**
 * Token 用量统计
 */
data class ChatUsage(
    /**
     * 输入 Token 数
     */
    @SerializedName("prompt_tokens")
    val promptTokens: Int?,
    /**
     * 输出 Token 数
     */
    @SerializedName("completion_tokens")
    val completionTokens: Int?,
    /**
     * 总 Token 数
     */
    @SerializedName("total_tokens")
    val totalTokens: Int?
)

/**
 * 错误信息
 */
data class ChatError(
    /**
     * 错误码
     */
    val code: String?,
    /**
     * 错误描述
     */
    val message: String?,
    /**
     * 错误类型
     */
    val type: String?,
    /**
     * 错误参数
     */
    val param: String?
) {
    override fun toString(): String {
        return "ChatError(code=$code, type=$type, param=$param, message=$message)"
    }
}
