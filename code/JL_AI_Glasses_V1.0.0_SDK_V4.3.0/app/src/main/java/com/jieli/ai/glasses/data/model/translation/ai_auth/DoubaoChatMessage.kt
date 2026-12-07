package com.jieli.ai.glasses.data.model.translation.ai_auth

import com.google.gson.Gson

/**
 * DoubaoChatMessage
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/9/4 11:18
 * note: 豆包对话鉴权信息
 */
data class DoubaoChatMessage(
    /**
     * AI对话的API KEY
     */
    var apiKey: String = "",
){

    override fun toString(): String {
        return Gson().toJson(this)
    }
}
