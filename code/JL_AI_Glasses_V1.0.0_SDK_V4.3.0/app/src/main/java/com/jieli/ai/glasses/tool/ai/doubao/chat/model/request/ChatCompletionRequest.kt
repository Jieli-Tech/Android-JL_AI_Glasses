package com.jieli.ai.glasses.tool.ai.doubao.chat.model.request

import com.google.gson.annotations.SerializedName
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig
import com.jieli.ai.glasses.tool.ai.doubao.chat.fc.Tool
import com.jieli.ai.glasses.tool.ai.doubao.chat.fc.ToolCall

/**
 * ChatCompletionRequest - 豆包方舟 Chat Completions 请求
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: 对应 POST /api/v3/chat/completions, 支持流式、Function Calling 与多模态
 */
data class ChatCompletionRequest(
    /**
     * 模型 ID (Model ID)
     */
    val model: String,
    /**
     * 消息列表 (支持 system/user/assistant/tool 角色)
     */
    val messages: List<ChatMessage>,
    /**
     * 是否流式输出
     */
    val stream: Boolean = false,
    /**
     * 最大输出 Token 数
     */
    @SerializedName("max_tokens")
    val maxTokens: Int? = null,
    /**
     * 采样温度
     */
    val temperature: Float? = null,
    /**
     * Function Calling 工具列表
     */
    val tools: List<Tool>? = null,
    /**
     * 工具选择策略: auto / none / required
     */
    @SerializedName("tool_choice")
    val toolChoice: String? = null,
    /**
     * 深度思考配置 (可选)
     *
     * 方舟非 OpenAI 标准字段: 直发 JSON 时放顶层即可 (用 OpenAI SDK 需放 extra_body)。
     * 为 null 时 Gson 不序列化该字段, 由模型自身的默认策略决定。
     */
    val thinking: ThinkingConfig? = null
) {
    override fun toString(): String = AIConfig.gson.toJson(this)
}

/**
 * 深度思考配置 (方舟 `thinking` 字段)
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/10
 * note: 与 `reasoning_effort` 互斥 —— 传 [TYPE_DISABLED] 时不能再传 low/medium/high/xhigh/max,
 *       否则方舟返回 400 InvalidParameter; 本身不支持该字段的模型(如 xxx-thinking 系列)传入同样报 400,
 *       换模型时需一并确认该模型是否支持 thinking。
 */
data class ThinkingConfig(
    /**
     * 思考强度: enabled=强制思考 / disabled=强制不思考 / auto=由模型自行判断(部分模型支持)
     */
    val type: String
) {
    companion object {
        const val TYPE_ENABLED = "enabled"
        const val TYPE_DISABLED = "disabled"
        const val TYPE_AUTO = "auto"

        /**
         * 关闭深度思考 (语音助手场景默认)
         *
         * 对话是实时语音链路, 用户说完到听见应答之间的等待里, 思考阶段会让首包被白白拖后数十秒;
         * 且思考内容按输出 token 计费 —— 本链路的问答/工具选择也不需要它。
         */
        val DISABLED = ThinkingConfig(TYPE_DISABLED)
    }
}

/**
 * 单条消息
 */
data class ChatMessage(
    /**
     * 消息角色: system / user / assistant / tool
     */
    val role: String,
    /**
     * 消息内容: 纯文本为 String, 多模态为 List<ChatContentPart>
     */
    val content: Any? = null,
    /**
     * 消息名称 (可选)
     */
    val name: String? = null,
    /**
     * 模型发起的工具调用 (assistant 角色)
     */
    @SerializedName("tool_calls")
    val toolCalls: List<ToolCall>? = null,
    /**
     * 工具调用 ID (tool 角色, 回填工具结果时使用)
     */
    @SerializedName("tool_call_id")
    val toolCallId: String? = null
) {
    companion object {
        const val ROLE_SYSTEM = "system"
        const val ROLE_USER = "user"
        const val ROLE_ASSISTANT = "assistant"
        const val ROLE_TOOL = "tool"

        fun system(text: String): ChatMessage = ChatMessage(ROLE_SYSTEM, text)

        fun user(text: String): ChatMessage = ChatMessage(ROLE_USER, text)

        fun user(parts: List<ChatContentPart>): ChatMessage = ChatMessage(ROLE_USER, parts)

        fun assistant(content: String? = null, toolCalls: List<ToolCall>? = null): ChatMessage =
            ChatMessage(ROLE_ASSISTANT, content, toolCalls = toolCalls)

        fun tool(toolCallId: String, result: String): ChatMessage =
            ChatMessage(ROLE_TOOL, result, toolCallId = toolCallId)
    }
}

/**
 * 消息内容片段 (文本 / 图片)
 */
data class ChatContentPart(
    /**
     * 内容类型: text / image_url
     */
    val type: String,
    /**
     * 文本内容 (type=text 时使用)
     */
    val text: String? = null,
    /**
     * 图片内容 (type=image_url 时使用)
     */
    @SerializedName("image_url")
    val imageUrl: ChatImageUrl? = null
) {
    companion object {
        const val TYPE_TEXT = "text"
        const val TYPE_IMAGE_URL = "image_url"

        fun text(text: String): ChatContentPart = ChatContentPart(TYPE_TEXT, text = text)

        fun image(url: String, detail: String? = null): ChatContentPart =
            ChatContentPart(TYPE_IMAGE_URL, imageUrl = ChatImageUrl(url, detail))
    }
}

/**
 * 图片内容
 */
data class ChatImageUrl(
    /**
     * 图片地址: 公网 URL 或 data:image/{mime};base64,{data} 格式
     */
    val url: String,
    /**
     * 图片理解精细度: low / high / xhigh
     */
    val detail: String? = null
)
