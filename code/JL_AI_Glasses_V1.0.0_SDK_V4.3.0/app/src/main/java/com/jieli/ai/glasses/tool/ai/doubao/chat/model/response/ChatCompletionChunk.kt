package com.jieli.ai.glasses.tool.ai.doubao.chat.model.response

import com.google.gson.annotations.SerializedName
import com.jieli.ai.glasses.tool.ai.doubao.chat.fc.ToolCall

/**
 * ChatCompletionChunk - 豆包方舟 Chat Completions 流式响应分片
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: 对应 stream=true 时 SSE 中 data 行的 JSON 内容
 */
data class ChatCompletionChunk(
    /**
     * 请求 ID
     */
    val id: String?,
    /**
     * 生成结果列表
     */
    val choices: List<ChatChunkChoice>?,
    /**
     * Token 用量统计 (最后一个分片返回)
     */
    val usage: ChatUsage?,
    /**
     * 错误信息 (请求失败时返回)
     */
    val error: ChatError?
)

/**
 * 流式分片中的单条结果
 */
data class ChatChunkChoice(
    /**
     * 结果序号
     */
    val index: Int?,
    /**
     * 增量内容
     */
    val delta: ChatDelta?,
    /**
     * 结束原因: stop / length / tool_calls / ...
     */
    @SerializedName("finish_reason")
    val finishReason: String?
)

/**
 * 增量内容
 */
data class ChatDelta(
    /**
     * 消息角色
     */
    val role: String?,
    /**
     * 文本增量
     */
    val content: String?,
    /**
     * 工具调用增量 (分片累积)
     */
    @SerializedName("tool_calls")
    val toolCalls: List<ToolCall>?,
    /**
     * 思考内容增量 (推理模型返回)
     */
    @SerializedName("reasoning_content")
    val reasoningContent: String?
)
