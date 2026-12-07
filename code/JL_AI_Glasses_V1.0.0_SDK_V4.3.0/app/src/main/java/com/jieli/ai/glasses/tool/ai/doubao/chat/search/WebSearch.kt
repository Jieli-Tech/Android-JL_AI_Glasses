package com.jieli.ai.glasses.tool.ai.doubao.chat.search

import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig
import com.jieli.ai.glasses.tool.ai.doubao.basic.AiKeys
import com.jieli.ai.glasses.tool.ai.doubao.chat.search.model.request.WebSearchRequest
import com.jieli.ai.glasses.tool.ai.doubao.chat.search.model.response.WebSearchResponse
import com.jieli.bluetooth.utils.JL_Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * WebSearch - 方舟联网搜索 (联网内容插件)
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/15
 * note: 走方舟 **Responses API** (`/api/v3/responses`) + 内置工具 `{"type":"web_search"}` ——
 *       方舟的联网内容插件只在这个接口上提供, Chat Completions 的 tools 只认自定义函数。
 *       用前需在方舟控制台开通「联网内容插件」, 否则服务端会直接报错(错误信息会打进日志)。
 *
 * **阻塞式设计**: 调用方是 FC 的工具线程(本就同步阻塞、且必须自带超时), 这里不再包一层
 * 异步回调 —— 整条链路只有一次 HTTP 往返, 用 OkHttp 的 `callTimeout` 兜住上界即可。
 * 与之配套的两件事由调用方负责: ①给本轮 SDK 看门狗放宽预算(搜索要再调一次大模型, 秒级);
 * ②拿到结果后**回填给对话模型**总结成口语短句(搜索结果是一整段文字, 不适合直接播报)。
 */
class WebSearch {

    companion object {
        private const val TAG = "WebSearch"

        private const val HEADER_AUTHORIZATION = "Authorization"
        private const val HEADER_CONTENT_TYPE = "Content-Type"
        private const val MEDIA_TYPE_JSON = "application/json; charset=utf-8"

        /**
         * 失败日志里原文的最大长度 (服务端的报错说明通常在前几百字节)
         */
        private const val MAX_LOG_BODY_LEN = 300
    }

    /**
     * 联网搜索 (阻塞当前线程)
     *
     * @param query 搜索问题 (直接口语化传入即可, 服务端会自己改写关键词)
     * @param timeoutMillis 最长等待毫秒 (整次 HTTP 往返, 含服务端搜索耗时)
     * @return 搜索到的答案文本; 未开通插件/无结果/超时/失败返回 null
     */
    fun search(query: String, timeoutMillis: Long): String? {
        val apiKey = AiKeys.ark()
        if (apiKey.isEmpty()) {
            JL_Log.w(TAG, "search", "ARK API Key is empty, give up.")
            return null
        }
        if (query.isBlank()) return null
        val startedAt = System.currentTimeMillis()
        val request = WebSearchRequest.of(
            model = AIConfig.ARK_SEARCH_MODEL,
            query = query,
            maxKeyword = AIConfig.ARK_SEARCH_MAX_KEYWORD
        )
        val body = AIConfig.gson.toJson(request)
            .toRequestBody(MEDIA_TYPE_JSON.toMediaType())
        val httpRequest = Request.Builder()
            .url(AIConfig.ARK_RESPONSES_URL)
            .post(body)
            .header(HEADER_AUTHORIZATION, "Bearer $apiKey")
            .header(HEADER_CONTENT_TYPE, MEDIA_TYPE_JSON)
            .build()
        // 单独的客户端: 复用连接池与拦截器, 只把"整次调用"的上界收到本工具的超时上
        // (arkHttpClient 的读超时是 60s, 对语音链路太宽)
        val client: OkHttpClient = AIConfig.arkHttpClient.newBuilder()
            .callTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
            .build()
        return try {
            client.newCall(httpRequest).execute().use { response ->
                val bodyString = response.body?.string()
                val cost = System.currentTimeMillis() - startedAt
                if (!response.isSuccessful) {
                    // 最常见的是「联网内容插件未开通」: 方舟会回 4xx + 明确说明, 原样打进日志
                    JL_Log.w(
                        TAG, "search",
                        "http ${response.code} in ${cost}ms. body=${bodyString.orEmpty().take(MAX_LOG_BODY_LEN)}"
                    )
                    return null
                }
                if (bodyString.isNullOrEmpty()) {
                    JL_Log.w(TAG, "search", "empty body in ${cost}ms.")
                    return null
                }
                val result = try {
                    AIConfig.gson.fromJson(bodyString, WebSearchResponse::class.java)
                } catch (e: Exception) {
                    JL_Log.w(TAG, "search", "parse failed in ${cost}ms. $e")
                    return null
                }
                result?.error?.let {
                    JL_Log.w(TAG, "search", "service error in ${cost}ms. code=${it.code}, message=${it.message}")
                    return null
                }
                val answer = result?.answer().orEmpty()
                if (answer.isBlank()) {
                    // 认不出答案结构时把原文打出来(截断), 便于对照服务端字段名调整解析
                    JL_Log.w(
                        TAG, "search",
                        "no answer in ${cost}ms. tokens=${result?.usage?.totalTokens}, " +
                                "raw=${bodyString.take(MAX_LOG_BODY_LEN)}"
                    )
                    return null
                }
                JL_Log.i(
                    TAG, "search",
                    "done in ${cost}ms. query=$query, answerLen=${answer.length}, " +
                            "tokens=${result?.usage?.totalTokens}"
                )
                answer
            }
        } catch (e: Exception) {
            JL_Log.w(
                TAG, "search",
                "request failed after ${System.currentTimeMillis() - startedAt}ms. $e"
            )
            null
        }
    }
}
