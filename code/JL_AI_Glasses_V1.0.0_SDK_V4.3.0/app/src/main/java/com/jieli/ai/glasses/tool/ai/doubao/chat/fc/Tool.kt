package com.jieli.ai.glasses.tool.ai.doubao.chat.fc

import com.google.gson.JsonObject

/**
 * Tool - Function Calling 工具定义
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: 对应 Chat Completions 请求中的 tools 字段
 */
data class Tool(
    /**
     * 工具类型, 目前仅支持 function
     */
    val type: String = TYPE_FUNCTION,
    /**
     * 函数定义
     */
    val function: Function
) {
    companion object {
        const val TYPE_FUNCTION = "function"

        /**
         * 构建一个函数工具
         *
         * @param name 函数名称 (模型调用时使用)
         * @param description 函数描述 (帮助模型判断何时调用)
         * @param parameters 函数入参 JSON Schema
         */
        fun of(name: String, description: String? = null, parameters: JsonObject? = null): Tool {
            return Tool(TYPE_FUNCTION, Function(name, description, parameters))
        }
    }
}

/**
 * Function - 函数定义
 */
data class Function(
    /**
     * 函数名称
     */
    val name: String,
    /**
     * 函数描述
     */
    val description: String? = null,
    /**
     * 函数入参 JSON Schema
     */
    val parameters: JsonObject? = null
)
