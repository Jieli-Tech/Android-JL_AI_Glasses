package com.jieli.ai.glasses.tool.ai.doubao.translate

import com.google.protobuf.ByteString as PbByteString
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.ai.AIError
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig
import com.jieli.ai.glasses.tool.ai.doubao.basic.AiKeys
import com.jieli.ai.glasses.tool.ai.doubao.basic.WebSocketClient
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.response.v2.AstBillingInfo
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.response.v2.AstBillingItem
import com.jieli.bluetooth.utils.JL_Log
import data.speech.ast.AstService
import data.speech.common.Rpcmeta
import data.speech.event.Events
import data.speech.understanding.AuBase
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.UUID

/**
 * SimultaneousTranslationV2 — 火山方舟同声传译 2.0 (AST v2)
 * @author zqjasonZhong
 * @since 2026/7/20
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 基于 AST v2.0 WebSocket 协议的语音同声传译 (S2T + S2S), protobuf 二进制协议
 *
 * 协议流程:
 *   1. wss 连接 → 发送 StartSession(100) [protobuf binary]
 *   2. 收到 SessionStarted(150) → 回调 onReady
 *   3. 发送 TaskRequest(200) 循环发送音频 [raw PCM bytes]
 *   4. 收到 SourceSubtitleStart(650)/Response(651)/End(652) → 回调 onSourceSubtitle*
 *   5. 收到 TranslationSubtitleStart(653)/Response(654)/End(655) → 回调 onTranslationSubtitle*
 *   6. s2s 模式收到 TTSStart(350)/Response(351)/End(352) → 回调 onTTS*
 *   7. 收到 UsageResponse(154) → 回调 onUsage
 *   8. 发送 FinishSession(102) → 收到 SessionFinished(152) → 回调 onStop
 */
class SimultaneousTranslationV2 {

    companion object {
        private const val TAG = "SimultaneousTranslationV2"
    }

    /** WebSocket 客户端 */
    private val webSocketClient = WebSocketClient()

    /** 当前模式 (s2t/s2s) */
    @Volatile
    var currentMode: String = AIConfig.AST_MODE_S2T
        private set

    /** 是否工作中 */
    @Volatile
    var isWorking = false
        private set

    /** 用户主动停止标记 */
    @Volatile
    private var isUserStop = false

    /** 会话是否已就绪 */
    @Volatile
    private var isReady = false

    /** 会话 ID */
    private var sessionId: String = ""

    /** 上下文 (i18n) */
    private val ctx get() = GlassesApplication.application

    // ======================== Callback ========================

    interface AstCallback {
        /** 会话就绪，可开始发送音频 */
        fun onReady()

        // --- 源语言字幕 (语音识别) ---

        /** 源语言字幕句子的开始 */
        fun onSourceSubtitleStart(startTime: Int, spkChg: Boolean)

        /** 源语言字幕增量文本 (实时识别) */
        fun onSourceSubtitleText(text: String)

        /** 源语言字幕句子的结束 (含最终文本) */
        fun onSourceSubtitleEnd(startTime: Int, endTime: Int, text: String)

        // --- 目标语言字幕 (翻译) ---

        /** 翻译字幕句子的开始 */
        fun onTranslationSubtitleStart(startTime: Int, spkChg: Boolean)

        /** 翻译字幕增量文本 (实时翻译) */
        fun onTranslationSubtitleText(text: String)

        /** 翻译字幕句子的结束 (含最终文本) */
        fun onTranslationSubtitleEnd(startTime: Int, endTime: Int, text: String)

        // --- TTS 音频 (仅 s2s 模式) ---

        /** TTS 句子开始 */
        fun onTTSStart(startTime: Int)

        /** TTS 音频数据 */
        fun onTTSAudio(data: ByteArray)

        /** TTS 句子结束 */
        fun onTTSEnd(startTime: Int, endTime: Int)

        // --- 其他 ---

        /** 用量统计 */
        fun onUsage(statusCode: Int, message: String, billing: AstBillingInfo?)

        /** VAD 静音检测 */
        fun onAudioMuted(durationMs: Int)

        /** 出错 */
        fun onError(code: Int, message: String)

        /** 会话结束 */
        fun onStop()
    }

    // ======================== Public API ========================

    /**
     * 启动同声传译
     * @param sourceLang 源语言 ISO 639-1
     * @param targetLang 目标语言 ISO 639-1
     * @param mode 模式: "s2t" / "s2s"
     * @param speakerId TTS 发音人 (s2s 模式使用)
     * @param callback 回调
     */
    fun start(
        sourceLang: String,
        targetLang: String,
        mode: String = AIConfig.AST_MODE_S2T,
        speakerId: String = "",
        callback: AstCallback
    ) {
        if (isWorking) {
            callback.onStop()
            return
        }

        // 鉴权: 统一语音侧 API Key (X-Api-Key), 与 TTS/ASR/MT 共用
        val apiKey = AiKeys.speech()

        if (apiKey.isEmpty()) {
            callback.onError(AIError.AUTH_MISSING, ctx.getString(R.string.ast_auth_missing))
            return
        }

        currentMode = mode
        sessionId = UUID.randomUUID().toString()
        val url = "wss://${AIConfig.AST_HOST}${AIConfig.AST_PATH}"
        JL_Log.d(
            TAG, "start",
            "url: $url, mode=$mode, src=$sourceLang → tgt=$targetLang, " +
                    "speaker=$speakerId, sessionId=$sessionId"
        )

        isUserStop = false
        isReady = false
        isWorking = true

        // 预构建 StartSession 请求
        val startReq = buildStartSessionRequest(sourceLang, targetLang, mode, speakerId)

        webSocketClient.start(
            Request.Builder()
                .url(url)
                .header(AIConfig.HEADER_API_KEY, apiKey)
                .header("X-Api-Resource-Id", AIConfig.AST_RESOURCE_ID)
                .header("X-Api-Connect-Id", sessionId)
                .build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    JL_Log.i(TAG, "onOpen", "connected, sending StartSession")
                    // 发送 protobuf 二进制
                    webSocketClient.sendData(startReq.toByteArray().toByteString())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    // AST v2 服务端只发二进制 protobuf，不会走这里
                    JL_Log.d(TAG, "onMessage", "unexpected text: $text")
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    handleBinaryMessage(bytes, callback)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    JL_Log.w(TAG, "onFailure", "error: ${t.message}")
                    if (isWorking) {
                        callback.onError(AIError.NETWORK_CONNECT_FAILED, t.message ?: ctx.getString(R.string.ast_connect_failed))
                        callbackStop(callback)
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    JL_Log.i(TAG, "onClosed", "code=$code, reason=$reason")
                    if (isWorking) callbackStop(callback)
                }
            }
        )
    }

    /**
     * 发送音频数据
     * @param data PCM16 音频数据 (16kHz, 16bit, mono)
     * @return 是否发送成功
     */
    fun sendAudio(data: ByteArray): Boolean {
        if (!isWorking || !isReady || data.isEmpty()) return false
        JL_Log.d(TAG, "sendAudio", "size=${data.size}B")

        val request = AstService.TranslateRequest.newBuilder()
            .setRequestMeta(
                Rpcmeta.RequestMeta.newBuilder()
                    .setSessionID(sessionId)
            )
            .setEvent(Events.Type.TaskRequest)
            .setSourceAudio(
                AuBase.Audio.newBuilder()
                    .setBinaryData(PbByteString.copyFrom(data))
            )
            .build()

        return webSocketClient.sendData(request.toByteArray().toByteString())
    }

    /**
     * 停止同声传译
     */
    fun stop() {
        JL_Log.d(TAG, "stop", "userStop=$isUserStop isWorking=$isWorking isReady=$isReady")
        if (isWorking) {
            isUserStop = true
            val finishReq = AstService.TranslateRequest.newBuilder()
                .setRequestMeta(
                    Rpcmeta.RequestMeta.newBuilder()
                        .setSessionID(sessionId)
                )
                .setEvent(Events.Type.FinishSession)
                .build()
            if (!webSocketClient.sendData(finishReq.toByteArray().toByteString())) {
                webSocketClient.stop()
                isWorking = false
            }
        } else {
            webSocketClient.stop()
        }
    }

    // ======================== Internal ========================

    /** 构建 StartSession 请求 (protobuf) */
    private fun buildStartSessionRequest(
        sourceLang: String,
        targetLang: String,
        mode: String,
        speakerId: String
    ): AstService.TranslateRequest {
        val targetAudio = if (mode == AIConfig.AST_MODE_S2S) {
            AuBase.Audio.newBuilder()
                .setFormat("pcm")
                .setRate(16000)
                .build()
        } else null

        return AstService.TranslateRequest.newBuilder()
            .setRequestMeta(
                Rpcmeta.RequestMeta.newBuilder()
                    .setSessionID(sessionId)
            )
            .setEvent(Events.Type.StartSession)
            .setUser(
                AuBase.User.newBuilder()
                    .setUid(UUID.randomUUID().toString())
                    .setDid("AI_Glasses")
                    .setPlatform("Android")
            )
            .setSourceAudio(
                AuBase.Audio.newBuilder()
                    .setFormat("wav")
                    .setRate(16000)
                    .setBits(16)
                    .setChannel(1)
            )
            .apply {
                if (targetAudio != null) {
                    setTargetAudio(targetAudio)
                }
            }
            .setRequest(
                AstService.ReqParams.newBuilder()
                    .setMode(mode)
                    .setSourceLanguage(sourceLang)
                    .setTargetLanguage(targetLang)
                    .setSpeakerId(if (mode == AIConfig.AST_MODE_S2S) speakerId else "")
                    .setEnableSourceLanguageDetect(true)
            )
            .build()
    }

    /** 处理二进制 protobuf 响应 */
    private fun handleBinaryMessage(bytes: ByteString, callback: AstCallback) {
        if (!isWorking) return
        try {
            val resp = AstService.TranslateResponse.parseFrom(bytes.toByteArray())
            val event = resp.event
            JL_Log.d(
                TAG, "handleBinaryMessage",
                "<-- event=$event, text=${resp.text}, audioLen=${resp.data.size()}"
            )

            when {
                event == Events.Type.SessionStarted -> {
                    JL_Log.i(TAG, "handleBinaryMessage", "SessionStarted(150) - ready")
                    isReady = true
                    callback.onReady()
                }

                event == Events.Type.SourceSubtitleStart -> {
                    JL_Log.d(
                        TAG, "handleBinaryMessage",
                        "SourceSubtitleStart(650) - start_time=${resp.startTime}, spk_chg=${resp.spkChg}"
                    )
                    callback.onSourceSubtitleStart(resp.startTime, resp.spkChg)
                }

                event == Events.Type.SourceSubtitleResponse -> {
                    if (resp.text.isNotEmpty()) {
                        JL_Log.d(
                            TAG, "handleBinaryMessage",
                            "SourceSubtitleResponse(651) - text=${resp.text}"
                        )
                        callback.onSourceSubtitleText(resp.text)
                    }
                }

                event == Events.Type.SourceSubtitleEnd -> {
                    JL_Log.d(
                        TAG, "handleBinaryMessage",
                        "SourceSubtitleEnd(652) - text=${resp.text}, " +
                                "time=${resp.startTime}-${resp.endTime}"
                    )
                    callback.onSourceSubtitleEnd(resp.startTime, resp.endTime, resp.text)
                }

                event == Events.Type.TranslationSubtitleStart -> {
                    JL_Log.d(
                        TAG, "handleBinaryMessage",
                        "TranslationSubtitleStart(653) - start_time=${resp.startTime}"
                    )
                    callback.onTranslationSubtitleStart(resp.startTime, resp.spkChg)
                }

                event == Events.Type.TranslationSubtitleResponse -> {
                    if (resp.text.isNotEmpty()) {
                        JL_Log.d(
                            TAG, "handleBinaryMessage",
                            "TranslationSubtitleResponse(654) - text=${resp.text}"
                        )
                        callback.onTranslationSubtitleText(resp.text)
                    }
                }

                event == Events.Type.TranslationSubtitleEnd -> {
                    JL_Log.d(
                        TAG, "handleBinaryMessage",
                        "TranslationSubtitleEnd(655) - text=${resp.text}, " +
                                "time=${resp.startTime}-${resp.endTime}"
                    )
                    callback.onTranslationSubtitleEnd(resp.startTime, resp.endTime, resp.text)
                }

                // TTS 事件 (仅 s2s 模式)
                event == Events.Type.TTSSentenceStart -> {
                    JL_Log.d(
                        TAG, "handleBinaryMessage",
                        "TTSSentenceStart(350) - start_time=${resp.startTime}"
                    )
                    callback.onTTSStart(resp.startTime)
                }

                event == Events.Type.TTSResponse -> {
                    val audioData = resp.data.toByteArray()
                    if (audioData.isNotEmpty()) {
                        JL_Log.d(
                            TAG, "handleBinaryMessage",
                            "TTSResponse(352) - audio len=${audioData.size}"
                        )
                        callback.onTTSAudio(audioData)
                    }
                }

                event == Events.Type.TTSSentenceEnd -> {
                    JL_Log.d(
                        TAG, "handleBinaryMessage",
                        "TTSSentenceEnd(351) - start_time=${resp.startTime}, end_time=${resp.endTime}"
                    )
                    callback.onTTSEnd(resp.startTime, resp.endTime)
                }

                event == Events.Type.UsageResponse -> {
                    val meta = resp.responseMeta
                    val billing = if (resp.hasResponseMeta() && meta.billing.itemsCount > 0) {
                        val items = meta.billing.itemsList.map { item ->
                            AstBillingItem(unit = item.unit, quantity = item.quantity.toDouble())
                        }
                        AstBillingInfo(
                            items = items,
                            duration_msec = meta.billing.durationMsec.toInt()
                        )
                    } else null
                    JL_Log.i(
                        TAG, "handleBinaryMessage",
                        "UsageResponse(154) - status=${meta.statusCode}, msg=${meta.message}"
                    )
                    callback.onUsage(meta.statusCode, meta.message, billing)
                }

                event == Events.Type.AudioMuted -> {
                    JL_Log.d(
                        TAG, "handleBinaryMessage",
                        "AudioMuted(250) - duration=${resp.mutedDurationMs}ms"
                    )
                    callback.onAudioMuted(resp.mutedDurationMs)
                }

                event == Events.Type.SessionFinished -> {
                    JL_Log.i(TAG, "handleBinaryMessage", "SessionFinished(152)")
                    webSocketClient.stop()
                }

                event == Events.Type.SessionFailed -> {
                    val meta = resp.responseMeta
                    JL_Log.w(
                        TAG, "handleBinaryMessage",
                        "SessionFailed(153) - status=${meta.statusCode}, msg=${meta.message}"
                    )
                    callback.onError(
                        if (meta.statusCode != 0) meta.statusCode else AIError.SERVER_SESSION_FAILED,
                        meta.message
                    )
                    callbackStop(callback)
                }

                else -> {
                    JL_Log.d(TAG, "handleBinaryMessage", "unknown event: $event")
                }
            }
        } catch (e: Exception) {
            JL_Log.w(TAG, "handleBinaryMessage", "parse error: ${e.message}")
        }
    }

    private fun callbackStop(callback: AstCallback) {
        if (!isWorking) return
        JL_Log.i(TAG, "callbackStop", "cleaning up state, calling onStop")
        isWorking = false
        isReady = false
        isUserStop = false
        callback.onStop()
    }
}
