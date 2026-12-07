package com.jieli.ai.glasses.tool.ai.doubao.translate

import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Base64
import com.google.gson.JsonSyntaxException
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.data.local.repository.TranslationRepository
import com.jieli.ai.glasses.data.model.result.OpResult
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.data.model.translation.RoleInfo
import com.jieli.ai.glasses.data.model.translation.TranslationRecord
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig
import com.jieli.ai.glasses.tool.ai.doubao.basic.AiKeys
import com.jieli.ai.glasses.tool.ai.doubao.basic.WebSocketClient
import com.jieli.ai.glasses.tool.ai.doubao.translate.auth.SignSpeechTranslate
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.TranslateAstAudioParam
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.TranslateAudioParam
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.TranslateParam
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.TranslateTextParam
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.language.Language
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.request.StopTranslateRequest
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.request.TranslateConfigRequest
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.request.MachineTranslateRequest
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.request.TranslateDataRequest
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.response.MachineTranslateResponse
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.response.TranslationResponse
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.response.v2.AstBillingInfo
import com.jieli.ai.glasses.tool.ai.doubao.tts.OnTtsResultCallback
import com.jieli.ai.glasses.tool.ai.doubao.tts.TtsManager
import com.jieli.ai.glasses.tool.config.ConfigKit
import com.jieli.ai.glasses.util.WavUtil
import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.bean.translation.TranslationResult
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.File
import java.net.URI
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * MachineTranslation
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 豆包机器翻译引擎 (WebSocket音频流 + HTTP文本翻译)
 */
class MachineTranslation {

    companion object {
        private const val TAG = "MachineTranslation"

        /**
         * 传输层偶发失败的额外重试次数
         *
         * 只重试「可能自愈」的失败（超时/IO 异常、5xx、空响应体），见 [translateTextByUrl]。
         * 取 1：最坏也就是 2 次超时（2×30s），而偶发失败重试一次基本就过了。
         */
        private const val MAX_TRANSPORT_RETRY = 1
    }

    /**
     * WebSocket客户端
     */
    private val webSocketClient = WebSocketClient()

    /**
     * 工作状态
     */
    private val workState = StateResult<Wrapper>(AIConfig.OP_TRANSLATE)

    /**
     * 工作线程池
     */
    private var workPool: ExecutorService? = null

    /**
     * 音频来源
     */
    private var audioSource: Int = AudioData.SOURCE_PHONE_MIC

    /**
     * 翻译结果
     */
    private var translationResult: TranslationResult? = null

    /**
     * 同声传译 AST v2.0 引擎
     */
    private var astTranslation: SimultaneousTranslationV2? = null

    /**
     * 最近一句源语言字幕文本 (AST)
     */
    private var lastSourceText: String = ""

    /**
     * 是否用户停止翻译
     */
    private var isUseStop: Boolean = false

    /**
     * 会议记录ID
     */
    var sessionId: Int = 0

    /**
     * 是否A2DP播报
     */
    var isUseA2DP: Boolean = false

    /**
     * 倒计时阻塞
     */
    private var countDownLatch: CountDownLatch? = null

    /**
     * UI处理
     */
    private val uiHandler = Handler(Looper.getMainLooper())

    /**
     * 线程处理
     */
    private val threadPool: ExecutorService = Executors.newSingleThreadExecutor()

    fun isWorking(): Boolean = workState.state == StateResult.STATE_WORKING

    fun start(param: TranslateParam, callback: OnTranslateResultCallback) {
        if (isWorking()) {
            val code = ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS
            callbackTranslationStop(callback, code, ErrorCode.code2Msg(code))
            return
        }
        // Reset state so a previous session's STOP state won't block this session's callbacks.
        workState.state = StateResult.STATE_IDLE
        // 同声传译 AST v2.0: 统一语音侧 API Key 鉴权 (X-Api-Key)
        if (param.translationWay == TranslateParam.WAY_AST_AUDIO_STREAM) {
            startAstAudioStream(param as TranslateAstAudioParam, callback)
            return
        }
        val authMessage = ConfigKit.getInstance().getAIAuthMessage()
            ?: return callbackTranslationStop(
                callback,
                ErrorCode.SUB_ERR_PARAMETER,
                "No AI Auth Message"
            )
        if (!authMessage.isValid()) {
            callbackTranslationStop(callback, ErrorCode.SUB_ERR_PARAMETER, "Auth Message is expired.")
            return
        }
        // TTS 空闲 → 保存记录
        TtsManager.getInstance().setStateCallback { state ->
            if (state == TtsManager.STATE_IDLE) {
                tryToSaveRecord()
            }
        }
        when (param.translationWay) {
            TranslateParam.WAY_AUDIO_STREAM -> {
                val translationMsg = authMessage.getDoubaoTranslationMessage()
                if (translationMsg == null) {
                    callbackTranslationStop(
                        callback, ErrorCode.SUB_ERR_PARAMETER,
                        "NO Doubao Translation Message"
                    )
                    return
                }
                val accessKey = translationMsg.accessKey
                val secretKey = translationMsg.secretKey
                if (accessKey.isEmpty() || secretKey.isEmpty()) {
                    callbackTranslationStop(
                        callback, ErrorCode.SUB_ERR_PARAMETER,
                        "accessKey or secretKey is illegal."
                    )
                    return
                }
                translateAudioStream(accessKey, secretKey, param as TranslateAudioParam, callback)
            }

            TranslateParam.WAY_TEXT -> {
                // 机器翻译大模型: 走统一语音侧 API Key (与 TTS/ASR/AST 共用)
                val apiKey = AiKeys.speech()
                if (apiKey.isEmpty()) {
                    callbackTranslationStop(
                        callback, ErrorCode.SUB_ERR_PARAMETER,
                        "Speech API Key is illegal."
                    )
                    return
                }
                translateText(apiKey, param as TranslateTextParam, callback)
            }

            else -> callbackTranslationStop(
                callback, ErrorCode.SUB_ERR_UNSUPPORTED_FUNCTION,
                "unknown translation way : ${param.translationWay}"
            )
        }
    }

    fun writeAudio(source: Int, data: ByteArray): Boolean {
        if (!isWorking() || data.isEmpty()) return false
        if (getTranslationWay() == TranslateParam.WAY_AST_AUDIO_STREAM) {
            audioSource = source
            return astTranslation?.sendAudio(data) ?: false
        }
        if (getTranslationWay() != TranslateParam.WAY_AUDIO_STREAM) return false
        audioSource = source
        return webSocketClient.sendMessage(
            TranslateDataRequest(Base64.encodeToString(data, Base64.NO_WRAP)).toString()
        )
    }

    fun stop() {
        if (isWorking()) {
            isUseStop = true
        }
        val translationWay = getTranslationWay()
        JL_Log.d(TAG, "stop", "translationWay: $translationWay, isWorking: ${isWorking()}")
        when (translationWay) {
            TranslateParam.WAY_AST_AUDIO_STREAM -> {
                astTranslation?.stop()
            }
            TranslateParam.WAY_AUDIO_STREAM -> {
                if (webSocketClient.sendMessage(StopTranslateRequest().toString())) {
                    return
                }
                webSocketClient.stop()
            }
            TranslateParam.WAY_TEXT -> {
                callbackTranslationStop(getCallback(), ErrorCode.ERR_NONE, "User stops translating.")
            }
        }
    }

    fun callbackTranslationStop(code: Int, message: String) {
        callbackTranslationStop(getCallback(), code, message)
    }

    // ---- Audio Stream ----

    private fun translateAudioStream(
        accessKey: String, secretKey: String,
        param: TranslateAudioParam, callback: OnTranslateResultCallback
    ) {
        val sign = SignSpeechTranslate(
            AIConfig.TRANSLATE_REGION, AIConfig.TRANSLATE_SERVICE,
            AIConfig.TRANSLATE_HOST, AIConfig.TRANSLATE_PATH, accessKey, secretKey
        )
        try {
            val signUrl = sign.getSignUrl(AIConfig.TRANSLATE_API, AIConfig.TRANSLATE_VERSION)
            val url = URI("wss://${AIConfig.TRANSLATE_HOST}${AIConfig.TRANSLATE_PATH}?$signUrl")
            workState.data = Wrapper(param, callback)
            isUseStop = false
            webSocketClient.start(
                Request.Builder().url(url.toString())
                    .header("Accept", "application/json").build(),
                object : WebSocketListener() {
                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        if (TtsManager.getInstance().isCreateTts()) return
                        if (isUseStop) {
                            // 用户主动停止 → 正常结束
                            tryToSaveRecord()
                            callbackTranslationStop(
                                getCallback(),
                                ErrorCode.ERR_NONE,
                                "User stops translating."
                            )
                        } else if (code == 1000) {
                            // 服务器主动正常关闭(非用户停止) → 视为服务端提前结束会话, 交给上层有限重试
                            JL_Log.w(
                                TAG,
                                "onClosed",
                                "Server closed the session. code=$code, reason=$reason"
                            )
                            callbackTranslationStop(
                                getCallback(),
                                ErrorCode.SUB_ERR_OP_FAILED,
                                "Server closed the session."
                            )
                        } else {
                            callbackTranslationStop(getCallback(), code, reason)
                        }
                    }

                    override fun onFailure(
                        webSocket: WebSocket,
                        t: Throwable,
                        response: Response?
                    ) {
                        callbackTranslationStop(
                            getCallback(),
                            ErrorCode.SUB_ERR_IO_EXCEPTION,
                            "IO Exception: $t"
                        )
                    }

                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocketClient.sendMessage(TranslateConfigRequest(param.configuration).toString())
                        callbackWorking(getCallback())
                    }

                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        handleData(bytes.utf8())
                    }
                }
            )
        } catch (e: Exception) {
            callbackTranslationStop(
                callback,
                ErrorCode.SUB_ERR_IO_EXCEPTION,
                "Exception: ${e.message}"
            )
        }
    }

    // ---- AST v2.0 Audio Stream (同声传译) ----

    private fun startAstAudioStream(
        param: TranslateAstAudioParam, callback: OnTranslateResultCallback
    ) {
        // 同声传译 v2: 走统一语音侧 API Key (与 TTS/ASR/MT 共用)
        val apiKey = AiKeys.speech()
        if (apiKey.isEmpty()) {
            callbackTranslationStop(
                callback,
                ErrorCode.SUB_ERR_PARAMETER,
                "No AST auth (speech API Key)."
            )
            return
        }
        // TTS 空闲 → 保存记录
        TtsManager.getInstance().setStateCallback { state ->
            if (state == TtsManager.STATE_IDLE) {
                tryToSaveRecord()
            }
        }
        workState.data = Wrapper(param, callback)
        isUseStop = false
        lastSourceText = ""
        translationResult = null
        val sourceLang = param.configuration.SourceLanguage
        val targetLang = param.configuration.TargetLanguages.firstOrNull() ?: Language.LANG_EN
        astTranslation = SimultaneousTranslationV2()
        astTranslation?.start(
            sourceLang,
            targetLang,
            AIConfig.AST_MODE_S2T,
            callback = object : SimultaneousTranslationV2.AstCallback {
                override fun onReady() {
                    callbackWorking(callback)
                }

                override fun onSourceSubtitleStart(startTime: Int, spkChg: Boolean) {}

                override fun onSourceSubtitleText(text: String) {}

                override fun onSourceSubtitleEnd(startTime: Int, endTime: Int, text: String) {
                    lastSourceText = text
                }

                override fun onTranslationSubtitleStart(startTime: Int, spkChg: Boolean) {}

                override fun onTranslationSubtitleText(text: String) {}

                override fun onTranslationSubtitleEnd(
                    startTime: Int, endTime: Int, text: String
                ) {
                    handleAstTranslationEnd(text)
                }

                override fun onTTSStart(startTime: Int) {}

                override fun onTTSAudio(data: ByteArray) {}

                override fun onTTSEnd(startTime: Int, endTime: Int) {}

                override fun onUsage(
                    statusCode: Int, message: String, billing: AstBillingInfo?
                ) {}

                override fun onAudioMuted(durationMs: Int) {}

                override fun onError(code: Int, message: String) {
                    callbackTranslationStop(getCallback(), code, message)
                }

                override fun onStop() {
                    // AST 会话已结束；TTS 尚未处理完时延迟收尾，避免打断记录保存（与 volcengine 流程一致）
                    if (!TtsManager.getInstance().isIdleState()) return
                    tryToSaveRecord()
                    callbackTranslationStop(getCallback(), ErrorCode.ERR_NONE, "Success")
                }
            }
        )
    }

    // ---- Text Translation ----

    private fun translateText(
        apiKey: String,
        param: TranslateTextParam, callback: OnTranslateResultCallback
    ) {
        val textList = param.srcTextList
        if (textList.isEmpty()) {
            callbackTranslationStop(callback, ErrorCode.SUB_ERR_PARAMETER, "Text is empty.")
            return
        }
        workState.data = Wrapper(param, callback)
        callbackWorking(callback)
        workPool?.submit {
            JL_Log.d(TAG, "translateText", "start Task.")
            val httpResult = translateTextByUrl(apiKey, param)
            JL_Log.d(TAG, "translateText", "httpResult : $httpResult")
            val response = httpResult.data
            if (!httpResult.isSuccess() || response == null) {
                callbackTranslationStop(callback, httpResult.code, httpResult.message)
                return@submit
            }
            if (response.code != AIConfig.MT_CODE_SUCCESS) {
                callbackTranslationStop(
                    callback, ErrorCode.SUB_ERR_OP_FAILED,
                    "code: ${response.code}, ${response.message}"
                )
                return@submit
            }
            val translations = response.data?.translationList
            if (translations.isNullOrEmpty()) {
                callbackTranslationStop(
                    callback,
                    ErrorCode.SUB_ERR_RESPONSE_BAD_RESULT,
                    "No translation"
                )
                return@submit
            }
            try {
                val wrapper = workState.data ?: return@submit
                if (!isWorking()) return@submit
                val count = translations.size
                if (param.isSkipTts) {
                    countDownLatch?.let {
                        if (it.count > 0) {
                            it.await()
                        }
                        countDownLatch = null
                    }
                } else {
                    countDownLatch = CountDownLatch(count)
                }
                for (i in 0 until count) {
                    val srcText = textList[i]
                    val translation = translations[i]
                    val tr = TranslationResult()
                        .setId(param.roleInfo.translationMode.toLong())
                        .setNlpText(srcText)
                        .setSrcLanguage(translation.detectedSourceLanguage ?: param.srcLanguage)
                        .setDestLanguage(param.targetLanguage)
                        .setTranslationText(translation.translation ?: "")
                    if (param.isSkipTts) {
                        callbackTranslationResult(wrapper.callback, tr)
                    } else {
                        tryToTTS(wrapper, tr)
                    }
                }
                countDownLatch?.let {
                    if (it.count > 0) {
                        it.await()
                    }
                    countDownLatch = null
                }
                callbackTranslationStop(
                    wrapper.callback,
                    ErrorCode.ERR_NONE,
                    "Text translation completed."
                )
            } catch (e: Exception) {
                callbackTranslationStop(
                    getCallback(),
                    ErrorCode.SUB_ERR_IO_EXCEPTION,
                    "Exception: $e"
                )
            }
        }
    }

    /**
     * 文本翻译（含传输层重试）
     *
     * 大模型翻译服务偶发慢/冷启动很常见：同一台机、同一参数实测过 10s 读超时与 374ms 各一次。
     * 所以传输层失败自动重试 [MAX_TRANSPORT_RETRY] 次 —— 但**只重试「可能自愈」的失败**：
     * 超时/IO 异常、5xx、空响应体。参数错（4xx）、响应体解析失败、内容被拒这类，重试多少次都一样，
     * 直接返回（重试只会让用户白等 30s）。
     */
    private fun translateTextByUrl(
        apiKey: String, param: TranslateTextParam
    ): OpResult<MachineTranslateResponse> {
        // 源语言留空 = 让服务端自动检测（弹窗里源语种选「自动」时就是这条路径）
        val sourceLanguage = param.srcLanguage.takeIf { it.isNotEmpty() }
        val request = MachineTranslateRequest(sourceLanguage, param.targetLanguage, param.srcTextList)
        JL_Log.i(
            TAG, "translateTextByUrl",
            "翻译请求: source_language=${sourceLanguage ?: "(空=自动检测)"}" +
                    ", target_language=${param.targetLanguage}, textCount=${param.srcTextList.size}"
        )

        var retried = 0
        while (true) {
            val attempt = requestTranslate(apiKey, request)
            // 用户已点「取消」就别再重试了，把这次失败如实报回去（上层按取消处理）
            if (!attempt.retryable || retried >= MAX_TRANSPORT_RETRY || isUseStop) {
                return attempt.result
            }
            retried++
            JL_Log.w(
                TAG, "translateTextByUrl",
                "翻译请求失败，第 $retried 次重试: ${attempt.result.code} ${attempt.result.message}"
            )
        }
    }

    /**
     * 单次翻译请求（不发重试）
     */
    private fun requestTranslate(
        apiKey: String, request: MachineTranslateRequest
    ): TranslateAttempt {
        val body = request.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        return try {
            val builder = Request.Builder()
                .url(AIConfig.MT_API_URL)
                .post(body)
                .header(AIConfig.HEADER_API_KEY, apiKey)
                .header(AIConfig.MT_HEADER_RESOURCE_ID, AIConfig.MT_RESOURCE_ID)
                .header(AIConfig.MT_HEADER_REQUEST_ID, UUID.randomUUID().toString())
                .header(AIConfig.KEY_CONTENT_TYPE, "application/json; charset=utf-8")
            // 用 MT 专用的长超时客户端：默认客户端的 10s 读超时不够大模型翻译用
            AIConfig.mtHttpClient.newCall(builder.build()).execute().use { response ->
                if (response.isSuccessful) {
                    val bodyString = response.body?.string()
                    if (bodyString.isNullOrEmpty()) {
                        // 空响应体可能是服务端偶发，值得再试一次
                        TranslateAttempt(
                            OpResult(
                                AIConfig.OP_TRANSLATE, ErrorCode.SUB_ERR_NOT_FOUND_DATA,
                                "No Response Body."
                            ),
                            retryable = true
                        )
                    } else {
                        try {
                            val r = AIConfig.gson.fromJson(
                                bodyString,
                                MachineTranslateResponse::class.java
                            )
                            TranslateAttempt(
                                OpResult(AIConfig.OP_TRANSLATE, ErrorCode.ERR_NONE, data = r),
                                retryable = false
                            )
                        } catch (_: JsonSyntaxException) {
                            // 同一个响应体重试还是解析不出来
                            TranslateAttempt(
                                OpResult(
                                    AIConfig.OP_TRANSLATE, ErrorCode.SUB_ERR_PARSE_DATA,
                                    "Failed to parse data. $bodyString"
                                ),
                                retryable = false
                            )
                        }
                    }
                } else {
                    // 5xx 是服务端偶发，4xx 是请求本身有问题（参数 / 鉴权 / 未开通），只有前者值得重试。
                    // 响应体一起带上：服务端的拒绝原因都在里面
                    TranslateAttempt(
                        OpResult(
                            AIConfig.OP_TRANSLATE, ErrorCode.SUB_ERR_IO_EXCEPTION,
                            "Service reply an bad code(${response.code}). ${response.body?.string()}"
                        ),
                        retryable = response.code >= 500
                    )
                }
            }
        } catch (e: Exception) {
            // 这里**不能吞异常**：超时 / 断网 / 鉴权异常都会走到这，只报一句固定文案的话，
            // 现场只能看到一个 4113，根本分不清是哪种（曾经就这样把 10s 读超时埋了）
            JL_Log.e(TAG, "requestTranslate", "翻译请求异常: ${e.javaClass.simpleName}: ${e.message}")
            TranslateAttempt(
                OpResult(
                    AIConfig.OP_TRANSLATE, ErrorCode.SUB_ERR_OP_FAILED,
                    "Failed to translate text. ${e.javaClass.simpleName}: ${e.message}"
                ),
                retryable = true
            )
        }
    }

    // ---- Data Handling ----

    private fun handleData(data: String) {
        if (!isWorking() || data.isEmpty()) return
        val wrapper = workState.data ?: return
        val param = wrapper.param
        if (param !is TranslateAudioParam) return
        val audioParam = param
        val configuration = audioParam.configuration
        val callback = wrapper.callback
        val roleInfo = wrapper.roleInfo
        try {
            val response = AIConfig.gson.fromJson(data, TranslationResponse::class.java)
            JL_Log.d(TAG, "handleData", "roleInfo: $roleInfo, json: $data")
            val error = response.ResponseMetaData?.Error
            if (error != null) {
                if (error.Code != "-500" || error.Message != "INTERNAL_ERROR") {
                    callbackTranslationError(
                        callback, audioParam.recordId.toLong(),
                        ErrorCode.SUB_ERR_OP_FAILED, error.toString()
                    )
                } else {
                    // 服务端内部错误: 流式会话里偶发时后面可能还有结果, 不中断会话;
                    // 但必须留痕 —— 2026-11-06 面对面翻译整轮 4 次只回这个错误,
                    // 现场表现为「没有翻译也没有任何提示」, 靠这条日志才能和空结果对上
                    JL_Log.w(TAG, "handleData", "server internal error ignored: $error")
                }
                return
            }
            val subtitle = response.Subtitle ?: return
            if (subtitle.Definite == true) {
                if (translationResult == null) {
                    translationResult = TranslationResult()
                    translationResult?.setId(roleInfo.translationMode.toLong())
                }
                if (TextUtils.equals(subtitle.Language, configuration.SourceLanguage)) {
                    translationResult?.setSrcLanguage(subtitle.Language ?: "")
                        ?.setNlpText(subtitle.Text ?: "")
                } else {
                    translationResult?.setDestLanguage(subtitle.Language ?: "")
                        ?.setTranslationText(subtitle.Text ?: "")
                    // 设置TTS音频数据用于编解码器选择
                    translationResult?.setTranslationTTSData(
                        AudioData(audioSource, audioParam.audioType, ByteArray(0))
                    )
                    tryToTTS(wrapper, translationResult?.cloneObject() as TranslationResult)
                }
            }
        } catch (e: JsonSyntaxException) {
            callbackTranslationError(
                callback, audioParam.recordId.toLong(),
                ErrorCode.SUB_ERR_PARSE_DATA, "Failed to parse json. $e"
            )
        }
    }

    /** 处理 AST 翻译字幕结束事件 → 组装 TranslationResult 并走 TTS/记录管线 */
    private fun handleAstTranslationEnd(translatedText: String) {
        if (translatedText.isEmpty()) return
        val wrapper = workState.data ?: return
        val param = wrapper.param as? TranslateAstAudioParam ?: return
        val roleInfo = wrapper.roleInfo
        val configuration = param.configuration
        val targetLang = configuration.TargetLanguages.firstOrNull() ?: Language.LANG_EN
        if (translationResult == null) {
            translationResult = TranslationResult()
            translationResult?.setId(roleInfo.translationMode.toLong())
        }
        translationResult?.setSrcLanguage(configuration.SourceLanguage)
            ?.setNlpText(lastSourceText)
            ?.setDestLanguage(targetLang)
            ?.setTranslationText(translatedText)
        // 设置TTS音频数据用于编解码器选择
        translationResult?.setTranslationTTSData(
            AudioData(audioSource, param.audioType, ByteArray(0))
        )
        tryToTTS(wrapper, translationResult?.cloneObject() as TranslationResult)
    }

    // ---- Record Building ----

    private fun buildRecord(
        wrapper: Wrapper,
        result: TranslationResult,
        filePaths: Array<String>?
    ): TranslationRecord {
        val roleInfo = wrapper.roleInfo
        val record = TranslationRecord(
            mac = wrapper.mac,
            sessionId = sessionId,
            role = roleInfo.role,
            nikeName = roleInfo.getRoleName(GlassesApplication.application),
            srcText = result.nlpText,
            srcLanguage = result.srcLanguage,
            destText = result.translationText,
            destLanguage = result.destLanguage,
            updateTime = System.currentTimeMillis()
        )
        if (filePaths != null && filePaths.size >= 2) {
            val srcFilePath = filePaths[1]
            record.srcFilePath = srcFilePath
            record.srcFileDuration = WavUtil.getWavDuration(srcFilePath)
        }
        if (filePaths != null && filePaths.isNotEmpty()) {
            val destFilePath = filePaths[0]
            record.destFilePath = destFilePath
            record.destFileDuration = WavUtil.getWavDuration(destFilePath)
        }
        return record
    }

    private fun tryToTTS(wrapper: Wrapper, result: TranslationResult) {
        val callback = object : OnTtsResultCallback {
            override fun onStart() {}

            override fun onAudioData(result: TranslationResult, audioData: AudioData) {
                // 流式音频包: 以轻量结果复用 onTranslateResult 通道, 逐包上抛 → SDK 串行下发设备
                if (!isWorking()) return
                val packetResult = TranslationResult()
                    .setId(result.id)
                    .setTranslationTTSData(audioData)
                callbackTranslationResult(getCallback(), packetResult)
            }

            override fun onStop(result: TranslationResult, filePaths: Array<String>?) {
                if (!isWorking()) {
                    JL_Log.i(TAG, "tryToTTS", "Not Working.")
                    handleTtsStopEvent()
                    return
                }
                val mWrapper = workState.data ?: return
                val param = mWrapper.param
                val isSameRecord = !param.isIdAutoInc
                JL_Log.i(TAG, "tryToTTS", "onStop ---> $result")

                var record = buildRecord(mWrapper, result, filePaths)
                if (filePaths == null || filePaths.isEmpty()) {
                    record.id = param.getNextRecordId()
                    val finalRecord = if (isSameRecord && param.translationRecord != null) {
                        mergeTranslationRecord(param.translationRecord!!, record, false)
                    } else record
                    callbackTranslationResult(getCallback(), result)
                    callbackTranslationRecord(getCallback(), finalRecord)
                    return
                }

                val isMerged = isSameRecord && param.translationRecord != null
                if (isMerged) {
                    record.id = param.getNextRecordId()
                    //合并翻译内容, 合并音频需要放在子线程操作
                    if (!threadPool.isShutdown) {
                        threadPool.submit {
                            val wrapper1 = workState.data ?: return@submit
                            val target = mergeTranslationRecord(
                                wrapper1.param.translationRecord!!,
                                record,
                                true
                            )
                            JL_Log.d(
                                TAG,
                                "tryToTTS",
                                "mergeTranslationRecord on thread --> $target"
                            )
                            // 合并结果是尚未落库的新对象; 不清「已保存」判定的话, 它与 insert 前的
                            // 轮次 id 相同, 会被 isSaveRecord() 当成已保存而跳过
                            wrapper1.param.setSaveRecordId(-1)
                            wrapper1.param.translationRecord = target
                            uiHandler.post { tryToSaveRecord() }
                        }
                        return
                    }
                    record = mergeTranslationRecord(param.translationRecord!!, record, true)
                    JL_Log.d(TAG, "tryToTTS", "mergeTranslationRecord on main --> $record")
                } else {
                    // 新记录链的起点 (独立记录 或 合并链的第一条): 清掉上一条链的数据库主键,
                    // 否则本句会被误当成上一条链的合并结果而 update 到上一行
                    param.setSavedRecordId(0)
                }
                param.setSaveRecordId(-1)
                param.translationRecord = record
                tryToSaveRecord()
            }

            override fun onError(result: TranslationResult, code: Int, message: String) {
                callbackTranslationError(
                    getCallback(),
                    wrapper.param.recordId.toLong(),
                    code,
                    message
                )
                handleTtsStopEvent()
            }
        }
        val ret = TtsManager.getInstance()
            .addTask(wrapper.mac, wrapper.roleInfo, isUseA2DP, result, callback)
        JL_Log.d(TAG, "tryToTTS", "addTask ---> $ret")
        if (!ret) {
            val code = ErrorCode.SUB_ERR_OP_FAILED
            callback.onError(result, code, ErrorCode.code2Msg(code))
        }
    }

    private fun tryToSaveRecord() {
        val wrapper = workState.data ?: return
        val param = wrapper.param
        val record = param.translationRecord ?: return
        if (!record.isValidRecord() || param.isSaveRecord()) return
        val isIdleState = TtsManager.getInstance().isIdleState()
        JL_Log.d(
            TAG,
            "tryToSaveRecord",
            "$param\n  isConnected: ${isConnected()}, isIdleState: $isIdleState"
        )
        if (param.isIdAutoInc || param.translationWay == TranslateParam.WAY_TEXT
            || (!isConnected() && isIdleState)
        ) {
            val savedRecordId = param.savedRecordId
            if (savedRecordId > 0) {
                // 这条记录链已经落过库: 合并后的新记录必须更新原来那一行。
                // 反例(2026-11-06 面对面翻译日志): 断连时先保存了「你好，134测试测试13456。」(id=120),
                // 3ms 后同一请求的第二段 onStop 才合并出「… 123测试测试音频。」并以新 id 插入(id=125),
                // 于是记录页出现一条半截+一条完整的内容重叠记录, 两条还引用同一个 WAV 文件。
                record.id = savedRecordId
                param.setSaveRecordId(record.id)
                TranslationRepository.getInstance().updateTranslationRecord(record) { result ->
                    JL_Log.d(
                        TAG, "tryToSaveRecord",
                        "update record. id=$savedRecordId, result=$result"
                    )
                    handleTtsStopEvent()
                }
                return
            }
            if (savedRecordId < 0) {
                // insert 已提交、主键还没回来: 现在再插一条就会变成两条内容重叠的记录。
                // 先记脏, 由 insert 回调拿到主键后补一次 update。
                param.markSavedRecordDirty()
                return
            }
            param.setSavedRecordId(-1)
            param.setSaveRecordId(record.id)
            TranslationRepository.getInstance().addTranslationRecord(record) { id ->
                if (id <= 0) {
                    // 落库失败: 复位为未落库, 让后续保存重新走 insert (-1 会一直卡住这条链)
                    JL_Log.w(
                        TAG, "tryToSaveRecord",
                        "insert record failed. sessionId=$sessionId, record id=${record.id}"
                    )
                    param.setSavedRecordId(0)
                    if (param.consumeSavedRecordDirty()) {
                        tryToSaveRecord()
                    }
                    handleTtsStopEvent()
                    return@addTranslationRecord
                }
                JL_Log.d(
                    TAG, "tryToSaveRecord",
                    "insert record success. id=$id, sessionId=$sessionId, record id=${record.id}"
                )
                if (record.id != id) {
                    record.id = id
                }
                param.setSavedRecordId(id)
                param.setSaveRecordId(id)
                if (param.consumeSavedRecordDirty()) {
                    // insert 在途期间又合并了新内容 → 按刚拿到的主键补一次 update
                    tryToSaveRecord()
                }
                handleTtsStopEvent()
            }
        }
    }

    private fun handleTtsStopEvent() {
        val translationWay = getTranslationWay()
        if (translationWay == TranslateParam.WAY_AUDIO_STREAM
            || translationWay == TranslateParam.WAY_AST_AUDIO_STREAM
        ) {
            if (!isConnected() && TtsManager.getInstance().isIdleState()) {
                callbackTranslationStop(getCallback(), ErrorCode.ERR_NONE, "Success")
            }
        } else if (translationWay == TranslateParam.WAY_TEXT) {
            countDownLatch?.let {
                if (it.count > 0) it.countDown()
            }
        }
    }

    private fun mergeTranslationRecord(
        cacheRecord: TranslationRecord, newRecord: TranslationRecord, isMergeAudio: Boolean
    ): TranslationRecord {
        JL_Log.d(
            TAG, "mergeTranslationRecord", ("cacheRecord : " + cacheRecord
                    + ",\nnewRecord : " + newRecord
                    + ",\nisMergeAudio : " + isMergeAudio + ", thread : " + Thread.currentThread().name)
        )
        val record = newRecord.copy()
        // 幂等合并: 同一句(原文/译文与缓存尾部完全一致)因重复终态回调再次到达时, 不再重复 append。
        // 正常去重源头在 TtsManager (finishTtsTask 一次性), 此处兜底防 TTS 层的重复回调把记录写花
        val isDupSrc = cacheRecord.srcText.trim().endsWith(newRecord.srcText.trim())
        val isDupDest = cacheRecord.destText.trim().endsWith(newRecord.destText.trim())
        if (cacheRecord.srcText != newRecord.srcText && !isDupSrc) {
            record.srcText = cacheRecord.srcText + " " + newRecord.srcText
            if (isMergeAudio) {
                val output = cacheRecord.srcFilePath
                val input = newRecord.srcFilePath
                if (output.isNotEmpty() && input.isNotEmpty()) {
                    if (WavUtil.mergeWavFiles(
                            output,
                            input
                        )
                    ) {
                        record.srcFilePath = output
                        record.srcFileDuration = WavUtil.getWavDuration(output)
                        uiHandler.postDelayed(
                            { File(input).delete() },
                            (newRecord.destFileDuration * 1000L) + 300L
                        )
                    } else {
                        JL_Log.w(TAG, "mergeTranslationRecord", "mergeWavFiles failed. src text")
                    }
                }
            }
        }
        if (cacheRecord.destText != newRecord.destText && !isDupDest) {
            record.destText = cacheRecord.destText + " " + newRecord.destText
            if (isMergeAudio) {
                val output = cacheRecord.destFilePath
                val input = newRecord.destFilePath
                if (output.isNotEmpty() && input.isNotEmpty()) {
                    if (WavUtil.mergeWavFiles(
                            output,
                            input
                        )
                    ) {
                        record.destFilePath = output
                        record.destFileDuration = WavUtil.getWavDuration(output)
                        // 译文 wav 可能仍在 AudioPlayer 播放队列中，不可在此删除，交由会话结束时统一清理
                    } else {
                        JL_Log.w(TAG, "mergeTranslationRecord", "mergeWavFiles failed. dest text")
                    }
                }
            }
        }
        JL_Log.d(TAG, "mergeTranslationRecord", "record : $record")
        return record
    }

    private fun callbackWorking(callback: OnTranslateResultCallback?) {
        if (workState.state == StateResult.STATE_WORKING) return
        workState.state = StateResult.STATE_WORKING
        workState.code = 0
        workState.progress = 0f
        val translationWay = getTranslationWay()
        if (translationWay == TranslateParam.WAY_TEXT) {
            if (workPool == null || workPool!!.isShutdown) {
                workPool = Executors.newSingleThreadExecutor()
            }
        }
        callback?.onStart()
    }

    private fun callbackTranslationResult(
        callback: OnTranslateResultCallback?,
        result: TranslationResult
    ) {
        if (callback == null || workState.state != StateResult.STATE_WORKING) return
        callback.onTranslateResult(result)
    }

    private fun callbackTranslationRecord(
        callback: OnTranslateResultCallback?,
        record: TranslationRecord
    ) {
        if (callback == null || workState.state != StateResult.STATE_WORKING) return
        callback.onTranslateRecord(record)
    }

    private fun callbackTranslationError(
        callback: OnTranslateResultCallback?,
        id: Long,
        code: Int,
        message: String
    ) {
        if (callback == null || workState.state != StateResult.STATE_WORKING) return
        JL_Log.w(TAG, "callbackTranslationError", "code: ${CommonUtil.formatInt(code)}, $message")
        callback.onTranslateError(id, code, message)
    }

    private fun callbackTranslationStop(
        callback: OnTranslateResultCallback?,
        code: Int,
        message: String?
    ) {
        if (workState.state == StateResult.STATE_STOP) return
        var finalCode = code
        var finalMessage = message
        if (isUseStop) {
            finalCode = ErrorCode.ERR_NONE
            finalMessage = "User stops translating."
            isUseStop = false
        }
        JL_Log.i(
            TAG,
            "callbackTranslationStop",
            "code: ${CommonUtil.formatInt(finalCode)}, $finalMessage"
        )
        workState.state = StateResult.STATE_STOP
        TtsManager.getInstance().stop()
        callback?.onStop(finalCode, finalMessage)
        val translationWay = getTranslationWay()
        if (translationWay == TranslateParam.WAY_TEXT) {
            workPool?.let {
                if (!it.isShutdown) it.shutdownNow()
            }
            workPool = null
        }
    }

    private fun getCallback(): OnTranslateResultCallback? = workState.data?.callback

    private fun getTranslationWay(): Int = workState.data?.param?.translationWay ?: -1

    private fun isConnected(): Boolean =
        if (getTranslationWay() == TranslateParam.WAY_AST_AUDIO_STREAM) astTranslation?.isWorking == true
        else webSocketClient.isConnected()

    // ---- Inner Classes ----

    private class Wrapper(
        val param: TranslateParam,
        val callback: OnTranslateResultCallback
    ) {
        val mac: String get() = param.mac
        val roleInfo: RoleInfo get() = param.roleInfo
    }

    /**
     * 单次翻译请求的结果
     *
     * @param result    本次结果（成功或失败）
     * @param retryable 失败是否值得重试：只有**传输层偶发**失败为真，见 [translateTextByUrl]
     */
    private data class TranslateAttempt(
        val result: OpResult<MachineTranslateResponse>,
        val retryable: Boolean
    )
}

