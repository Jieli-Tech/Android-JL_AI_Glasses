package com.jieli.ai.glasses.tool.ai.doubao.chat.fc

/**
 * ToolCall - 模型发起的工具调用
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: 对应 Chat Completions 响应中的 tool_calls 字段;
 *       流式场景下通过 index 关联分片, 非流式场景下 index 为空
 */
data class ToolCall(
    /**
     * 工具调用序号 (仅流式分片时使用, 用于关联同一调用的多个分片)
     */
    val index: Int? = null,
    /**
     * 工具调用 ID (回填结果时作为 tool_call_id)
     */
    val id: String?,
    /**
     * 工具类型, 目前仅支持 function
     */
    val type: String? = TYPE_FUNCTION,
    /**
     * 被调用的函数
     */
    val function: ToolCallFunction?
) {
    companion object {
        const val TYPE_FUNCTION = "function"
    }
}

/**
 * ToolCallFunction - 被调用函数信息
 */
data class ToolCallFunction(
    /**
     * 函数名称
     */
    val name: String?,
    /**
     * 函数入参 (JSON 字符串)
     */
    val arguments: String?
)
