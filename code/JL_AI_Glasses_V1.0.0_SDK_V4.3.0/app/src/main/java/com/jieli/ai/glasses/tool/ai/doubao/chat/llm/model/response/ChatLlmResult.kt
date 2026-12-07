package com.jieli.ai.glasses.tool.ai.doubao.chat.llm.model.response

import com.jieli.ai.glasses.tool.ai.doubao.chat.fc.ToolCall

/**
 * ChatLlmResult - 大模型对话结果
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: 完整回复结果, 含文本与工具调用
 */
data class ChatLlmResult(
    /**
     * 回复文本内容
     */
    val content: String,
    /**
     * 模型发起的工具调用 (无则返回 null)
     */
    val toolCalls: List<ToolCall>?,
    /**
     * 结束原因: stop / length / tool_calls / ...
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