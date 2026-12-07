package com.jieli.ai.glasses.tool.ai.doubao.chat.llm.model.request

import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig
import com.jieli.ai.glasses.tool.ai.doubao.chat.fc.Tool
import com.jieli.ai.glasses.tool.ai.doubao.chat.model.request.ChatMessage
import com.jieli.ai.glasses.tool.ai.doubao.chat.model.request.ThinkingConfig

/**
 * ChatLlmParam - 大模型对话请求参数
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: Chat Completions 请求参数, 调用方自行维护 messages 历史以支持多轮与 Function Calling 回填
 */
data class ChatLlmParam(
    /**
     * 方舟 API Key
     */
    val apiKey: String,
    /**
     * 模型 ID (Model ID)
     */
    val model: String = AIConfig.ARK_DEFAULT_MODEL,
    /**
     * 消息历史 (system/user/assistant/tool)
     */
    val messages: List<ChatMessage>,
    /**
     * 是否流式输出
     */
    val stream: Boolean = true,
    /**
     * 最大输出 Token 数 (可选)
     */
    val maxTokens: Int? = null,
    /**
     * 采样温度 (可选)
     */
    val temperature: Float? = null,
    /**
     * Function Calling 工具列表 (可选)
     */
    val tools: List<Tool>? = null,
    /**
     * 工具选择策略: auto / none / required (可选)
     */
    val toolChoice: String? = null,
    /**
     * 深度思考配置 (可选), 为 null 时不传该字段, 由模型默认策略决定
     */
    val thinking: ThinkingConfig? = null
) {
    /**
     * 脱敏输出
     *
     * 本类会被整对象打进日志(见 `ChatLlm.start`), 而 [apiKey] 是凭证、[messages] 是整轮对话内容 ——
     * data class 默认的 toString 会把两者一起写出去, 而日志文件可以导出分享给他人。
     */
    override fun toString(): String =
        "ChatLlmParam(apiKey=***, model=$model, messages=${messages.size}, " +
                "stream=$stream, tools=${tools?.size ?: 0}, toolChoice=$toolChoice)"
}