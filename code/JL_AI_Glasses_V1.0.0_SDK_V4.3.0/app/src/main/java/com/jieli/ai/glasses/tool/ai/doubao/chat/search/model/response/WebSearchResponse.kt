package com.jieli.ai.glasses.tool.ai.doubao.chat.search.model.response

import com.google.gson.annotations.SerializedName

/**
 * WebSearchResponse - 方舟 Responses API 联网搜索响应体
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/15
 * note: 只声明本链路用得到的字段 —— 最终答案在 `output` 数组里 (message 类型的元素的
 *       `content` 里 type=output_text 的 text); 搜索过程还会往 output 里塞
 *       `web_search_call` / `web_search_tool_result` 等元素, 解析时按类型挑。
 *       [answer] 做了兜底: 认不出 output_text 时退而取所有 content[].text, 免得换个
 *       服务端字段名就整条链路拿不到内容。
 */
data class WebSearchResponse(
    /**
     * 响应 ID
     */
    val id: String? = null,
    /**
     * 模型 ID
     */
    val model: String? = null,
    /**
     * 输出元素列表 (消息 / 联网调用 / 联网结果 ...)
     */
    val output: List<Output>? = null,
    /**
     * 错误信息 (成功时为 null)
     */
    val error: ApiError? = null,
    /**
     * 用量统计
     */
    val usage: Usage? = null
) {
    /**
     * 输出元素
     */
    data class Output(
        /**
         * 元素类型: message / web_search_call / web_search_tool_result ...
         */
        val type: String? = null,
        /**
         * 内容列表 (type=message 时使用)
         */
        val content: List<Content>? = null
    )

    /**
     * 内容片段
     */
    data class Content(
        /**
         * 片段类型: output_text / ...
         */
        val type: String? = null,
        /**
         * 文本内容
         */
        val text: String? = null
    )

    /**
     * 错误信息
     */
    data class ApiError(
        val code: String? = null,
        val message: String? = null
    )

    /**
     * 用量统计
     */
    data class Usage(
        @SerializedName("total_tokens")
        val totalTokens: Int? = null
    )

    /**
     * 取出最终答案
     *
     * 优先拼 `message` 元素里的 `output_text`; 一个都没有时退回所有元素的所有 `text`
     * (兼容服务端字段/类型名调整), 仍为空则返回空串 —— 由调用方按"没查到"处理。
     */
    fun answer(): String {
        val outputs = output.orEmpty()
        val fromMessages = outputs
            .filter { it.type == null || it.type == TYPE_MESSAGE }
            .flatMap { it.content.orEmpty() }
            .filter { it.type == null || it.type == TYPE_OUTPUT_TEXT }
            .mapNotNull { it.text?.takeIf { text -> text.isNotBlank() } }
        val texts = fromMessages.ifEmpty {
            outputs.flatMap { it.content.orEmpty() }
                .mapNotNull { it.text?.takeIf { text -> text.isNotBlank() } }
        }
        return texts.joinToString(separator = "\n").trim()
    }

    companion object {
        const val TYPE_MESSAGE = "message"
        const val TYPE_OUTPUT_TEXT = "output_text"
    }
}
