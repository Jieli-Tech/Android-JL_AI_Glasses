package com.jieli.ai.glasses.tool.ai.doubao.chat.llm

import android.text.TextUtils
import com.google.gson.JsonSyntaxException
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig
import com.jieli.ai.glasses.tool.ai.doubao.chat.fc.ToolCall
import com.jieli.ai.glasses.tool.ai.doubao.chat.fc.ToolCallFunction
import com.jieli.ai.glasses.tool.ai.doubao.chat.llm.model.request.ChatLlmParam
import com.jieli.ai.glasses.tool.ai.doubao.chat.llm.model.response.ChatLlmResult
import com.jieli.ai.glasses.tool.ai.doubao.chat.model.request.ChatCompletionRequest
import com.jieli.ai.glasses.tool.ai.doubao.chat.model.response.ChatCompletionChunk
import com.jieli.ai.glasses.tool.ai.doubao.chat.model.response.ChatCompletionResponse
import com.jieli.ai.glasses.tool.ai.doubao.chat.model.response.ChatUsage
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSource
import java.io.IOException
import java.util.LinkedHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * ChatLlm - 豆包大模型对话引擎
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: 通过方舟 Chat Completions API 实现对话, 支持流式输出 (SSE)、Function Calling 与多模态消息
 */
class ChatLlm {

    companion object {
        private const val TAG = "ChatLlm"

        private const val HEADER_AUTHORIZATION = "Authorization"
        private const val HEADER_CONTENT_TYPE = "Content-Type"
        private const val HEADER_ACCEPT = "Accept"
        private const val MEDIA_TYPE_JSON = "application/json; charset=utf-8"
        private const val MEDIA_TYPE_SSE = "text/event-stream"

        private const val SSE_DATA_PREFIX = "data:"
        private const val SSE_DONE = "[DONE]"
    }

    /**
     * 工作状态
     */
    private val workState = StateResult<Wrapper>(AIConfig.OP_CHAT)

    /**
     * 工作线程池
     */
    private var workPool: ExecutorService? = null

    /**
     * 当前请求 (用于停止时取消)
     */
    @Volatile
    private var currentCall: Call? = null

    fun isWorking(): Boolean = workState.state == StateResult.STATE_WORKING

    /**
     * 发起大模型对话请求
     *
     * @param param 对话请求参数
     * @param callback 结果回调
     */
    fun start(param: ChatLlmParam, callback: OnChatLlmCallback) {
        if (isWorking()) {
            val code = ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS
            callbackStop(callback, code, ErrorCode.code2Msg(code))
            return
        }
        // Reset state so a previous session's STOP state won't block this session's callbacks.
        workState.state = StateResult.STATE_IDLE
        if (TextUtils.isEmpty(param.apiKey)) {
            callbackStop(callback, ErrorCode.SUB_ERR_PARAMETER, "ARK API Key is empty.")
            return
        }
        if (param.messages.isEmpty()) {
            callbackStop(callback, ErrorCode.SUB_ERR_PARAMETER, "Messages is empty.")
            return
        }
        workState.data = Wrapper(param, callback)
        callbackWorking(callback)
        JL_Log.d(TAG, "start", "$param")
        // 计时锚点: 用于把「设备端 5s 超时了 LLM 还没出字」拆开定位是慢在哪一段
        val submitAt = System.currentTimeMillis()
        obtainPool().submit {
            val requestAt = System.currentTimeMillis()
            JL_Log.i(
                TAG, "start",
                "request begin. dispatch=${requestAt - submitAt}ms, " +
                        "messages=${param.messages.size}, tools=${param.tools?.size ?: 0}, stream=${param.stream}"
            )
            if (param.stream) {
                requestStreamByUrl(param, callback, requestAt)
            } else {
                requestByUrl(param, callback, requestAt)
            }
        }
    }

    /**
     * 停止对话请求
     *
     * 只取消当前在途请求, **不关线程池** —— 池子跨轮复用, 后续 [start] 直接入队
     * (Function Calling 的下一轮就是在上一次的调用栈里紧接着发起的)。
     */
    fun stop() {
        if (isWorking()) {
            currentCall?.cancel()
            callbackStop(getCallback(), ErrorCode.SUB_ERR_OPERATION_CANCEL, "User cancels.")
        }
    }

    /**
     * 释放本实例 (停止请求并关闭线程池, 之后不可再用)
     *
     * 由持有方 ([com.jieli.ai.glasses.tool.ai.doubao.chat.ChatClient.release]) 调用;
     * 请求收尾路径一律不要关池, 原因见 [callbackStop] 的注释。
     */
    fun release() {
        stop()
        shutdownPool()
    }

    /**
     * 同步发起流式对话 HTTP 请求 (SSE)
     *
     * @param requestAt 请求发起时刻, 仅用于计时日志
     */
    private fun requestStreamByUrl(param: ChatLlmParam, callback: OnChatLlmCallback, requestAt: Long) {
        val body = buildRequest(param).toString()
            .toRequestBody(MEDIA_TYPE_JSON.toMediaType())
        try {
            val builder = Request.Builder()
                .url(AIConfig.ARK_API_URL)
                .post(body)
                .header(HEADER_AUTHORIZATION, "Bearer ${param.apiKey}")
                .header(HEADER_CONTENT_TYPE, MEDIA_TYPE_JSON)
                .header(HEADER_ACCEPT, MEDIA_TYPE_SSE)
            val call = AIConfig.arkHttpClient.newCall(builder.build())
            currentCall = call
            call.execute().use { response ->
                // execute() 返回时响应头已到; 这段耗时 = DNS/TCP/TLS 握手 + 服务端排队(首字节前)
                val responseAt = System.currentTimeMillis()
                JL_Log.i(
                    TAG, "requestStreamByUrl",
                    "response in ${responseAt - requestAt}ms. code=${response.code}"
                )
                if (!response.isSuccessful) {
                    val bodyString = response.body?.string()
                    callbackStop(
                        callback, ErrorCode.SUB_ERR_IO_EXCEPTION,
                        "Service reply an bad code(${response.code}). $bodyString"
                    )
                    return
                }
                val source = response.body?.source()
                if (source == null) {
                    callbackStop(callback, ErrorCode.SUB_ERR_NOT_FOUND_DATA, "No Response Body.")
                    return
                }
                handleSseStream(source, callback, requestAt, responseAt)
            }
        } catch (e: IOException) {
            // 网络类失败(DNS/连接/读写超时/连接被中断等)单列一码: 上层据此给用户「网络不太顺畅」而不是
            // 「我理解不了」。OkHttp 的失败一律抛 IOException 子类, 这里比 catch(Exception) 更准。
            JL_Log.w(TAG, "requestStreamByUrl", "failed after ${System.currentTimeMillis() - requestAt}ms. $e")
            callbackStop(callback, ErrorCode.SUB_ERR_IO_EXCEPTION, "Failed to request chat. $e")
        } catch (e: Exception) {
            JL_Log.w(TAG, "requestStreamByUrl", "failed after ${System.currentTimeMillis() - requestAt}ms. $e")
            callbackStop(callback, ErrorCode.SUB_ERR_OP_FAILED, "Failed to request chat. $e")
        } finally {
            currentCall = null
        }
    }

    /**
     * 解析 SSE 流
     *
     * @param requestAt 请求发起时刻, @param responseAt 响应头到达时刻 (仅用于计时日志)
     */
    private fun handleSseStream(
        source: BufferedSource,
        callback: OnChatLlmCallback,
        requestAt: Long,
        responseAt: Long
    ) {
        val contentBuilder = StringBuilder()
        val toolCallMap = LinkedHashMap<Int, ToolCallAccumulator>()
        var finishReason: String? = null
        var usage: ChatUsage? = null
        // 首包计时/统计: 只有 tool_call 没有 content 时「一直没有首 token」是正常现象, 靠这些日志区分
        var contentChunks = 0
        var firstContentLogged = false
        var firstToolCallLogged = false

        while (true) {
            val line = source.readUtf8Line() ?: break
            if (!line.startsWith(SSE_DATA_PREFIX)) continue
            val data = line.removePrefix(SSE_DATA_PREFIX).trim()
            if (data.isEmpty()) continue
            if (data == SSE_DONE) break
            val chunk = try {
                AIConfig.gson.fromJson(data, ChatCompletionChunk::class.java)
            } catch (_: JsonSyntaxException) {
                continue
            }
            val error = chunk.error
            if (error != null) {
                callbackStop(callback, ErrorCode.SUB_ERR_OP_FAILED, error.toString())
                return
            }
            chunk.usage?.let { usage = it }
            val choice = chunk.choices?.firstOrNull() ?: continue
            choice.finishReason?.let { finishReason = it }
            val delta = choice.delta ?: continue
            delta.content?.takeIf { it.isNotEmpty() }?.let { text ->
                if (!firstContentLogged) {
                    firstContentLogged = true
                    val now = System.currentTimeMillis()
                    JL_Log.i(
                        TAG, "handleSseStream",
                        "first content token in ${now - responseAt}ms " +
                                "(since request ${now - requestAt}ms)"
                    )
                }
                contentChunks++
                contentBuilder.append(text)
                callbackDelta(callback, text)
            }
            delta.toolCalls?.forEach { toolCall ->
                if (!firstToolCallLogged) {
                    firstToolCallLogged = true
                    val now = System.currentTimeMillis()
                    JL_Log.i(
                        TAG, "handleSseStream",
                        "first tool_call in ${now - responseAt}ms (since request ${now - requestAt}ms)"
                    )
                }
                val index = toolCall.index ?: 0
                val accumulator = toolCallMap.getOrPut(index) { ToolCallAccumulator() }
                accumulator.merge(toolCall)
            }
        }

        val toolCalls = if (toolCallMap.isEmpty()) {
            null
        } else {
            toolCallMap.values.map { it.toToolCall() }
        }
        val now = System.currentTimeMillis()
        JL_Log.i(
            TAG, "handleSseStream",
            "stream end in ${now - requestAt}ms. contentChunks=$contentChunks, " +
                    "contentLen=${contentBuilder.length}, toolCalls=${toolCalls?.size ?: 0}, " +
                    "finishReason=$finishReason, " +
                    "tokens=${usage?.promptTokens}/${usage?.completionTokens}/${usage?.totalTokens}"
        )
        if (contentChunks == 0 && toolCalls == null) {
            // 一个包都没出: 多半是服务端排队/限流导致流被截断, 配合上面的 response/first token 日志定位
            JL_Log.w(TAG, "handleSseStream", "empty stream: no content and no tool_calls.")
        }
        callbackFinish(
            callback,
            ChatLlmResult(
                content = contentBuilder.toString(),
                toolCalls = toolCalls,
                finishReason = finishReason,
                promptTokens = usage?.promptTokens,
                completionTokens = usage?.completionTokens,
                totalTokens = usage?.totalTokens
            )
        )
        callbackStop(callback, ErrorCode.ERR_NONE, "Success")
    }

    /**
     * 同步发起非流式对话 HTTP 请求
     */
    /**
     * 同步发起非流式对话 HTTP 请求
     *
     * @param requestAt 请求发起时刻, 仅用于计时日志
     */
    private fun requestByUrl(param: ChatLlmParam, callback: OnChatLlmCallback, requestAt: Long) {
        val body = buildRequest(param).toString()
            .toRequestBody(MEDIA_TYPE_JSON.toMediaType())
        try {
            val builder = Request.Builder()
                .url(AIConfig.ARK_API_URL)
                .post(body)
                .header(HEADER_AUTHORIZATION, "Bearer ${param.apiKey}")
                .header(HEADER_CONTENT_TYPE, MEDIA_TYPE_JSON)
            val call = AIConfig.arkHttpClient.newCall(builder.build())
            currentCall = call
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val bodyString = response.body?.string()
                    callbackStop(
                        callback, ErrorCode.SUB_ERR_IO_EXCEPTION,
                        "Service reply an bad code(${response.code}). $bodyString"
                    )
                    return
                }
                val bodyString = response.body?.string()
                if (bodyString.isNullOrEmpty()) {
                    callbackStop(callback, ErrorCode.SUB_ERR_NOT_FOUND_DATA, "No Response Body.")
                    return
                }
                val r = try {
                    AIConfig.gson.fromJson(bodyString, ChatCompletionResponse::class.java)
                } catch (_: JsonSyntaxException) {
                    callbackStop(callback, ErrorCode.SUB_ERR_PARSE_DATA, "Failed to parse data. $bodyString")
                    return
                }
                val error = r.error
                if (error != null) {
                    callbackStop(callback, ErrorCode.SUB_ERR_OP_FAILED, error.toString())
                    return
                }
                val choice = r.choices?.firstOrNull()
                val message = choice?.message
                val content = message?.content.orEmpty()
                if (content.isEmpty() && message?.toolCalls.isNullOrEmpty()) {
                    callbackStop(callback, ErrorCode.SUB_ERR_RESPONSE_BAD_RESULT, "No answer.")
                    return
                }
                val usage = r.usage
                callbackFinish(
                    callback,
                    ChatLlmResult(
                        content = content,
                        toolCalls = message?.toolCalls,
                        finishReason = choice?.finishReason,
                        promptTokens = usage?.promptTokens,
                        completionTokens = usage?.completionTokens,
                        totalTokens = usage?.totalTokens
                    )
                )
                JL_Log.i(
                    TAG, "requestByUrl",
                    "done in ${System.currentTimeMillis() - requestAt}ms. contentLen=${content.length}"
                )
                callbackStop(callback, ErrorCode.ERR_NONE, "Success")
            }
        } catch (e: IOException) {
            // 同 requestStreamByUrl: 网络类失败单列 SUB_ERR_IO_EXCEPTION
            JL_Log.w(TAG, "requestByUrl", "failed after ${System.currentTimeMillis() - requestAt}ms. $e")
            callbackStop(callback, ErrorCode.SUB_ERR_IO_EXCEPTION, "Failed to request chat. $e")
        } catch (e: Exception) {
            JL_Log.w(TAG, "requestByUrl", "failed after ${System.currentTimeMillis() - requestAt}ms. $e")
            callbackStop(callback, ErrorCode.SUB_ERR_OP_FAILED, "Failed to request chat. $e")
        } finally {
            currentCall = null
        }
    }

    /**
     * 构建 Chat Completions 请求体
     */
    private fun buildRequest(param: ChatLlmParam): ChatCompletionRequest {
        return ChatCompletionRequest(
            model = param.model,
            messages = param.messages,
            stream = param.stream,
            maxTokens = param.maxTokens,
            temperature = param.temperature,
            tools = param.tools,
            toolChoice = param.toolChoice,
            thinking = param.thinking
        )
    }

    private fun obtainPool(): ExecutorService {
        val pool = workPool
        if (pool == null || pool.isShutdown) {
            val newPool = Executors.newSingleThreadExecutor()
            workPool = newPool
            return newPool
        }
        return pool
    }

    /**
     * 关闭线程池 (仅 [release] 调用)
     *
     * `shutdownNow()` 会丢弃队列中尚未开始的任务, 所以**绝不能在请求收尾路径上调用** ——
     * Function Calling 的下一轮请求就是在上一轮的收尾回调里 [start] 入队的, 一关就丢。
     */
    private fun shutdownPool() {
        workPool?.let {
            if (!it.isShutdown) it.shutdownNow()
        }
        workPool = null
    }

    private fun callbackWorking(callback: OnChatLlmCallback?) {
        if (workState.state == StateResult.STATE_WORKING) return
        workState.state = StateResult.STATE_WORKING
        workState.code = 0
        workState.progress = 0f
        callback?.onStart()
    }

    private fun callbackDelta(callback: OnChatLlmCallback?, text: String) {
        if (callback == null || workState.state != StateResult.STATE_WORKING) return
        callback.onDelta(text)
    }

    private fun callbackFinish(callback: OnChatLlmCallback?, result: ChatLlmResult) {
        if (callback == null || workState.state != StateResult.STATE_WORKING) return
        callback.onFinish(result)
    }

    private fun callbackStop(callback: OnChatLlmCallback?, code: Int, message: String?) {
        if (workState.state == StateResult.STATE_STOP) return
        JL_Log.i(TAG, "callbackStop", "code: ${CommonUtil.formatInt(code)}, $message")
        workState.state = StateResult.STATE_STOP
        // 这里**不能**关线程池: onStop 链路上 ChatClient 会接着跑 Function Calling 并在同一条调用栈里
        // 再次 llm.start() 发起下一轮 —— 此时新任务刚排进当前 workPool 的队列, 若在此 shutdownNow()
        // 它会被当作「未开始执行的任务」直接丢弃, 下一轮请求永远不会发出且没有任何日志
        // (表现为工具调用后整轮卡死)。线程池生命周期与实例一致, 由 release() 统一释放。
        callback?.onStop(code, message)
    }

    private fun getCallback(): OnChatLlmCallback? = workState.data?.callback

    /**
     * 流式工具调用分片累积器
     */
    private class ToolCallAccumulator {
        private var id: String? = null
        private var type: String? = null
        private var name: String? = null
        private val arguments = StringBuilder()

        fun merge(toolCall: ToolCall) {
            toolCall.id?.let { id = it }
            toolCall.type?.let { type = it }
            toolCall.function?.name?.let { name = it }
            toolCall.function?.arguments?.let { arguments.append(it) }
        }

        fun toToolCall(): ToolCall {
            return ToolCall(
                id = id,
                type = type,
                function = ToolCallFunction(name = name, arguments = arguments.toString())
            )
        }
    }

    private class Wrapper(
        val param: ChatLlmParam,
        val callback: OnChatLlmCallback
    )
}
