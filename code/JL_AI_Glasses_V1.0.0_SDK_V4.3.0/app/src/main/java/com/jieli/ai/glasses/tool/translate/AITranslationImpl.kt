package com.jieli.ai.glasses.tool.translate

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.data.model.ai.AIError
import com.jieli.ai.glasses.data.model.translation.RoleInfo
import com.jieli.ai.glasses.data.model.translation.TranslateState
import com.jieli.ai.glasses.data.model.translation.TranslationRecord
import com.jieli.ai.glasses.tool.ai.doubao.translate.MachineTranslation
import com.jieli.ai.glasses.tool.ai.doubao.translate.OnTranslateResultCallback
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.TranslateAstAudioParam
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.TranslateAudioParam
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.TranslateTextParam
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.language.Language
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.request.Configuration
import com.jieli.ai.glasses.tool.ai.doubao.tts.TtsManager
import com.jieli.ai.glasses.tool.translate.codec.AudioCodec
import com.jieli.ai.glasses.tool.translate.codec.JLAV2Codec
import com.jieli.ai.glasses.tool.translate.codec.OpusCodec
import com.jieli.ai.glasses.tool.translate.codec.PcmCodec
import com.jieli.ai.glasses.tool.translate.player.AudioPlayer
import com.jieli.ai.glasses.util.NetworkUtil
import com.jieli.ai.glasses.util.PcmKit
import com.jieli.bluetooth.annotation.AudioSource
import com.jieli.bluetooth.annotation.AudioType
import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.bean.translation.TranslationMode
import com.jieli.bluetooth.bean.translation.TranslationResult
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.interfaces.rcsp.translation.AITranslationCallback
import com.jieli.bluetooth.interfaces.rcsp.translation.IAITranslationApi
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.jl_audio_decode.opus.model.OpusOption
import java.io.FileInputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.random.Random

/**
 * AITranslationImpl
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: AI云翻译实现 - 编解码器管理 + 云翻译桥接
 */
class AITranslationImpl(
    /**
     * 设备地址
     */
    private val mac: String
) : IAITranslationApi {

    companion object {
        private const val TAG = "AITranslationImpl"

        /**
         * 文件翻译停止看门狗: 文件音频上传完成开始计时; 每收到一个识别/翻译结果(或落库记录)就重置;
         * 连续 [WRITE_AUDIO_FILE_GRACE_MS] 无新结果 → 主动 stopDecodeStream 结束翻译会话,
         * 给 AST 服务器留足 flush 尾句译文的时间(不再按固定上传前宽限掐断)
         */
        private const val WRITE_AUDIO_FILE_GRACE_MS = 3000L

        /**
         * 文件翻译"首段"看门狗上限: 首段用于覆盖「录音开头静音 / 服务端处理长文件」导致的首次结果延迟。
         * 一个长录音(如 11s)若前 3s 无有效语音, 服务器可能 >3s 才吐出第一句, 固定 3s 会提前掐断整个会话。
         * 首段宽限 = 文件时长相关(见 [estimatePcmDurationMs]), 收到首个结果后回落为 [WRITE_AUDIO_FILE_GRACE_MS]。
         */
        private const val WRITE_AUDIO_FILE_FIRST_RESULT_GRACE_MAX_MS = 10000L

        /** 等待文件上传开始/完成的超时(ms); 超过视为会话未就绪, 主动收尾 */
        private const val WRITE_AUDIO_FILE_UPLOAD_TIMEOUT_MS = 20000L

        /** 主动收尾后等待翻译会话真正结束的回调超时(ms) */
        private const val WRITE_AUDIO_FILE_STOP_TIMEOUT_MS = 1000L

        /**
         * 判「一条结果都没有」前等 TTS 收尾的上限(ms)
         *
         * 字幕到达要先走 TTS 合成, 合成完成才落库并上抛结果 —— 这个窗口晚于看门狗的宽限。
         * 2026-11-13 日志: 18.1 看门狗到期 → 18.5 收到字幕 → 19.1 判无结果 → 20.0 记录才落库,
         * 界面同时出现译文和「未获得翻译结果，请靠近麦克风后重试」。
         */
        private const val WRITE_AUDIO_FILE_TTS_TIMEOUT_MS = 5000L

        /**
         * TTS 空闲后再等结果上抛的收尾窗口(ms)
         *
         * TTS worker 置空闲与其 onStop 回调里的落库/上抛相差几毫秒，不留窗口会在这一瞬间
         * 仍读到 resultCount = 0。
         */
        private const val WRITE_AUDIO_FILE_RESULT_SETTLE_MS = 300L

        /** 判定"有声"采样的最小 |amplitude|; 16bit 下静音底噪通常 <200, 语音采样很容易 >1000 */
        const val REC_ACTIVE_SAMPLE_AMP = 300
    }

    /**
     * 工作状态
     */
    private var workState: TranslateState = TranslateState.STATE_IDLE

    /**
     * AI云翻译事件回调
     */
    private var translateCallback: TranslationStateCallback? = null

    /**
     * 回调封装器
     */
    private var wrapper: Wrapper? = null

    /**
     * 音频解码器
     */
    private var decoder: AudioCodec? = null

    /**
     * 第二个音频解码器
     */
    private var secondDecoder: AudioCodec? = null

    /**
     * 源语言
     */
    private var srcLanguage: String = Language.LANG_ZH

    /**
     * 翻译语言
     */
    private val destLanguage: MutableList<String> = mutableListOf(Language.LANG_EN)

    /**
     * 会议ID
     */
    private var sessionId: Int = 0

    /**
     * 是否使用A2DP播报
     */
    private var isUseA2DP: Boolean = false

    /**
     * 是否使用同声传译 AST v2.0 引擎
     */
    private var useAstEngine: Boolean = false

    /**
     * 任务线程池
     */
    private var threadPool: ExecutorService? = null

    /**
     * 文本翻译器
     */
    private var textTranslation: MachineTranslation? = null

    override fun isWorking(): Boolean = workState == TranslateState.STATE_WORKING

    fun isPaused(): Boolean = workState == TranslateState.STATE_PAUSE

    override fun startTranslating(mode: TranslationMode, callback: AITranslationCallback) {
        Wrapper(isUseA2DP, mode, translateCallback, callback).let {
            wrapper = it
            SystemClock.sleep(80)
            initDecoder(mode, it)
            postTranslateState(TranslateState.STATE_WORKING)
            it.postStartEvent()
        }
    }

    override fun stopTranslating() {
        JL_Log.d(TAG, "stopTranslating", "")
        releaseDecoder()
        AudioPlayer.getInstance().release()
        postTranslateState(TranslateState.STATE_IDLE)
        val cb = wrapper
        if (cb != null) {
            cb.postStopEvent(ErrorCode.ERR_NONE, "Stop Translating.")
            wrapper = null
        }
    }

    override fun writeAudio(audioData: AudioData) {
        if (!isWorking() || wrapper == null) return
        val mode = wrapper!!.mode.mode
        if ((mode == TranslationMode.MODE_CALL_TRANSLATION && audioData.source == AudioData.SOURCE_E_SCO_DOWN_LINK)
            || (mode == TranslationMode.MODE_FACE_TO_FACE_TRANSLATION && audioData.type != Constants.AUDIO_TYPE_PCM)
        ) {
            secondDecoder?.writeAudioData(audioData)
            return
        }
        decoder?.writeAudioData(audioData)
    }

    fun setTranslateCallback(callback: TranslationStateCallback?) {
        translateCallback = callback
    }

    fun updateLanguage(srcLanguage: String, destLanguage: List<String>) {
        JL_Log.d(TAG, "updateLanguage", "srcLanguage: $srcLanguage, destLanguage: $destLanguage")
        this.srcLanguage = srcLanguage
        if (destLanguage.isNotEmpty()) {
            this.destLanguage.clear()
            this.destLanguage.addAll(destLanguage)
        }
    }

    fun setSessionId(sessionId: Int) {
        this.sessionId = sessionId
    }

    fun setUseA2DP(useA2DP: Boolean) {
        isUseA2DP = useA2DP
    }

    fun setUseAstEngine(useAst: Boolean) {
        useAstEngine = useAst
    }

    fun pauseTranslate(): Boolean {
        if (!isWorking()) return false
        JL_Log.d(TAG, "pauseTranslate", "")
        releaseDecoder()
        postTranslateState(TranslateState.STATE_PAUSE)
        return true
    }

    fun resumeTranslate(): Boolean {
        if (!isPaused()) return false
        val w = wrapper ?: return false
        initDecoder(w.mode, w)
        postTranslateState(TranslateState.STATE_WORKING)
        return true
    }

    fun isTextTranslating(): Boolean = textTranslation?.isWorking() == true

    fun translateText(roleInfo: RoleInfo, texts: List<String>): Boolean {
        if (textTranslation == null) {
            textTranslation = MachineTranslation().apply {
                sessionId = this@AITranslationImpl.sessionId
                isUseA2DP = this@AITranslationImpl.isUseA2DP
            }
        }
        if (textTranslation!!.isWorking()) return false
        val srcLang = getSrcLanguageByRole(roleInfo)
        val destLang = getDestLanguageByRole(roleInfo)
        JL_Log.d(TAG, "translateText", "srcLang: $srcLang, destLang: $destLang")
        textTranslation!!.start(
            TranslateTextParam(mac, roleInfo, (wrapper?.recordId ?: 0), srcLang, destLang, texts),
            wrapper!!
        )
        return true
    }

    // ---- File-based Audio ---- (used by F2F phone mic)

    fun writeAudioFile(roleInfo: RoleInfo, pcmFilePath: String) {
        writeAudioFile(roleInfo, AudioData.SOURCE_PHONE_MIC, Constants.AUDIO_TYPE_PCM, pcmFilePath)
    }

    fun writeAudioFile(
        roleInfo: RoleInfo, @AudioSource source: Int, @AudioType type: Int,
        filePath: String
    ) {
        val thread = threadPool
        if (thread == null || thread.isShutdown || !isWorking()) {
            JL_Log.w(TAG, "writeAudioFile", "No working")
            return
        }
        val codec = getAudioCodec(roleInfo, source, type)
        if (codec == null) {
            JL_Log.w(TAG, "writeAudioFile", "Not found audio codec.")
            return
        }
        JL_Log.d(TAG, "writeAudioFile", "start. filePath: $filePath")
        thread.submit {
            // 上传前先量化录音能量, 用于区分「录音真为空/太轻(VAD 没触发)」与「服务端偶发不识别」:
            // 排查 2026-09-04 多次 "no translation result" 时, 该行日志直接给出 dur/active/peak/rms/verdict
            val energy = analyzeRecordingEnergy(filePath, type)
            JL_Log.d(TAG, "writeAudioFile", "rec energy: $energy")
            // 空录音(长按刚过判定就松手等)没有可识别的音频: 提交上去服务端必回
            // err_code 1012 "No valid data found in input audio", 还白等一轮看门狗。
            // 这里直接拦掉并给出可操作的提示, 不再建立翻译会话。
            if (type == Constants.AUDIO_TYPE_PCM && energy.durationMs <= 0) {
                val id = (wrapper?.recordId ?: 0).toLong()
                wrapper?.onTranslateError(id, AIError.PARAM_NO_VALID_AUDIO, "No valid audio in recording.")
                JL_Log.w(
                    TAG, "writeAudioFile",
                    "empty recording, skip translating. energy=[$energy], filePath: $filePath"
                )
                return@submit
            }
            // 文件翻译会话状态机(统一监视器驱动):
            //   1. 等 AST 就绪并整段文件上传完成(uploadFinished)
            //   2. 上传完成起跑「停止看门狗」: 每收到识别/翻译结果(resultCount++)就重置计时
            //   3. 3s 无新结果 / 自然结束(onStop) / 超时 才收尾, 避免固定宽限把 AST 尾句译文掐断
            val lock = Object()
            var uploadFinished = false
            var resultCount = 0
            var stopped = false
            var stopReason = ErrorCode.ERR_NONE
            var stopMessage = ""

            JL_Log.d(TAG, "writeAudioFile", "startDecodeStream")
            val srcLang = getSrcLanguageByRole(roleInfo)
            val destLang = listOf(getDestLanguageByRole(roleInfo))
            codec.startDecodeStream(
                CustomAudioStreamCallback(
                    mac, codec, roleInfo, srcLang, destLang,
                    sessionId, isUseA2DP, false,
                    (wrapper?.recordId ?: 0), useAstEngine,
                    object : OnTranslateResultCallback {
                        override fun onTranslateRecord(record: TranslationRecord) {
                            wrapper?.onTranslateRecord(record)
                            // 识别结果已落库上抛 → 同样视为"有新结果", 重置看门狗
                            synchronized(lock) {
                                resultCount++
                                lock.notifyAll()
                            }
                        }

                        override fun onStart() {
                            // AST 会话就绪后才回调: 整段文件在此同步上送, 完成后标记上传结束
                            writeFileData(codec, source, type, filePath)
                            synchronized(lock) {
                                uploadFinished = true
                                lock.notifyAll()
                            }
                        }

                        override fun onTranslateResult(result: TranslationResult) {
                            wrapper?.onTranslateResult(result)
                            // 收到识别/合成结果 → 重置停止看门狗
                            synchronized(lock) {
                                resultCount++
                                lock.notifyAll()
                            }
                        }

                        override fun onTranslateError(id: Long, code: Int, message: String) {
                            JL_Log.i(TAG, "writeAudioFile", "onTranslateError --> $code, $message")
                            wrapper?.onTranslateError(id, code, message)
                        }

                        override fun onStop(reason: Int, message: String) {
                            JL_Log.i(TAG, "writeAudioFile", "onStop --> $reason, $message")
                            wrapper?.onStop(reason, message)
                            synchronized(lock) {
                                stopReason = reason
                                stopMessage = message
                                stopped = true
                                lock.notifyAll()
                            }
                        }
                    })
            )

            // 等文件上传完成(超时兜底, 防 AST 一直不就绪导致永久阻塞)
            synchronized(lock) {
                val uploadDeadline = SystemClock.uptimeMillis() + WRITE_AUDIO_FILE_UPLOAD_TIMEOUT_MS
                while (!uploadFinished && !stopped) {
                    val remain = uploadDeadline - SystemClock.uptimeMillis()
                    if (remain <= 0) break
                    try {
                        lock.wait(minOf(remain, 500L))
                    } catch (_: InterruptedException) {
                        break
                    }
                }
                // 上传完成 → 跑停止看门狗; 有新结果会 notify 提前唤醒并重新计时
                if (!stopped && uploadFinished) {
                    // 首段宽限: 覆盖「开头静音 / 服务器处理长文件」导致的首次结果延迟。
                    // 短文件(≤3s)回落 3s; 长文件按文件时长放大, 上限见 WRITE_AUDIO_FILE_FIRST_RESULT_GRACE_MAX_MS,
                    // 避免整段录音还没被服务器处理完就被提前掐断 → "no translation result"(见 2026-09-04 11s 录音日志)。
                    val fileDurationMs = estimatePcmDurationMs(filePath, type)
                    var graceMs = maxOf(
                        WRITE_AUDIO_FILE_GRACE_MS,
                        minOf(fileDurationMs, WRITE_AUDIO_FILE_FIRST_RESULT_GRACE_MAX_MS)
                    )
                    var lastResultMark = resultCount
                    while (!stopped) {
                        try {
                            lock.wait(graceMs)
                        } catch (_: InterruptedException) {
                            break
                        }
                        if (stopped) break
                        if (resultCount != lastResultMark) {
                            lastResultMark = resultCount
                            // 已收到首个结果 → 后续停顿用短宽限即可, 避免长文件尾句后仍空等
                            graceMs = WRITE_AUDIO_FILE_GRACE_MS
                            continue
                        }
                        // 连续 graceMs 无新识别/翻译结果:
                        // 若 TTS 队列仍在合成/编码/下发, 说明会话还在产出(可能上一句刚被服务端掐断、正由
                        // TtsManager 看门狗强收并兜底上抛文字), 此时不应判超时掐断, 否则会把整句译文一起丢掉
                        if (TtsManager.getInstance().isCreateTts()) {
                            graceMs = WRITE_AUDIO_FILE_GRACE_MS
                            continue
                        }
                        // 真正空闲且无新结果 → 看门狗到期
                        break
                    }
                }
            }
            // 快照终态: 看门狗到期(未自然结束)则主动收尾
            val needStop = synchronized(lock) { !stopped }
            if (needStop) {
                JL_Log.d(TAG, "writeAudioFile", "watchdog timeout, stop decode & translate session.")
                codec.stopDecodeStream()
                // 等待收尾回调(SDK 收尾链异步触发 onStop)
                val stopDeadline = SystemClock.uptimeMillis() + WRITE_AUDIO_FILE_STOP_TIMEOUT_MS
                synchronized(lock) {
                    while (!stopped) {
                        val remain = stopDeadline - SystemClock.uptimeMillis()
                        if (remain <= 0) break
                        try {
                            lock.wait(remain)
                        } catch (_: InterruptedException) {
                            break
                        }
                    }
                }
            }
            // 看门狗到期时服务端结果可能刚回来、正在 TTS 合成: 合成完成才会落库并上抛结果,
            // 此刻 resultCount 仍是 0。不等它收尾就判「没有翻译结果」会误报 —— 见
            // WRITE_AUDIO_FILE_TTS_TIMEOUT_MS 的日志判据。
            synchronized(lock) {
                val ttsDeadline = SystemClock.uptimeMillis() + WRITE_AUDIO_FILE_TTS_TIMEOUT_MS
                while (resultCount == 0 && !TtsManager.getInstance().isIdleState()
                    && SystemClock.uptimeMillis() < ttsDeadline
                ) {
                    try {
                        lock.wait(100L)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
                // TTS 置空闲与其 onStop 里的落库上抛有几毫秒差, 再留一个收尾窗口
                if (resultCount == 0) {
                    try {
                        lock.wait(WRITE_AUDIO_FILE_RESULT_SETTLE_MS)
                    } catch (_: InterruptedException) {
                    }
                }
            }
            val snapshot = synchronized(lock) {
                Triple(resultCount, stopReason, stopMessage)
            }
            if (snapshot.first == 0) {
                JL_Log.w(
                    TAG, "writeAudioFile",
                    "no translation result. energy=[$energy], " +
                            "reason=${CommonUtil.formatInt(snapshot.second)}, ${snapshot.third}"
                )
                // 一条结果都没有, 且过程中没上报过错误(典型: 服务端 -500 INTERNAL_ERROR 被
                // MachineTranslation 静默忽略) → 兜底提示, 否则界面就是「没有翻译也没有任何提示」
                if (snapshot.second == ErrorCode.ERR_NONE) {
                    val id = (wrapper?.recordId ?: 0).toLong()
                    wrapper?.onTranslateError(id, AIError.SERVER_NO_RESULT, "No translation result.")
                }
            }
            JL_Log.d(TAG, "writeAudioFile", "stop")
        }
    }

    // ---- Device Recording (F2F mode) ----

    fun startDeviceRecordDecoder(roleInfo: RoleInfo): Boolean {
        val callback = wrapper ?: return false
        secondDecoder?.let { decoder ->
            stopDeviceRecordDecoder().also { if (it) SystemClock.sleep(100) }
            val srcLang = getSrcLanguageByRole(roleInfo)
            val destLang = listOf(getDestLanguageByRole(roleInfo))
            decoder.startDecodeStream(
                CustomAudioStreamCallback(
                    mac, decoder, roleInfo,
                    srcLang, destLang, sessionId, isUseA2DP, false,
                    callback.recordId, useAstEngine, callback
                )
            )
            return true
        }
        return false
    }

    fun stopDeviceRecordDecoder(): Boolean {
        secondDecoder?.let { decoder ->
            if(decoder.isWorking){
                decoder.stopDecodeStream()
                return true
            }
        }
        return false
    }

    // ---- Decoder Management ----

    private fun initDecoder(mode: TranslationMode, callback: TranslationStateCallback) {
        releaseDecoder()
        JL_Log.d(TAG, "initDecoder", "$mode")
        when (val translationMode = mode.mode) {
            TranslationMode.MODE_IDLE, TranslationMode.MODE_RECORD -> { /* 不处理 */
            }

            TranslationMode.MODE_CALL_TRANSLATION, TranslationMode.MODE_CALL_RECORD -> {
                when (mode.audioType) {
                    Constants.AUDIO_TYPE_OPUS -> {
                        decoder = OpusCodec()
                        if (translationMode == TranslationMode.MODE_CALL_TRANSLATION) {
                            secondDecoder = OpusCodec()
                        }
                    }

                    Constants.AUDIO_TYPE_JLA_V2 -> {
                        decoder = JLAV2Codec()
                        secondDecoder = JLAV2Codec()
                    }
                }
                decoder?.let { d ->
                    val option = OpusOption().apply {
                        if (translationMode == TranslationMode.MODE_CALL_RECORD) {
                            isHasHead = false;
                            channel = 2;
                            packetSize = 80
                        }
                    }
                    d.startDecodeStream(
                        option,
                        CustomAudioStreamCallback(
                            mac, d,
                            RoleInfo(translationMode, RoleInfo.ROLE_PHONE),
                            srcLanguage, destLanguage, sessionId, isUseA2DP, true,
                            (wrapper?.recordId ?: 0), useAstEngine, callback
                        )
                    )
                }
                secondDecoder?.let { sd ->
                    val deviceRole = RoleInfo(translationMode, RoleInfo.ROLE_DEVICE)
                    val srcLang = getSrcLanguageByRole(deviceRole)
                    val destLang = listOf(getDestLanguageByRole(deviceRole))
                    sd.startDecodeStream(
                        CustomAudioStreamCallback(
                            mac, sd, deviceRole,
                            srcLang, destLang, sessionId, isUseA2DP, true,
                            (wrapper?.recordId ?: 0), useAstEngine, callback
                        )
                    )
                }
            }

            TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO -> {
                if (mode.audioType == Constants.AUDIO_TYPE_OPUS) {
                    decoder = OpusCodec()
                }
                decoder?.let { d ->
                    d.startDecodeStream(
                        OpusOption().setHasHead(false).setChannel(2).setPacketSize(80),
                        CustomAudioStreamCallback(
                            mac, d,
                            RoleInfo(translationMode, RoleInfo.ROLE_PHONE),
                            srcLanguage, destLanguage, sessionId, isUseA2DP, true,
                            (wrapper?.recordId ?: 0), useAstEngine, callback
                        )
                    )
                }
            }

            TranslationMode.MODE_FACE_TO_FACE_TRANSLATION -> {
                initThreadPool()
                decoder = PcmCodec()
                secondDecoder = when (mode.audioType) {
                    Constants.AUDIO_TYPE_OPUS -> OpusCodec()
                    Constants.AUDIO_TYPE_JLA_V2 -> JLAV2Codec()
                    else -> null
                }
            }

            TranslationMode.MODE_AUDIO_TRANSLATION, TranslationMode.MODE_RECORDING_TRANSLATION -> {
                if (mode.recordingStrategy == TranslationMode.STRATEGY_CUSTOM_RECORDING) {
                    JL_Log.d(TAG, "initDecoder", "APP Record")
                    decoder = PcmCodec()
                } else {
                    decoder = when (mode.audioType) {
                        Constants.AUDIO_TYPE_OPUS -> OpusCodec()
                        Constants.AUDIO_TYPE_JLA_V2 -> JLAV2Codec()
                        Constants.AUDIO_TYPE_PCM -> PcmCodec()
                        else -> null
                    }
                }
                decoder?.startDecodeStream(
                    CustomAudioStreamCallback(
                        mac, decoder!!,
                        RoleInfo(translationMode, RoleInfo.ROLE_PHONE),
                        srcLanguage, destLanguage, sessionId, isUseA2DP, true,
                        (wrapper?.recordId ?: 0), useAstEngine, callback
                    )
                )
            }
        }
    }

    private fun releaseDecoder() {
        JL_Log.i(TAG, "releaseDecoder", "")
        // OPUS 解码流仍在运行时释放解码器，库回调的是 onComplete 而不是 onError；而翻译 TTS 的停止
        // 原本挂在错误回调链上（stopAiTranslation → callbackTranslationStop）。若不在释放前显式停 TTS，
        // 退出/暂停翻译后未播完的译文会继续播。
        // 只判 OPUS：PCM/JLA_V2 走别的库，没有这条链路。
        val decodingOpus = (decoder as? OpusCodec)?.isWorking == true ||
                (secondDecoder as? OpusCodec)?.isWorking == true
        decoder?.release()
        decoder = null
        secondDecoder?.release()
        secondDecoder = null
        if (decodingOpus) {
            JL_Log.i(TAG, "releaseDecoder", "opus decode stream is active, stop tts.")
            TtsManager.getInstance().stop()
        }
        releaseThreadPool()
    }

    private fun initThreadPool() {
        releaseThreadPool()
        threadPool = Executors.newSingleThreadExecutor()
    }

    private fun releaseThreadPool() {
        threadPool?.let {
            if (!it.isShutdown) it.shutdownNow()
        }
        threadPool = null
    }

    private fun postTranslateState(state: TranslateState) {
        if (workState == state) return
        workState = state
        if (workState == TranslateState.STATE_IDLE) {
            textTranslation?.let {
                if (it.isWorking()) it.stop()
            }
            textTranslation = null
        }
        wrapper?.onTranslateState(state)
    }

    private fun getSrcLanguageByRole(roleInfo: RoleInfo): String {
        val targetLang = if (destLanguage.isEmpty()) Language.LANG_EN else destLanguage[0]
        return if (roleInfo.role == RoleInfo.ROLE_DEVICE) targetLang else srcLanguage
    }

    private fun getDestLanguageByRole(roleInfo: RoleInfo): String {
        val targetLang = if (destLanguage.isEmpty()) Language.LANG_EN else destLanguage[0]
        return if (roleInfo.role == RoleInfo.ROLE_DEVICE) srcLanguage else targetLang
    }

    private fun getAudioCodec(
        roleInfo: RoleInfo, @AudioSource source: Int,
        @AudioType type: Int
    ): AudioCodec? {
        return if (roleInfo.translationMode == TranslationMode.MODE_FACE_TO_FACE_TRANSLATION) {
            if (type != Constants.AUDIO_TYPE_PCM) secondDecoder else decoder
        } else {
            if (source == AudioData.SOURCE_E_SCO_DOWN_LINK) secondDecoder else decoder
        }
    }

    /**
     * 估算录音文件时长(ms), 用于文件翻译收尾看门狗的首段宽限。
     *
     * 仅对 PCM(16k/16bit/mono) 文件估算; 其它编码(OPUS/JLA)返回 0, 由调用方回落固定短宽限。
     */
    private fun estimatePcmDurationMs(filePath: String, type: Int): Long {
        if (type != Constants.AUDIO_TYPE_PCM) return 0L
        val bytes = try {
            java.io.File(filePath).length()
        } catch (_: Exception) {
            0L
        }
        val bytesPerSec = 16000L * 2L // 16k * 16bit/mono
        return if (bytesPerSec > 0) bytes * 1000L / bytesPerSec else 0L
    }

    /**
     * 量化录音能量, 用于区分「录音为空/太轻(服务端 VAD 判定无有效语音)」与「录音正常但服务端偶发不识别」。
     *
     * 仅对 PCM16 逐采样统计:
     * - peak    : 最大 |sample|
     * - rms     : 均方根(线性)
     * - active  : |sample| ≥ [REC_ACTIVE_SAMPLE] 的时长; 语音 RMS 一般 1000~8000, 静音/底噪通常 < 200
     * - verdict : SILENT / VERY_QUIET / SPARSE / NORMAL
     */
    private fun analyzeRecordingEnergy(filePath: String, type: Int): RecEnergy {
        if (type != Constants.AUDIO_TYPE_PCM) return RecEnergy(0L, 0L, 0, 0.0)
        var peak = 0
        var sumSq = 0.0
        var count = 0L
        var activeSamples = 0L
        val buf = ByteArray(200 * 32)
        try {
            FileInputStream(filePath).use { fis ->
                while (true) {
                    val n = fis.read(buf)
                    if (n <= 0) break
                    var i = 0
                    while (i + 1 < n) {
                        val lo = buf[i].toInt() and 0xFF
                        val hi = buf[i + 1].toInt()
                        val sample = (lo or (hi shl 8)).toShort().toInt()
                        val a = if (sample < 0) -sample else sample
                        if (a > peak) peak = a
                        sumSq += (a.toLong() * a).toDouble()
                        if (a >= REC_ACTIVE_SAMPLE_AMP) activeSamples++
                        count++
                        i += 2
                    }
                }
            }
        } catch (_: Exception) {
        }
        if (count == 0L) return RecEnergy(0L, 0L, 0, 0.0)
        val samplesPerSec = 16000L
        return RecEnergy(
            durationMs = count * 1000L / samplesPerSec,
            activeMs = activeSamples * 1000L / samplesPerSec,
            peak = peak,
            rms = if (count > 0) kotlin.math.sqrt(sumSq / count) else 0.0
        )
    }

    private data class RecEnergy(
        val durationMs: Long,
        val activeMs: Long,
        val peak: Int,
        val rms: Double
    ) {
        val verdict: String
            get() = when {
                durationMs <= 0 -> "EMPTY"
                activeMs < 200 -> "SILENT"
                peak < 600 -> "VERY_QUIET"
                activeMs * 100L / durationMs < 15 -> "SPARSE"
                else -> "NORMAL"
            }

        override fun toString(): String {
            val ratioPct = if (durationMs <= 0) 0 else (activeMs * 100L / durationMs).toInt()
            val dbFs = if (rms <= 0.0) -99.0 else 20.0 * Math.log10(rms / 32768.0)
            return "dur=${durationMs}ms active=${activeMs}ms($ratioPct%) " +
                    "peak=$peak rms=${rms.toInt()} dBFS=${"%.1f".format(dbFs)} verdict=$verdict"
        }
    }

    private fun writeFileData(
        codec: AudioCodec, @AudioSource source: Int,
        @AudioType type: Int, filePath: String
    ) {
        if (!codec.isWorking) return
        try {
            FileInputStream(filePath).use { fis ->
                val buf = ByteArray(200 * 32)
                var bytesLeft = fis.available()
                while (bytesLeft > 0) {
                    val readSize = fis.read(buf)
                    if (readSize == -1) break
                    val data = buf.copyOfRange(0, readSize)
                    codec.writeAudioData(AudioData(source, type, data))
                    bytesLeft -= readSize
                }
            }
        } catch (e: Exception) {
            JL_Log.w(TAG, "writeFileData", "Exception: ${e.message}")
        }
        // 注意: 这里不再立即 stopDecodeStream()。
        // 一旦立刻结束, 解码 onStop 链会马上 stopAiTranslation → AST 发 StopSession,
        // 若服务器还没把尾句(最后一句)的译文 flush 回来就会被丢弃。
        // 收尾由 writeAudioFile 的宽限(WRITE_AUDIO_FILE_GRACE_MS)统一处理: 到期/自然结束再停。
    }

    // ---- Inner Classes ----

    private class CustomAudioStreamCallback(
        /** 设备地址 */
        private val mac: String,
        /** 解码器 */
        private val decoder: AudioCodec,
        /** 角色信息 */
        private val roleInfo: RoleInfo,
        /** 源语言 */
        private val srcLanguage: String,
        /** 目标语言 */
        private val destLanguage: List<String>,
        /** 会议ID */
        private val sessionId: Int,
        /** 是否通过A2DP播放 */
        private val isUseA2DP: Boolean,
        /** 记录ID是否自增 */
        private val isIdAutoInc: Boolean,
        /** 记录ID */
        private val recordId: Int,
        /** 是否使用同声传译 AST v2.0 引擎 */
        private val useAstEngine: Boolean,
        /** AI云翻译回调 */
        private val callback: OnTranslateResultCallback
    ) : AudioCodec.OnAudioStreamCallback {

        companion object {
            /** 最大重试次数 */
            private const val MAX_RETRY_COUNT = 3

            /** 重试基础退避延迟(ms) */
            private const val RETRY_BASE_DELAY_MS = 500L
        }

        /**
         * 机器翻译
         */
        private var aiTranslation: MachineTranslation? = null

        /**
         * 第二声道机器翻译
         */
        private var secondAiTranslation: MachineTranslation? = null

        /**
         * 失败重试次数(整个解码会话累计, 防止无限重试)
         */
        private var retryCount: Int = 0

        /**
         * 重试调度
         */
        private val retryHandler = Handler(Looper.getMainLooper())

        init {
            initAITranslation()
        }

        private fun initAITranslation() {
            val mode = roleInfo.translationMode
            if (mode == TranslationMode.MODE_RECORD || mode == TranslationMode.MODE_CALL_RECORD) return
            aiTranslation = MachineTranslation().apply {
                sessionId = this@CustomAudioStreamCallback.sessionId
                isUseA2DP = this@CustomAudioStreamCallback.isUseA2DP
            }
            // 通话翻译立体声模式，初始化第二声道AI翻译服务
            if (mode == TranslationMode.MODE_CALL_TRANSLATION_WITH_STEREO) {
                secondAiTranslation = MachineTranslation().apply {
                    sessionId = this@CustomAudioStreamCallback.sessionId
                    isUseA2DP = this@CustomAudioStreamCallback.isUseA2DP
                }
            }
        }

        override fun onStart(type: Int) {
            startAITranslate(type)
        }

        override fun onStop(type: Int, result: String) {
            onError(type, ErrorCode.ERR_NONE, "")
        }

        override fun onError(type: Int, code: Int, message: String) {
            stopAiTranslation(code, message)
        }

        override fun onStream(srcType: Int, audioType: Int, data: ByteArray) {
            if (srcType == decoder.audioType) handleDecodedData(audioType, data)
        }

        /**
         * 引擎选择:
         * - 面对面翻译(手机按住说话/眼镜端按键录音)是「整句/整段」输入,
         *   走机器翻译引擎音频流(SpeechTranslate, WAY_AUDIO_STREAM): 收尾用 StopTranslateRequest 语义,
         *   flush 尾句可靠, 不受实时同传 V2 的 VAD/半双工结束会话竞态影响。
         * - 同声传译/通话翻译等持续实时流仍走同声传译 V2 (AST, useAstEngine=true)。
         */
        private fun resolveUseAstEngine(): Boolean =
            useAstEngine && roleInfo.translationMode != TranslationMode.MODE_FACE_TO_FACE_TRANSLATION

        private fun startAITranslate(audioType: Int) {
            val translateCallback = object : OnTranslateResultCallback {
                override fun onTranslateRecord(record: TranslationRecord) {
                    callback.onTranslateRecord(record)
                }

                override fun onStart() {
                    callback.onStart()
                }

                override fun onTranslateResult(result: TranslationResult) {
                    callback.onTranslateResult(result)
                }

                override fun onTranslateError(id: Long, code: Int, message: String) {
                    callback.onTranslateError(id, code, message)
                }

                override fun onStop(reason: Int, message: String) {
                    // 解码器仍在工作且非用户主动停止 → 视为异常中断, 有限重试(带退避)
                    if (decoder.isWorking && reason != ErrorCode.ERR_NONE) {
                        // 没有可用通路时重试没有意义: 3 次退避(500/1000/1500ms)只是把同一个失败推迟 3 秒,
                        // 用户看到的是「进了翻译页什么都不发生, 几秒后才弹错误并退出去」。直接上报, 让界面
                        // 提示「无可用网络」并立刻退出翻译模式。只有「有通路但请求没走通」的弱网才值得重试
                        // (切网/瞬断多半能在退避窗口内恢复)。
                        //
                        // 判据只认 hasAvailableNetwork, 不认 VALIDATED —— 后者要等系统联网自检跑完,
                        // 会把「刚恢复的网络」误判成没网(见 NetworkUtil 注释)。
                        if (!NetworkUtil.hasAvailableNetwork(GlassesApplication.application)) {
                            JL_Log.w(
                                TAG,
                                "onStop",
                                "no available network, skip retry.\n" +
                                        "report error: ${CommonUtil.formatInt(reason)}, $message"
                            )
                            stopAiTranslation(ErrorCode.ERR_NONE, "")
                            callback.onStop(reason, message)
                            return
                        }
                        if (retryCount < MAX_RETRY_COUNT) {
                            retryCount++
                            val delayMs = RETRY_BASE_DELAY_MS * retryCount
                            JL_Log.i(
                                TAG,
                                "onStop",
                                "retry translate. count=$retryCount, delayMs=$delayMs"
                            )
                            retryHandler.postDelayed({
                                if (decoder.isWorking) {
                                    startAITranslate(decoder.audioType)
                                }
                            }, delayMs)
                            return
                        }
                        // 重试耗尽 → 清理翻译资源, 并直接向上层返回错误
                        JL_Log.w(
                            TAG,
                            "onStop",
                            "retry exhausted.\n" +
                                    "report error: ${CommonUtil.formatInt(reason)}, $message"
                        )
                        stopAiTranslation(ErrorCode.ERR_NONE, "")
                        callback.onStop(reason, message)
                        return
                    }
                    callback.onStop(reason, message)
                }
            }
            aiTranslation?.let {
                if (!it.isWorking()) {
                    if (resolveUseAstEngine()) {
                        it.start(
                            TranslateAstAudioParam(
                                mac, roleInfo,
                                Configuration(srcLanguage, destLanguage), audioType,
                                isIdAutoInc, recordId
                            ), translateCallback
                        )
                    } else {
                        it.start(
                            TranslateAudioParam(
                                mac, roleInfo,
                                Configuration(srcLanguage, destLanguage), audioType,
                                isIdAutoInc, recordId
                            ), translateCallback
                        )
                    }
                }
            }
            secondAiTranslation?.let {
                if (!it.isWorking()) {
                    // 第二个角色——对端用户，语种对调
                    val secondRole = RoleInfo(
                        roleInfo.translationMode,
                        if (roleInfo.role == RoleInfo.ROLE_DEVICE) RoleInfo.ROLE_PHONE else RoleInfo.ROLE_DEVICE
                    )
                    // 角色对调，翻译语种也要对调
                    val sourceLang = destLanguage.firstOrNull() ?: Language.LANG_EN
                    val targetLang = listOf(srcLanguage)
                    if (resolveUseAstEngine()) {
                        it.start(
                            TranslateAstAudioParam(
                                mac, secondRole,
                                Configuration(sourceLang, targetLang), audioType,
                                isIdAutoInc, recordId
                            ), translateCallback
                        )
                    } else {
                        it.start(
                            TranslateAudioParam(
                                mac, secondRole,
                                Configuration(sourceLang, targetLang), audioType,
                                isIdAutoInc, recordId
                            ), translateCallback
                        )
                    }
                }
            }
        }

        private fun stopAiTranslation(code: Int, message: String) {
            // 主动停止时取消所有待执行的重试任务
            retryHandler.removeCallbacksAndMessages(null)
            aiTranslation?.let {
                if (code != ErrorCode.ERR_NONE) {
                    it.callbackTranslationStop(code, message)
                }
                it.stop()
            }
            aiTranslation = null
            secondAiTranslation?.let {
                if (code != ErrorCode.ERR_NONE) {
                    it.callbackTranslationStop(code, message)
                }
                it.stop()
            }
            secondAiTranslation = null
        }

        private fun handleDecodedData(audioType: Int, data: ByteArray) {
            if (data.isEmpty()) return
            val audioData = decoder.lastAudioData
            val source = audioData?.source ?: AudioData.SOURCE_PHONE_MIC

            // 通话翻译立体声: 混合上下行 → 分离左右声道分别翻译
            if (source == AudioData.SOURCE_E_SCO_MIX) {
                val dataArray = PcmKit.splitStereoPcmData(data)
                val leftPcm = dataArray[0]   // 左声道=上行
                val rightPcm = dataArray[1]  // 右声道=下行
                if (leftPcm.isNotEmpty())
                    aiTranslation?.let {
                        if (it.isWorking()) it.writeAudio(
                            AudioData.SOURCE_E_SCO_UP_LINK,
                            leftPcm
                        )
                    }
                if (rightPcm.isNotEmpty())
                    secondAiTranslation?.let {
                        if (it.isWorking()) it.writeAudio(
                            AudioData.SOURCE_E_SCO_DOWN_LINK,
                            rightPcm
                        )
                    }
                return
            }
            aiTranslation?.let { if (it.isWorking()) it.writeAudio(source, data) }
        }
    }

    private class Wrapper(
        private val isUseA2DP: Boolean,
        val mode: TranslationMode,
        private val globalCallback: TranslationStateCallback?,
        private val callback: AITranslationCallback
    ) : TranslationStateCallback {

        var recordId: Int = Random.nextInt(256)
            private set

        override fun onStart() {}

        override fun onTranslateResult(result: TranslationResult) {
            if (!isUseA2DP && result.translationTTSData != null) {
                callback.onTranslateResult(result)
            }
            globalCallback?.onTranslateResult(result)
        }

        override fun onTranslateError(id: Long, code: Int, message: String) {
            autoInc()
            callback.onTranslateError(id, code, message)
            globalCallback?.onTranslateError(id, code, message)
        }

        override fun onStop(reason: Int, message: String) {
            autoInc()
            if (reason != ErrorCode.ERR_NONE) {
//                onTranslateError(recordId.toLong(), reason, message)
                JL_Log.i(TAG, "onStop", "(postStopEvent) ---> ${CommonUtil.formatInt(reason)}, $message")
                postStopEvent(reason, message)
            }
        }

        override fun onTranslateState(state: TranslateState) {
            globalCallback?.onTranslateState(state)
        }

        override fun onTranslateRecord(record: TranslationRecord) {
            autoInc()
            globalCallback?.onTranslateRecord(record)
        }

        fun postStartEvent() {
            callback.onStart()
            globalCallback?.onStart()
        }

        fun postStopEvent(reason: Int, message: String) {
            callback.onStop(reason, message)
            globalCallback?.onStop(reason, message)
        }

        private fun autoInc() {
            recordId = (recordId + 1) % 65536
        }
    }
}
