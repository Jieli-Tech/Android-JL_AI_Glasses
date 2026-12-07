package com.jieli.ai.glasses.tool.ai.doubao.chat.image

import android.text.TextUtils
import com.google.gson.JsonSyntaxException
import com.jieli.ai.glasses.data.model.result.OpResult
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig
import com.jieli.ai.glasses.tool.ai.doubao.chat.image.model.request.ImageUnderstandingParam
import com.jieli.ai.glasses.tool.ai.doubao.chat.image.model.response.ImageUnderstandingResult
import com.jieli.ai.glasses.tool.ai.doubao.chat.model.request.ChatCompletionRequest
import com.jieli.ai.glasses.tool.ai.doubao.chat.model.request.ChatContentPart
import com.jieli.ai.glasses.tool.ai.doubao.chat.model.request.ChatImageUrl
import com.jieli.ai.glasses.tool.ai.doubao.chat.model.request.ChatMessage
import com.jieli.ai.glasses.tool.ai.doubao.chat.model.response.ChatCompletionResponse
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * ImageUnderstanding - 豆包大模型图片理解引擎
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: 通过方舟 Chat API 实现图片理解, 支持公网 URL 与 Base64 两种图片传入方式
 */
class ImageUnderstanding {

    companion object {
        private const val TAG = "ImageUnderstanding"

        private const val ROLE_SYSTEM = "system"
        private const val ROLE_USER = "user"

        private const val HEADER_AUTHORIZATION = "Authorization"
        private const val HEADER_CONTENT_TYPE = "Content-Type"
        private const val MEDIA_TYPE_JSON = "application/json; charset=utf-8"
    }

    /**
     * 工作状态
     */
    private val workState = StateResult<Wrapper>(AIConfig.OP_CHAT)

    /**
     * 工作线程池
     */
    private var workPool: ExecutorService? = null

    fun isWorking(): Boolean = workState.state == StateResult.STATE_WORKING

    /**
     * 发起图片理解请求
     *
     * @param param 图片理解请求参数
     * @param callback 结果回调
     */
    fun start(param: ImageUnderstandingParam, callback: OnImageUnderstandingCallback) {
        if (isWorking()) {
            val code = ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS
            callbackStop(callback, code, ErrorCode.code2Msg(code))
            return
        }
        // Reset state so a previous session's STOP state won't block this session's callbacks.
        workState.state = StateResult.STATE_IDLE
        // 一并清掉上一次请求的 Wrapper: 下面的校验失败会直接 callbackStop, 不能把上一次的
        // keepConversation(是否追问) 当成这一次的结论透传出去
        workState.data = null
        if (TextUtils.isEmpty(param.apiKey)) {
            callbackStop(callback, ErrorCode.SUB_ERR_PARAMETER, "ARK API Key is empty.")
            return
        }
        if (param.images.isEmpty()) {
            callbackStop(callback, ErrorCode.SUB_ERR_PARAMETER, "No image input.")
            return
        }
        if (TextUtils.isEmpty(param.prompt)) {
            callbackStop(callback, ErrorCode.SUB_ERR_PARAMETER, "Prompt is empty.")
            return
        }
        workState.data = Wrapper(param, callback)
        callbackWorking(callback)
        // 请求发出这一条用 i 级留档: 排查「识图为什么慢」时要能拿它与响应/设备端 timeout 对照 ——
        // 2026-09-17 那次事故里, 请求发出去之后就再没有下文, 只有这条能证明"App 已经发了、还在等"
        JL_Log.i(
            TAG, "request",
            "send to ark. $param, dataUrl=${param.images.sumOf { it.imageUrl.length }}chars"
        )
        obtainPool().submit {
            val startedAt = System.currentTimeMillis()
            val httpResult = requestByUrl(param)
            val cost = System.currentTimeMillis() - startedAt
            // 模型侧真实耗时的第一手数据: 与设备端 AIChatConfig.timeout(ENTER 参数) 对照即可判断
            // 是模型太慢(换模型/关思考)还是设备端等不及(需要续期/放宽超时)
            JL_Log.i(
                TAG, "response",
                "ark done. cost=${cost}ms, model=${param.model}, thinking=${param.thinking?.type}, " +
                        "success=${httpResult.isSuccess()}, code=${httpResult.code}"
            )
            JL_Log.d(TAG, "start", "httpResult: $httpResult")
            val response = httpResult.data
            if (!httpResult.isSuccess() || response == null) {
                callbackStop(callback, httpResult.code, httpResult.message)
                return@submit
            }
            val error = response.error
            if (error != null) {
                callbackStop(callback, ErrorCode.SUB_ERR_OP_FAILED, error.toString())
                return@submit
            }
            val choice = response.choices?.firstOrNull()
            val content = choice?.message?.content
            if (content.isNullOrEmpty()) {
                callbackStop(callback, ErrorCode.SUB_ERR_RESPONSE_BAD_RESULT, "No answer.")
                return@submit
            }
            val usage = response.usage
            callbackResult(
                callback,
                ImageUnderstandingResult(
                    content = content,
                    finishReason = choice?.finishReason,
                    promptTokens = usage?.promptTokens,
                    completionTokens = usage?.completionTokens,
                    totalTokens = usage?.totalTokens
                )
            )
            callbackStop(callback, ErrorCode.ERR_NONE, "Success")
        }
    }

    /**
     * 停止图片理解请求
     */
    fun stop() {
        if (isWorking()) {
            callbackStop(getCallback(), ErrorCode.SUB_ERR_OPERATION_CANCEL, "User cancels.")
        }
    }

    /**
     * 同步发起图片理解 HTTP 请求
     */
    private fun requestByUrl(param: ImageUnderstandingParam): OpResult<ChatCompletionResponse> {
        val body = buildRequest(param).toString()
            .toRequestBody(MEDIA_TYPE_JSON.toMediaType())
        return try {
            val builder = Request.Builder()
                .url(AIConfig.ARK_API_URL)
                .post(body)
                .header(HEADER_AUTHORIZATION, "Bearer ${param.apiKey}")
                .header(HEADER_CONTENT_TYPE, MEDIA_TYPE_JSON)
            AIConfig.arkHttpClient.newCall(builder.build()).execute().use { response ->
                if (response.isSuccessful) {
                    val bodyString = response.body?.string()
                    if (bodyString.isNullOrEmpty()) {
                        OpResult(AIConfig.OP_CHAT, ErrorCode.SUB_ERR_NOT_FOUND_DATA, "No Response Body.")
                    } else {
                        try {
                            val r = AIConfig.gson.fromJson(bodyString, ChatCompletionResponse::class.java)
                            OpResult(AIConfig.OP_CHAT, ErrorCode.ERR_NONE, data = r)
                        } catch (_: JsonSyntaxException) {
                            OpResult(AIConfig.OP_CHAT, ErrorCode.SUB_ERR_PARSE_DATA, "Failed to parse data. $bodyString")
                        }
                    }
                } else {
                    val bodyString = response.body?.string()
                    OpResult(
                        AIConfig.OP_CHAT, ErrorCode.SUB_ERR_IO_EXCEPTION,
                        "Service reply an bad code(${response.code}). $bodyString"
                    )
                }
            }
        } catch (e: IOException) {
            // 网络类失败单列 SUB_ERR_IO_EXCEPTION(同 ChatLlm): 上层据此把识图轮的网络失败认成
            // 「网络异常」而不是「理解不了」, 否则断网时给用户的提示会指向云端服务
            OpResult(
                AIConfig.OP_CHAT, ErrorCode.SUB_ERR_IO_EXCEPTION,
                "Failed to request image understanding. $e"
            )
        } catch (e: Exception) {
            OpResult(
                AIConfig.OP_CHAT, ErrorCode.SUB_ERR_OP_FAILED,
                "Failed to request image understanding. $e"
            )
        }
    }

    /**
     * 构建 Chat API 请求体
     */
    private fun buildRequest(param: ImageUnderstandingParam): ChatCompletionRequest {
        val contentParts = ArrayList<ChatContentPart>()
        param.images.forEach { image ->
            contentParts.add(
                ChatContentPart(
                    type = ChatContentPart.TYPE_IMAGE_URL,
                    imageUrl = ChatImageUrl(image.imageUrl, image.detail)
                )
            )
        }
        contentParts.add(ChatContentPart(type = ChatContentPart.TYPE_TEXT, text = param.prompt))
        val messages = ArrayList<ChatMessage>()
        param.systemPrompt?.takeIf { it.isNotEmpty() }?.let {
            messages.add(
                ChatMessage(
                    role = ROLE_SYSTEM,
                    content = listOf(ChatContentPart(type = ChatContentPart.TYPE_TEXT, text = it))
                )
            )
        }
        messages.add(ChatMessage(role = ROLE_USER, content = contentParts))
        return ChatCompletionRequest(
            model = param.model,
            messages = messages,
            maxTokens = param.maxTokens,
            // 与语音轮同一口径: 带思考的模型必须先关掉思考, 否则首包被拖后数十秒(见 ImageUnderstandingParam.thinking)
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

    private fun shutdownPool() {
        workPool?.let {
            if (!it.isShutdown) it.shutdownNow()
        }
        workPool = null
    }

    private fun callbackWorking(callback: OnImageUnderstandingCallback?) {
        if (workState.state == StateResult.STATE_WORKING) return
        workState.state = StateResult.STATE_WORKING
        workState.code = 0
        workState.progress = 0f
        callback?.onStart()
    }

    private fun callbackResult(callback: OnImageUnderstandingCallback?, result: ImageUnderstandingResult) {
        if (callback == null || workState.state != StateResult.STATE_WORKING) return
        // onResult 的返回值 = 本轮结束后是否保持会话, 记在本次请求的 Wrapper 上, 由 callbackStop 透传给 onStop
        workState.data?.let { it.keepConversation = callback.onResult(result) }
    }

    private fun callbackStop(callback: OnImageUnderstandingCallback?, code: Int, message: String?) {
        if (workState.state == StateResult.STATE_STOP) return
        JL_Log.i(TAG, "callbackStop", "code: ${CommonUtil.formatInt(code)}, $message")
        workState.state = StateResult.STATE_STOP
        // 未走到 onResult(校验失败/取消/请求异常)时没有 keep 结论, 按 false(单轮)收尾
        val keepConversation = workState.data?.keepConversation ?: false
        // 先回调 onStop 再关闭线程池: 若先 shutdownNow 会中断当前工作线程,
        // 导致 onStop 链路上的 JL_Log 写文件 (阻塞队列 put) 抛 InterruptedException
        callback?.onStop(code, message, keepConversation)
        shutdownPool()
    }

    private fun getCallback(): OnImageUnderstandingCallback? = workState.data?.callback

    private class Wrapper(
        val param: ImageUnderstandingParam,
        val callback: OnImageUnderstandingCallback
    ) {
        /**
         * 本轮结束后是否保持会话（等用户追问）：由 [onResult] 的返回值写入，[callbackStop] 透传给 onStop
         *
         * volatile: 工作线程写（onResult 之后），[stop] 取消时可能在别的线程读。
         */
        @Volatile
        var keepConversation: Boolean = false
    }
}
