package com.jieli.ai.glasses.tool.ai.doubao.tts

import android.os.Handler
import android.os.Looper
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig
import com.jieli.ai.glasses.tool.ai.doubao.basic.AiKeys
import com.jieli.ai.glasses.tool.ai.doubao.basic.WebSocketClient
import com.jieli.ai.glasses.tool.ai.doubao.tts.model.TtsRequest
import com.jieli.ai.glasses.tool.ai.doubao.tts.model.TtsResponse
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * TtsGenerator - 火山引擎 TTS V3 单向流式 WebSocket 合成器
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 通过 wss://openspeech.bytedance.com/api/v3/tts/unidirectional/stream 合成语音:
 *       1) 建连头鉴权 (X-Api-Key / X-Api-Resource-Id)
 *       2) 一次性下发文本帧(sendText), 边收 PCM 音频帧边回调
 *       3) 收到 SessionFinished(152) → 发起关闭本会话连接, 待 WebSocket 物理断开(onClosed)后才回调收尾 (携带完整 PCM)
 *
 * note: 收尾回调延迟到连接物理断开, 保证服务端旧 session 已释放; 否则新会话建连会触发 "session number limit exceeded"
 */
class TtsGenerator {

    companion object {
        private const val TAG = "TtsGenerator"

        /** SessionFinished/错误帧发起关闭后, 等待物理断开(onClosed)的超时; 到期兜底收尾, 防关闭握手异常永久悬挂队列 */
        private const val CLOSE_FINISH_TIMEOUT_MS = 1500L
    }

    /** sendText 文本帧头 (protocol v1, full-client-request, JSON, 无事件码) */
    private val textHeader = byteArrayOf(0x11, 0x10, 0x10, 0x00)

    /**
     * WebSocket客户端
     */
    private val webSocketClient = WebSocketClient()

    /**
     * 本会话创建的 WebSocket (收尾时按引用关闭, 避免与下一次 [start] 新建连接竞态误关)
     */
    private var sessionSocket: WebSocket? = null

    /**
     * 输出缓存BUF
     */
    private val outputStream = ByteArrayOutputStream()

    /**
     * 工作状态
     */
    private val workState = StateResult<ByteArray>(AIConfig.OP_TTS)

    /**
     * 结果码
     */
    private var result: Int = -1

    /**
     * 描述信息
     */
    private var message: String = ""

    /**
     * 主线程 Handler (用于"物理断开收尾"兜底看门狗)
     */
    private val uiHandler = Handler(Looper.getMainLooper())

    /**
     * 当前会话的收尾回调。收尾延迟到本会话 WebSocket 物理断开(onClosed)后再回调,
     * 由 onClosed / onFailure / 看门狗 兜底调用
     */
    private var activeCallback: ((StateResult<ByteArray>) -> Unit)? = null

    /**
     * SessionFinished/错误帧发起关闭后, 等待物理断开的兜底看门狗
     */
    private val closeFinishWatchdog = Runnable { onCloseFinishTimeout() }

    /**
     * 外部注入的语音侧 API Key (openspeech, 与 ASR/AST/MT 共用)。
     * 为空时回落 [AiKeys.speech] (服务端下发), 两者都为空则报缺 Key。
     */
    private var injectApiKey: String = ""

    /**
     * 注入外部 API Key (优先于服务端下发, 由调用方持有同源语音侧 Key 时使用)
     */
    fun setApiKey(apiKey: String) {
        this.injectApiKey = apiKey
    }

    fun isWorking(): Boolean = workState.state == StateResult.STATE_WORKING

    fun start(
        request: TtsRequest,
        callback: (StateResult<ByteArray>) -> Unit
    ) {
        if (isWorking()) {
            callbackFinish(
                callback, ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS,
                ErrorCode.code2Msg(ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS)
            )
            return
        }
        val apiKey = injectApiKey.takeIf { it.isNotEmpty() } ?: AiKeys.speech()
        if (apiKey.isEmpty()) {
            callbackFinish(callback, ErrorCode.SUB_ERR_PARAMETER, "Missing TTS API Key.")
            return
        }
        callbackWorking(callback, ByteArray(0))
        JL_Log.d(TAG, "start", "$request")
        // 清掉上一会话遗留的"等待物理断开"看门狗, 避免其在新会话期间误触发
        uiHandler.removeCallbacks(closeFinishWatchdog)
        activeCallback = callback
        sessionSocket = webSocketClient.start(
            Request.Builder()
                .url(AIConfig.TTS_API_URL)
                .header(AIConfig.TTS_HEADER_API_KEY, apiKey)
                .header(AIConfig.TTS_HEADER_RESOURCE_ID, AIConfig.TTS_RESOURCE_ID)
                .header(AIConfig.TTS_HEADER_REQUEST_ID, UUID.randomUUID().toString())
                .build(),
            object : WebSocketListener() {
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    // 物理断开收尾: 只处理本会话连接的 onClosed。
                    // 上一会话迟到的 onClosed 与本会话 sessionSocket 不匹配, 直接忽略,
                    // 避免误置当前会话状态/吞掉当前会话真正的终态 (见 2026-09-04 日志: 迟到 onClosed 把新会话 WORKING 置成 STOP)
                    if (webSocket !== sessionSocket) return
                    sessionSocket = null
                    uiHandler.removeCallbacks(closeFinishWatchdog)
                    if (result == -1) {
                        result = ErrorCode.SUB_ERR_OP_FAILED
                        message =
                            "${ErrorCode.code2Msg(result)}. code: ${CommonUtil.formatInt(code)}, reason: $reason"
                    } else if (message.isEmpty()) {
                        message = ErrorCode.code2Msg(result)
                    }
                    JL_Log.i(
                        TAG, "onClosed",
                        "physical closed. code: ${CommonUtil.formatInt(result)}, $message"
                    )
                    val cb = activeCallback
                    activeCallback = null
                    callbackFinish(cb, result, message)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (webSocket !== sessionSocket) return
                    sessionSocket = null
                    uiHandler.removeCallbacks(closeFinishWatchdog)
                    JL_Log.w(TAG, "onFailure", "Throwable: $t")
                    // result 已定 (SessionFinished/错误帧后、关闭期间失败) → 保留原结果 (音频已收全), 否则按 IO 异常
                    if (result == -1) {
                        result = ErrorCode.SUB_ERR_IO_EXCEPTION
                        message = "IO Exception: $t"
                    }
                    val cb = activeCallback
                    activeCallback = null
                    callbackFinish(cb, result, message)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    handleData(callback, bytes.toByteArray())
                }

                override fun onOpen(webSocket: WebSocket, response: Response) {
                    configureTts(request)
                }
            }
        )
    }

    fun stop() {
        uiHandler.removeCallbacks(closeFinishWatchdog)
        if (isWorking() && result == -1) {
            result = ErrorCode.SUB_ERR_OPERATION_CANCEL
        }
        webSocketClient.stop()
    }

    /**
     * 强制停止并同步复位工作状态。
     *
     * 用于合成超时 / 线程中断等需要立即释放 [isWorking] 占用的场景,
     * 不等待 onClosed 回调 (旧 WebSocket 迟到的回调会被 [callbackFinish] 的 STOP 状态拦截)。
     */
    fun forceStop() {
        uiHandler.removeCallbacks(closeFinishWatchdog)
        if (isWorking() && result == -1) {
            result = ErrorCode.SUB_ERR_OPERATION_CANCEL
        }
        webSocketClient.stop()
        workState.state = StateResult.STATE_STOP
    }

    /**
     * WebSocket 打开后下发一次性文本请求 (sendText)
     */
    private fun configureTts(request: TtsRequest) {
        val jsonBytes = request.toString().toByteArray(StandardCharsets.UTF_8)
        val requestBytes = ByteBuffer.allocate(8 + jsonBytes.size)
        requestBytes.put(textHeader)
        requestBytes.putInt(jsonBytes.size)
        requestBytes.put(jsonBytes)
        webSocketClient.sendData(ByteString.of(*requestBytes.array()))
    }

    /**
     * SessionFinished / 错误帧到达后: 发起关闭本会话连接 (按引用关闭, 避免误关下一次 [start] 的新连接),
     * 并启动"等待物理断开"兜底看门狗。不在此回调收尾, 收尾延迟到 [onClosed] 物理断开后。
     */
    private fun armCloseWatchdog() {
        uiHandler.removeCallbacks(closeFinishWatchdog)
        uiHandler.postDelayed(closeFinishWatchdog, CLOSE_FINISH_TIMEOUT_MS)
    }

    /** 关闭握手异常兜底: 到期仍未收到 onClosed, 强制收尾, 防止翻译队列永久悬挂 */
    private fun onCloseFinishTimeout() {
        if (sessionSocket == null) return
        sessionSocket = null
        if (result == -1) {
            result = ErrorCode.SUB_ERR_OP_FAILED
            message = "close socket timeout."
        } else if (message.isEmpty()) {
            message = ErrorCode.code2Msg(result)
        }
        JL_Log.w(
            TAG, "onCloseFinishTimeout",
            "close socket timeout, finish with code=${CommonUtil.formatInt(result)}, $message"
        )
        val cb = activeCallback
        activeCallback = null
        callbackFinish(cb, result, message)
    }

    private fun handleData(callback: (StateResult<ByteArray>) -> Unit, data: ByteArray) {
        val ttsResponse = TtsResponse()
        val size = ttsResponse.parseData(data)
        if (size <= 0) return
        when (ttsResponse.messageType) {
            TtsResponse.MESSAGE_TYPE_AUDIO_ONLY_RESPONSE -> {  // 音频帧: 边收边回调 PCM 分片
                val pcmData = ttsResponse.payload
                if (pcmData.isNotEmpty()) {
                    try {
                        outputStream.write(pcmData)
                    } catch (_: Exception) {
                    }
                    callbackWorking(callback, pcmData)
                }
            }

            TtsResponse.MESSAGE_TYPE_FULL_SERVER_RESPONSE -> {  // 事件帧
                if (ttsResponse.event == TtsResponse.EVENT_SESSION_FINISHED) {
                    val success = ttsResponse.code == TtsResponse.STATUS_SUCCESS
                    JL_Log.i(
                        TAG, "handleData", "SessionFinished. success: $success, " +
                                "code: ${CommonUtil.formatInt(ttsResponse.code)}, msg: ${ttsResponse.message}"
                    )
                    if (success) {
                        result = ErrorCode.ERR_NONE
                    } else {
                        result = ErrorCode.SUB_ERR_OP_FAILED
                        message =
                            "code: ${CommonUtil.formatInt(ttsResponse.code)}, reason: ${ttsResponse.message}"
                    }
                    // SessionFinished 为终态事件, 但不立即回调收尾:
                    // 先关闭本会话连接, 等物理断开(onClosed)后再回调。这样下一次 start() 建连时,
                    // 服务端旧 session 一定已释放, 不会触发 "session number limit exceeded: 1"
                    // (旧逻辑收到 SessionFinished 即回调 → 上层立刻 start() 下一句, 而旧连接 close 握手未完成,
                    //  服务端旧 session 仍占用 → 新连接被拒, 见 2026-09-04 日志复现)。
                    webSocketClient.stopSocket(sessionSocket)
                    armCloseWatchdog()
                }
                // TTSSentenceStart / TTSSentenceEnd / ConnectionFinished 等事件无需处理
            }

            TtsResponse.MESSAGE_TYPE_ERROR -> {  // 错误帧
                result = ErrorCode.SUB_ERR_OP_FAILED
                message =
                    "code: ${CommonUtil.formatInt(ttsResponse.code)}, reason: ${ttsResponse.message}"
                // 错误帧同样是终态: 先关连接等物理断开再回调, 避免下一次 start() 与旧 session 重叠
                webSocketClient.stopSocket(sessionSocket)
                armCloseWatchdog()
            }
        }
    }

    private fun cloneState(): StateResult<ByteArray> {
        return StateResult<ByteArray>(workState.op).apply {
            state = workState.state
            progress = workState.progress
            code = workState.code
            message = workState.message
            data = workState.data
        }
    }

    private fun callbackWorking(callback: (StateResult<ByteArray>) -> Unit, data: ByteArray) {
        workState.apply {
            val state = state
            code = ErrorCode.ERR_NONE
            this.data = data
            if (state != StateResult.STATE_WORKING) {
                outputStream.reset()
                result = -1
                progress = 0f
                this.state = StateResult.STATE_WORKING
            }
        }
        callback(cloneState())
    }

    private fun callbackFinish(
        callback: ((StateResult<ByteArray>) -> Unit)?,
        code: Int,
        msg: String
    ) {
        val state = workState.state
        if (state == StateResult.STATE_STOP) {
            JL_Log.w(TAG, "callbackFinish", "state is finish.")
            return
        }
        workState.state = StateResult.STATE_STOP
        workState.code = code
        workState.message = msg
        if (code == ErrorCode.ERR_NONE) {
            workState.data = outputStream.toByteArray()
        }
        JL_Log.i(TAG, "callbackFinish", "callback, $workState")
        callback?.invoke(cloneState())
        outputStream.reset()
    }
}
