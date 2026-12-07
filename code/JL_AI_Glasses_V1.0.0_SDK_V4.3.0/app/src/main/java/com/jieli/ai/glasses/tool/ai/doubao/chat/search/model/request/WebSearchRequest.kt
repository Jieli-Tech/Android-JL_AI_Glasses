package com.jieli.ai.glasses.tool.ai.doubao.chat.search.model.request

import com.google.gson.annotations.SerializedName

/**
 * WebSearchRequest - 方舟 Responses API 联网搜索请求体
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/15
 * note: 对应 POST [com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig.ARK_RESPONSES_URL];
 *       联网内容插件是方舟的内置工具, 只在 Responses API 上提供 (Chat Completions 的 tools 只认自定义函数)
 */
data class WebSearchRequest(
    /**
     * 模型 ID (Model ID)
     */
    val model: String,
    /**
     * 输入消息列表
     */
    val input: List<Input>,
    /**
     * 内置工具列表 (联网搜索)
     */
    val tools: List<WebSearchTool>,
    /**
     * 是否流式输出 (搜索场景用非流式, 一次拿完整答案)
     */
    val stream: Boolean = false
) {
    /**
     * 输入消息
     */
    data class Input(
        /**
         * 角色, 联网搜索用 user
         */
        val role: String,
        /**
         * 文本内容
         */
        val content: String
    )

    companion object {
        const val ROLE_USER = "user"

        /**
         * 构建一次联网搜索请求
         *
         * @param model 搜索模型 (见 [com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig.ARK_SEARCH_MODEL])
         * @param query 搜索问题
         * @param maxKeyword 单轮最多使用的关键词数
         */
        fun of(model: String, query: String, maxKeyword: Int): WebSearchRequest {
            return WebSearchRequest(
                model = model,
                input = listOf(Input(ROLE_USER, query)),
                tools = listOf(WebSearchTool(maxKeyword = maxKeyword))
            )
        }
    }
}

/**
 * WebSearchTool - 方舟联网内容插件 (内置工具)
 *
 * @param type 工具类型, 固定 web_search
 * @param maxKeyword 单轮最多使用的关键词数 (1~50, 服务端默认 5)
 */
data class WebSearchTool(
    val type: String = TYPE_WEB_SEARCH,
    @SerializedName("max_keyword")
    val maxKeyword: Int? = null
) {
    companion object {
        const val TYPE_WEB_SEARCH = "web_search"
    }
}
