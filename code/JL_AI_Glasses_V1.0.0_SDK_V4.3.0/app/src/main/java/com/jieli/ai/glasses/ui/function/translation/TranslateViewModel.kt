package com.jieli.ai.glasses.ui.function.translation

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.local.repository.TranslationRepository
import com.jieli.ai.glasses.data.model.ai.AIError
import com.jieli.ai.glasses.data.model.result.OpResult
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.data.model.translation.RoleInfo
import com.jieli.ai.glasses.data.model.translation.TranslateState
import com.jieli.ai.glasses.data.model.translation.TranslationRecord
import com.jieli.ai.glasses.data.model.translation.TranslationSession
import com.jieli.ai.glasses.tool.ai.AIFeatureCoordinator
import com.jieli.ai.glasses.tool.ai.doubao.translate.model.language.Language
import com.jieli.ai.glasses.tool.ai.doubao.tts.TtsManager
import com.jieli.ai.glasses.tool.translate.AITranslationImpl
import com.jieli.ai.glasses.tool.translate.TranslationStateCallback
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.ai.glasses.util.NetworkUtil
import com.jieli.ai.glasses.util.TranslateUtil
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.bean.record.RecordParam
import com.jieli.bluetooth.bean.record.RecordState
import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.bean.translation.TranslationMode
import com.jieli.bluetooth.bean.translation.TranslationResult
import com.jieli.bluetooth.constant.AttrAndFunCode
import com.jieli.bluetooth.constant.Command
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.impl.rcsp.record.RecordOpImpl
import com.jieli.bluetooth.impl.rcsp.translation.TranslationImpl
import com.jieli.bluetooth.interfaces.rcsp.callback.BTRcspEventCallbackManager
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback
import com.jieli.bluetooth.interfaces.rcsp.record.OnRecordStateCallback
import com.jieli.bluetooth.interfaces.rcsp.translation.TranslationCallback
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * TranslateViewModel - 翻译功能逻辑实现
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 */
class TranslateViewModel(val device: BluetoothDevice) : BluetoothViewModel() {

    companion object {

        /** 工作时间计数消息 */
        private const val MSG_COUNT_WORK_TIME = 0x3211

        private const val INIT_SESSION_ID = -1

        /**
         * 进入翻译失败后的重试间隔
         *
         * 等 AI 会话结束的判据是设备回 STATE_IDLE，但设备可能刚回完 IDLE、内部模式切换还没
         * 收敛，此时 setMode 仍会回 RESULT_DEVICE_IS_BUSY。延迟重试一次比直接报错稳。
         */
        private const val ENTER_RETRY_DELAY_MS = 800L

        /**
         * 翻译模式被设备切到 IDLE 后的确认窗口
         *
         * 设备按键拉起 AI 对话时，翻译模式的通知(0x34)与 AI 会话开始(0x32)的先后不保证。
         * 不能一收到 IDLE 就认定用户要退出翻译 —— 先等一下确认是不是 AI 抢占了模式，
         * 否则误触 AI 键会把翻译页直接关掉。
         */
        private const val AI_PREEMPT_CONFIRM_DELAY_MS = 500L

        /**
         * 失败结果的用户提示
         *
         * 网络类失败**不给用户看错误码和英文报文** —— 提示要回答的是「现在该怎么办」：没有通路就去
         * 开网，有通路但请求没走通就是弱网、稍后重试即可。现场踩过：这里原先一律拼成
         * 「[AI翻译] 操作失败, 错误码: 1101, 描述信息: Unable to resolve host "openspeech.bytedance.com"...」，
         * 测试同学据此报了「翻译功能坏了」。
         *
         * 分两层判：先由错误码确认「这是网络类失败」（见 [isNetworkError]），再用 NetworkUtil 分
         * 「没通路」与「弱网」。**别只凭 NetworkUtil 判定** —— 断网时鉴权失败/参数错误同样会报出来，
         * 那类要说「操作失败」，说成「请检查网络」会让用户白折腾。
         *
         * 口径与 [com.jieli.ai.glasses.ui.viewmodel.AppUpdateViewModel]、
         * [com.jieli.ai.glasses.tool.chat.AIChatManager] 保持一致。
         *
         * @param context 上下文
         * @param result  失败的操作结果
         * @return 提示文案；非网络类失败回落到通用的「操作失败 + 错误码」模板
         */
        fun buildErrorTips(context: Context, result: OpResult<*>): String {
            // 空录音/没有有效语音: 这是操作问题, 直接告诉用户怎么重试, 别给错误码
            if (result.code == AIError.PARAM_NO_VALID_AUDIO) {
                return context.getString(R.string.tips_no_valid_audio)
            }
            // 服务端没有返回任何结果 (典型: 服务端 -500 INTERNAL_ERROR): 同样用可操作的提示
            if (result.code == AIError.SERVER_NO_RESULT) {
                return context.getString(R.string.tips_no_translation_result)
            }
            // 等 AI 对话退出超时：设备仍占着工作模式，翻译进不去。给一句能指导操作的提示，
            // 不要展示 12303 / 0x3010 这类设备报文
            if (result.op == BluetoothViewModel.OP_ENTER_TRANSLATION_MODE
                && result.code == ErrorCode.SUB_ERR_OPERATION_TIMEOUT
            ) {
                return context.getString(R.string.tips_ai_chat_exiting_retry)
            }
            if (!isNetworkError(result.code)) {
                return BluetoothViewModel.printOpFailedMsg(
                    context, result.op, result.code, result.message
                )
            }
            // 连着 WiFi 但出不去（拔了路由器上行网线、连上假热点）对用户就是「没网」，所以带上
            // VALIDATED。它只影响措辞，不影响重试决策 —— 那个在 AITranslationImpl 里只认
            // hasAvailableNetwork（理由见 NetworkUtil 注释）。
            val hasNetwork = NetworkUtil.hasAvailableNetwork(context)
            val validated = hasNetwork && NetworkUtil.isNetworkValidated(context)
            return context.getString(
                if (!hasNetwork || !validated) R.string.tips_no_network else R.string.tips_network_error
            )
        }

        /**
         * 错误码是否属于「网络类」
         *
         * 翻译链路上两套错误码并存：App 侧的 [AIError]（网络类固定占 1100-1199，见其分段注释）和 SDK
         * 侧的 [ErrorCode.SUB_ERR_IO_EXCEPTION]（0x5002，非 AST 的音频流 WebSocket 失败用它）。
         * 按区间判而不是逐个枚举，是为了让以后新增的网络码（1104…）自动落进来。
         */
        fun isNetworkError(code: Int): Boolean =
            code in AIError.NETWORK_RANGE || code == ErrorCode.SUB_ERR_IO_EXCEPTION
    }

    /** AI云翻译代理实现 */
    private val aiTranslation = AITranslationImpl(getMac(device))

    /** 翻译功能实现 */
    private val translation = TranslationImpl.instance(rcspController.rcspOp, aiTranslation)

    /** 翻译数据库操作 */
    private val repository = TranslationRepository.getInstance()

    /** 录音 */
    private var recordOp: RecordOpImpl? = null

    /** 翻译会议ID */
    private var sessionId = INIT_SESSION_ID

    /**
     * 等待 AI 会话结束超时，翻译页正在关闭
     *
     * 置位后不再接受进入/退出操作，避免页面关闭过程中又发起新的命令。
     */
    private var closingPage = false

    /** 是否正在等 AI 会话结束（enterMode 去重，避免重复发起进入流程） */
    private var awaitingEnter = false

    /**
     * AI 对话抢占了翻译，等它退出后再恢复翻译
     *
     * 翻译优先级高于 AI 对话：设备按键拉起 AI 会话时，本页立即请求它退出，并保持页面不关；
     * AI 退回 IDLE 后按最近一次的模式重新进入翻译。
     */
    private var resumeTranslationAfterAIChat = false

    /** 最近一次进入翻译的参数（AI 让位后按原模式恢复） */
    private var lastEnterMode: TranslationMode? = null
    private var lastSrcLanguage: String = Language.LANG_ZH
    private var lastDestLanguage: String = Language.LANG_EN

    /** 本次页面是否已经成功进入过翻译模式（AI 抢占后判断“要不要恢复”用，不依赖设备模式缓存） */
    private var translationSessionActive = false

    /** 本次 IDLE 是否由用户主动退出触发（是则不必再做 AI 抢占确认，立即关页） */
    private var exitingByUser = false

    /** 翻译会话收尾是否已执行（handleModeChange/destroy/AI 抢占三条路径共用） */
    private var sessionFinishing = false

    /** 关闭翻译页事件序号：每次关闭自增，粘性值让横竖屏重建后的新界面也能感知 */
    private var finishPageEventId = 0L

    /** UI处理 */
    private val handler = Handler(Looper.getMainLooper()) { msg ->
        if (msg.what == MSG_COUNT_WORK_TIME) {
            handleWorkTime(msg.arg1)
        }
        true
    }

    // ---- Callbacks ----

    /** 翻译事件回调 */
    private val translationCallback = object : TranslationCallback {
        override fun onModeChange(device: BluetoothDevice, mode: TranslationMode) {
            if (!BluetoothUtil.deviceEquals(device, this@TranslateViewModel.device)) return
            JL_Log.d(tag, "onModeChange by device", "device : $device, $mode")
            handleModeChange(mode)
        }

        override fun onReceiveAudioData(device: BluetoothDevice, audioData: AudioData) {}

        override fun onError(device: BluetoothDevice, code: Int, message: String) {
            JL_Log.w(
                tag,
                "onError by device",
                "device : ${printfDeviceMsg(device)}, code : $code, $message"
            )
        }
    }

    /** RCSP事件回调 */
    private val rcspEventCallback = object : BTRcspEventCallbackManager() {
        override fun onPhoneCallStatusChange(device: BluetoothDevice, status: Int) {
            val mode = getTranslationMode()
            val translationMode = TranslateUtil.getTranslationMode(mode)
            if (isTranslating() && status == 1
                && translationMode != TranslationMode.MODE_CALL_TRANSLATION
                && TranslateUtil.isPhoneInCall(getContext())
            ) {
                //非通话翻译模式，翻译过程中来电， APP主动退出翻译模式
                JL_Log.w(
                    tag, "onPhoneCallStatusChange",
                    "device : $device, status : $status,\n" +
                            " Because the translation mode is interrupted by the incoming call."
                )
                exitMode()
            }
        }
    }

    /** 翻译状态回调 */
    private val translateStateCallback = object : TranslationStateCallback {

        override fun onTranslateState(state: TranslateState) {
            if (state == TranslateState.STATE_WORKING) {
                if (!handler.hasMessages(MSG_COUNT_WORK_TIME)) {
                    val time = _workTimeMLD.value ?: 0
                    handler.sendMessage(handler.obtainMessage(MSG_COUNT_WORK_TIME, time, 0))
                }
            } else {
                handler.removeMessages(MSG_COUNT_WORK_TIME)
            }
            _translateStateMLD.postValue(state)
        }

        override fun onTranslateRecord(record: TranslationRecord) {
            _translationRecordMLD.postValue(
                OpResult(OP_AI_TRANSLATION, ErrorCode.ERR_NONE, data = record)
            )
        }

        override fun onStart() {}
        override fun onTranslateResult(result: TranslationResult) {}
        override fun onTranslateError(id: Long, code: Int, message: String) {
            _translationRecordMLD.postValue(
                OpResult(OP_AI_TRANSLATION, code, message)
            )
        }

        override fun onStop(reason: Int, message: String) {}
    }

    /** 设备录音状态回调 */
    private val recordStateCallback: OnRecordStateCallback =
        OnRecordStateCallback { device, state ->
            JL_Log.d(tag, "onStateChange", "device : $device, $state")
            when (state.state) {
                RecordState.RECORD_STATE_START -> {
                    val mode = getTranslationMode()
                    val translationMode = mode?.mode ?: TranslationMode.MODE_IDLE
                    aiTranslation.startDeviceRecordDecoder(
                        RoleInfo(translationMode, RoleInfo.ROLE_DEVICE)
                    )
                    _deviceRecordStateMLD.postValue(
                        StateResult(
                            OP_DEVICE_RECORD, StateResult.STATE_WORKING,
                            ErrorCode.ERR_NONE
                        )
                    )
                }

                RecordState.RECORD_STATE_WORKING -> {
                    val param = state.recordParam
                    val data = state.voiceDataBlock
                    aiTranslation.writeAudio(
                        AudioData(AudioData.SOURCE_DEVICE_MIC, param.voiceType, data)
                    )
                }

                RecordState.RECORD_STATE_IDLE -> {
                    val code = state.reason
                    val message = state.message
                    aiTranslation.stopDeviceRecordDecoder()
                    _deviceRecordStateMLD.postValue(
                        StateResult(OP_DEVICE_RECORD, StateResult.STATE_STOP, code, message)
                    )
                }
            }
        }


    // ---- LiveData ----

    /** 初始化结果回调 */
    private val _initMLD: MutableLiveData<Int> = MutableLiveData<Int>()
    val initMLD: LiveData<Int> = _initMLD

    /** 静音状态回调 */
    private val _muteStateMLD = MutableLiveData<Boolean>()
    val muteStateMLD: LiveData<Boolean> = _muteStateMLD

    /** 模式切换回调 */
    private val _modeChangeMLD = MutableLiveData<TranslationMode>()
    val modeChangeMLD: LiveData<TranslationMode> = _modeChangeMLD

    /** 工作时间回调 */
    private val _workTimeMLD = MutableLiveData<Int>()
    val workTimeMLD: LiveData<Int> = _workTimeMLD

    /** 翻译状态回调 */
    private val _translateStateMLD = MutableLiveData<TranslateState>()
    val translateStateMLD: LiveData<TranslateState> = _translateStateMLD

    /** 翻译结果回调 */
    private val _translationRecordMLD = MutableLiveData<OpResult<TranslationRecord>>()
    val translationRecordMLD: LiveData<OpResult<TranslationRecord>> = _translationRecordMLD

    /** 设备录音回调 */
    private val _deviceRecordStateMLD = MutableLiveData<StateResult<Boolean>>()
    val deviceRecordStateMLD: LiveData<StateResult<Boolean>> = _deviceRecordStateMLD

    /** 保存会议记录结果回调 */
    private val _saveSessionRecordMLD = MutableLiveData<OpResult<Int>>()
    val saveSessionRecordMLD: LiveData<OpResult<Int>> = _saveSessionRecordMLD

    /** 关闭翻译页事件（AI 对话接管设备 / 等待 AI 退出超时） */
    private val _finishPageMLD = MutableLiveData<Long>()
    val finishPageMLD: LiveData<Long> = _finishPageMLD

    init {
        aiTranslation.setTranslateCallback(translateStateCallback)
        if (translation.isSupportTranslation) {
            rcspController.addBTRcspEventCallback(rcspEventCallback)
            translation.addTranslationCallback(translationCallback)
            syncDeviceState()
        }
        observeAIChatSession()
    }

    override fun destroy() {
        JL_Log.d(tag, "destroy", "")
        finishTranslationSession()
        rcspController.removeBTRcspEventCallback(rcspEventCallback)
        translation.removeTranslationCallback(translationCallback)
        aiTranslation.setTranslateCallback(null)
        aiTranslation.stopTranslating()
        translation.destroy()
        super.destroy()
    }

    /** 当前音量 */
    private val currentVol: Int = run {
        val volume = getCurrentVolume()
        val vol = if (volume == 0) getMaxVolume() / 2 else volume
        _muteStateMLD.postValue(volume == 0)
        vol
    }

    // ---- Public API ----

    fun isInCalling(): Boolean {
        val deviceInfo = getDeviceInfo(device) ?: run {
            JL_Log.d(tag, "isInCalling", "no device info.")
            return false
        }
        JL_Log.d(tag, "isInCalling", "PhoneStatus : ${deviceInfo.phoneStatus}")
        return TranslateUtil.isPhoneInCall(getContext()) || deviceInfo.phoneStatus == 1
    }

    fun isSupportCallTranslationWithStereo(): Boolean =
        translation.isSupportCallTranslationWithStereo

    fun isTranslating(): Boolean = translation.isWorking

    /**
     * 翻译会话是否正在收尾（写库中）
     *
     * 收尾结果（会议 ID）由数据库异步回填后经 [saveSessionRecordMLD] 上抛；页面收到设备 IDLE
     * 时不能立刻关闭，否则紧接着的跳转/关闭回调会落在已 finish 的 Activity 上。
     */
    fun isFinishingSession(): Boolean = sessionFinishing && sessionId != INIT_SESSION_ID

    fun isMute(): Boolean = _muteStateMLD.value == true

    fun getTranslationMode(): TranslationMode? = translation.translationMode

    fun getCurrentVolume(): Int {
        val deviceInfo = getDeviceInfo(device) ?: return 0
        return deviceInfo.volume
    }

    fun getMaxVolume(): Int {
        val deviceInfo = getDeviceInfo(device) ?: return 0
        return deviceInfo.maxVol
    }

    fun setMuteState(enable: Boolean) {
        val volume = if (enable) 0 else currentVol
        JL_Log.d(tag, "setMuteState", "enable : $enable, volume : $volume")
        rcspController.adjustVolume(device, volume, BooleanResult(OP_SET_VOLUME, success = { _, _ ->
            _muteStateMLD.postValue(volume == 0)
        }))
    }

    fun enterMode(translationMode: TranslationMode, srcLanguage: String, destLanguage: String) {
        if (closingPage) {
            JL_Log.d(tag, "enterMode", "skip. page is closing.")
            return
        }
        if (awaitingEnter) {
            JL_Log.d(tag, "enterMode", "skip. previous enter is waiting for ai chat idle.")
            return
        }
        lastEnterMode = translationMode
        lastSrcLanguage = srcLanguage
        lastDestLanguage = destLanguage
        awaitingEnter = true
        viewModelScope.launch {
            // AI 对话与翻译在设备侧互斥：AI 会话未结束就发 setMode，固件必回 RESULT_DEVICE_IS_BUSY。
            // 先发 EXIT 并等设备真正回 STATE_IDLE（不是等 EXIT 的 ACK）再进翻译。
            val idle = AIFeatureCoordinator.awaitAIChatIdle()
            awaitingEnter = false
            if (closingPage) return@launch
            if (!idle) {
                JL_Log.w(tag, "enterMode", "ai chat still busy, abort entering translation.")
                _opResultMLD.postValue(
                    OpResult(
                        OP_ENTER_TRANSLATION_MODE,
                        ErrorCode.SUB_ERR_OPERATION_TIMEOUT,
                        ErrorCode.code2Msg(ErrorCode.SUB_ERR_OPERATION_TIMEOUT)
                    )
                )
                closePageAfterAiTimeout()
                return@launch
            }
            enterModeInternal(translationMode, srcLanguage, destLanguage, attempt = 0)
        }
    }

    fun exitMode() {
        exitMode(false)
    }

    fun exitMode(noSaveRecord: Boolean) {
        if (closingPage) {
            JL_Log.d(tag, "exitMode", "skip. page is closing.")
            return
        }
        if (!isTranslating()) return
        exitingByUser = true
        JL_Log.d(tag, "exitMode", "${getTranslationMode()}, noSaveRecord : $noSaveRecord")
        if (noSaveRecord && sessionId != INIT_SESSION_ID) {
            repository.removeTranslationSession(sessionId) {
                JL_Log.d(tag, "exitMode", "remove session success. id = $sessionId")
                sessionId = INIT_SESSION_ID
                exitMode()
            }
            return
        }
        translation.exitMode(object : OnRcspActionCallback<Int> {
            override fun onSuccess(device: BluetoothDevice?, message: Int?) {
                message?.let {
                    if (it == ErrorCode.ERR_NONE) {
                        _opResultMLD.postValue(
                            OpResult(OP_EXIT_TRANSLATION_MODE, ErrorCode.ERR_NONE)
                        )
                        return
                    }
                    onError(
                        device,
                        BaseError.buildResponseBadResult(it, Command.CMD_TRANSLATION_MODE)
                    )
                }
            }

            override fun onError(device: BluetoothDevice?, error: BaseError?) {
                if (error == null) return
                _opResultMLD.postValue(
                    OpResult(OP_EXIT_TRANSLATION_MODE, error.subCode, error.message)
                )
            }
        })
    }

    fun writeAudioData(audioData: AudioData) {
        val mode = getTranslationMode() ?: return
        if (mode.mode <= TranslationMode.MODE_RECORD) return
        if (aiTranslation.isWorking) {
            aiTranslation.writeAudio(audioData)
        }
    }

    fun writePcmFile(pcmPath: String) {
        val mode = getTranslationMode() ?: return
        if (mode.mode == TranslationMode.MODE_IDLE) return
        aiTranslation.writeAudioFile(RoleInfo(mode.mode, RoleInfo.ROLE_PHONE), pcmPath)
    }


    fun isTextTranslating(): Boolean = aiTranslation.isTextTranslating()

    fun translateText(text: String): Boolean {
        if (text.isEmpty()) return false
        val mode = getTranslationMode() ?: return false
        if (mode.mode == TranslationMode.MODE_IDLE) return false
        return aiTranslation.translateText(RoleInfo(mode.mode, RoleInfo.ROLE_PHONE), listOf(text))
    }

    fun isDeviceRecoding(): Boolean {
        return recordOp?.isRecording(device) ?: false
    }

    fun startDeviceRecording(): Boolean {
        val mode = getTranslationMode()
        if (null == mode || mode.mode != TranslationMode.MODE_FACE_TO_FACE_TRANSLATION) {
            JL_Log.i(tag, "startDeviceRecording", "Not in face-to-face mode.")
            return false
        }
        if (isDeviceRecoding()) {
            JL_Log.i(tag, "startDeviceRecording", "Recording")
            return false
        }
        recordOp?.let {
            val param =
                RecordParam(mode.audioType, mode.sampleRate / 1000, RecordParam.VAD_WAY_SDK)
            it.startRecord(device, param, null)
            return true
        }
        return false
    }

    fun stopDeviceRecording(): Boolean {
        recordOp?.let {
            if (it.isRecording(device)) {
                it.stopRecord(device, 0, null)
            }
            return true
        }
        return false
    }

    fun isPaused(): Boolean = aiTranslation.isPaused()

    fun pauseTranslate() {
        aiTranslation.pauseTranslate()
    }

    fun resumeTranslate() {
        aiTranslation.resumeTranslate()
    }

    fun switchLanguage(srcLanguage: String, destLanguage: String) {
        aiTranslation.updateLanguage(srcLanguage, listOf(destLanguage))
        JL_Log.d(tag, "switchLanguage", "src: $srcLanguage, dest: $destLanguage")
    }

    // ---- Private Methods ----

    /**
     * 订阅 AI 会话开始事件
     *
     * 翻译优先级高于 AI 对话：设备按键误触拉起 AI 会话时，不能让它把正在进行的翻译打断。
     * 非粘性事件 —— 打开页面时已经存在的 AI 会话由 [enterMode] 的门禁处理。
     */
    private fun observeAIChatSession() {
        viewModelScope.launch {
            AIFeatureCoordinator.aiChatSessionStarts.collect { event ->
                if (BluetoothUtil.deviceEquals(event.device, device)) {
                    onAIChatSessionStarted()
                }
            }
        }
    }

    /**
     * 进入翻译模式的真实下发（已通过 AI 会话门禁）
     *
     * @param attempt 0 表示首试，1 表示延迟重试
     */
    private fun enterModeInternal(
        translationMode: TranslationMode,
        srcLanguage: String,
        destLanguage: String,
        attempt: Int
    ) {
        val srcLang: String
        val destLang: String
        val mode = TranslateUtil.getTranslationMode(translationMode)
        if (mode == TranslationMode.MODE_CALL_TRANSLATION) {
            srcLang = destLanguage
            destLang = srcLanguage
        } else {
            srcLang = srcLanguage
            destLang = destLanguage
        }
        aiTranslation.updateLanguage(srcLang, listOf(destLang))
        JL_Log.d(
            tag, "enterMode",
            "srcLanguage : $srcLang, destLanguage : $destLang, attempt : $attempt\n$translationMode"
        )

        // 进入失败与进入后的运行期失败共用同一个 onError，用 entered 区分：
        // 前者可以重试，后者只提示，不能把用户从正在翻译的界面赶走。
        var entered = false
        translation.enterMode(translationMode, object : TranslationCallback {
            override fun onModeChange(device: BluetoothDevice, mode: TranslationMode) {
                JL_Log.d(tag, "onModeChange by SDK", "device : ${printfDeviceMsg(device)}, $mode")
                if (closingPage || resumeTranslationAfterAIChat) {
                    JL_Log.w(tag, "onModeChange by SDK", "page is leaving or ai chat is running, ignore.")
                    return
                }
                if (mode.mode == translationMode.mode) {
                    entered = true
                    translationSessionActive = true
                    exitingByUser = false
                    _opResultMLD.postValue(
                        OpResult(
                            OP_ENTER_TRANSLATION_MODE, ErrorCode.ERR_NONE, null, mode
                        )
                    )
                }
                handleModeChange(mode)
            }

            override fun onReceiveAudioData(device: BluetoothDevice, audioData: AudioData) {
//                JL_Log.v(tag, "onReceiveAudioData by SDK", "device : ${printfDeviceMsg(device)}, $audioData")
            }

            override fun onError(device: BluetoothDevice, code: Int, message: String) {
                JL_Log.w(
                    tag, "onError by SDK",
                    "device : ${printfDeviceMsg(device)}, code : ${CommonUtil.formatInt(code)}, " +
                            "$message, entered : $entered"
                )
                if (closingPage || resumeTranslationAfterAIChat) return
                // 进模式失败：AI 刚退出时设备可能还没切完模式，延迟重试一次。
                // onError 拿不到设备原始 result(5)，按可重试的通信/忙码判断，不解析报文。
                if (!entered && attempt == 0 && isTransientEnterFailure(code)) {
                    JL_Log.w(
                        tag, "onError by SDK",
                        "retry enter translation after ${ENTER_RETRY_DELAY_MS}ms."
                    )
                    handler.postDelayed({
                        if (!closingPage && !resumeTranslationAfterAIChat) {
                            enterModeInternal(
                                translationMode, srcLanguage, destLanguage, attempt + 1
                            )
                        }
                    }, ENTER_RETRY_DELAY_MS)
                    return
                }
                // 运行期失败(云端连接断/弱网/服务端报错)沿用 OP_AI_TRANSLATION；
                // 进模式失败用 OP_ENTER_TRANSLATION_MODE，两者的用户提示白名单不同
                val op = if (entered) OP_AI_TRANSLATION else OP_ENTER_TRANSLATION_MODE
                _opResultMLD.postValue(OpResult(op, code, message))
            }
        })
    }

    /**
     * 是否为「可重试的进入失败」
     *
     * 设备忙(result=5)、命令冲突、超时都属于「稍等一下再试就可能成功」；SDK 的
     * `TranslationCallback.onError` 已经把 result 压成通信错误码，拿不到原始 result，按码判即可。
     */
    private fun isTransientEnterFailure(code: Int): Boolean =
        code == ErrorCode.SUB_ERR_RESPONSE_BAD_RESULT ||
                code == ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS ||
                code == ErrorCode.SUB_ERR_OPERATION_TIMEOUT

    /**
     * 设备拉起了 AI 对话
     *
     * 翻译优先级更高：若翻译正在运行，立即请求 AI 会话退出，页面保持不关；
     * 等设备回 IDLE 后按最近一次的模式重新进入翻译。
     */
    private fun onAIChatSessionStarted() {
        if (closingPage || resumeTranslationAfterAIChat) return
        // 翻译没在跑（页面刚打开/用户已停止）：让 AI 对话正常进行，之后进翻译由 enterMode 的门禁处理
        if (!isTranslating() && !translationSessionActive) {
            JL_Log.d(tag, "onAIChatSessionStarted", "translation is idle, let ai chat run.")
            return
        }
        requestAIExitAndResume()
    }

    /**
     * 让 AI 对话退位并恢复翻译
     *
     * 误触 AI 键不能把正在进行的翻译打断：先发 EXIT，等 AI 会话真正结束（设备回 STATE_IDLE），
     * 再按原模式重新进入翻译。页面始终留在前台。
     */
    private fun requestAIExitAndResume() {
        if (closingPage || resumeTranslationAfterAIChat) return
        resumeTranslationAfterAIChat = true
        JL_Log.w(
            tag, "requestAIExitAndResume",
            "translation has higher priority, exit ai chat then resume."
        )
        AIFeatureCoordinator.requestExitAIChat()
        viewModelScope.launch {
            val idle = AIFeatureCoordinator.awaitAIChatIdle()
            if (!resumeTranslationAfterAIChat) return@launch
            resumeTranslationAfterAIChat = false
            if (closingPage) return@launch
            val mode = lastEnterMode
            if (!idle || mode == null) {
                JL_Log.w(
                    tag, "requestAIExitAndResume",
                    "can not resume translation. idle=$idle, mode=$mode"
                )
                return@launch
            }
            // 设备可能只是被 AI 抢占了一下、翻译模式本身没被切走：此时再 enterMode 会被 SDK
            // 当成重复进入拒掉（OPERATION_IN_PROGRESS），翻译其实还在，直接保持即可。
            val current = getTranslationMode()
            if (current != null && current.mode == mode.mode) {
                JL_Log.i(
                    tag, "requestAIExitAndResume",
                    "translation mode is still active, skip re-enter. mode=$mode"
                )
                return@launch
            }
            JL_Log.i(
                tag, "requestAIExitAndResume",
                "ai chat released, resume translation. mode=$mode"
            )
            enterModeInternal(mode, lastSrcLanguage, lastDestLanguage, attempt = 0)
        }
    }

    /**
     * 翻译模式回 IDLE 的确认：区分「用户/设备主动退出翻译」和「AI 对话抢占」
     *
     * 设备按键拉起 AI 时，翻译模式通知(0x34)可能先于 AI 会话开始(0x32)到达。这里等一个确认
     * 窗口再决定要不要把 IDLE 抛给界面 —— 抛了 BasicTranslationFragment 就会 finish()，
     * 误触 AI 键就真的把正在进行的翻译打断了。
     */
    private fun confirmAIChatPreempt(mode: TranslationMode) {
        viewModelScope.launch {
            delay(AI_PREEMPT_CONFIRM_DELAY_MS)
            if (closingPage) return@launch
            // 确认窗口内翻译可能已经被恢复（AI 退出得很快），此时不能再把 IDLE 抛给界面，
            // 否则 BasicTranslationFragment 会把刚恢复的翻译页 finish 掉。
            val current = getTranslationMode()
            if (current != null && lastEnterMode != null && current.mode == lastEnterMode?.mode) {
                translationSessionActive = true
                JL_Log.i(tag, "confirmAIChatPreempt", "translation already resumed, skip idle notify.")
                return@launch
            }
            if (resumeTranslationAfterAIChat || AIFeatureCoordinator.isAIChatSessionActive()) {
                JL_Log.w(tag, "confirmAIChatPreempt", "translation mode idle by ai chat, keep page.")
                translationSessionActive = true
                requestAIExitAndResume()
                return@launch
            }
            translationSessionActive = false
            _modeChangeMLD.postValue(mode)
        }
    }

    /** 等 AI 会话结束超时：提示后关闭页面，避免页面停在“永远进不去翻译”的状态 */
    private fun closePageAfterAiTimeout() {
        if (closingPage) return
        closingPage = true
        _finishPageMLD.postValue(++finishPageEventId)
    }

    private fun syncDeviceState() {
        // 实时翻译(同声传译/通话等)默认走同声传译V2 (AST);
        // 面对面翻译会按模式在 AITranslationImpl 内部切到机器翻译音频流(SpeechTranslate)。
        aiTranslation.setUseAstEngine(true)
        aiTranslation.setUseA2DP(translation.isUseA2DPPlay)
        // 同步当前翻译模式
        translation.requestTranslationMode(RcspOpResult<TranslationMode>(OP_SYNC_TRANSLATION_MODE))
        // 同步电话状态
        syncPhoneState()
    }

    private fun syncPhoneState() {
        JL_Log.d(tag, "syncPhoneState", "start")
        rcspController.getDevSysInfo(
            device,
            AttrAndFunCode.SYS_INFO_FUNCTION_PUBLIC.toInt(),
            1 shl AttrAndFunCode.SYS_INFO_ATTR_PHONE_STATUS.toInt(),
            null
        )
    }

    private fun handleModeChange(mode: TranslationMode) {
        // 切换模式时清空上一模式待播的 TTS, 避免旧语音继续播到新界面
        TtsManager.getInstance().clearPendingTasks()
        if (mode.mode != TranslationMode.MODE_IDLE) {
            // 新一轮翻译会话开始，允许下一次收尾
            sessionFinishing = false
            translationSessionActive = true
            exitingByUser = false
            // 进入翻译模式
            val currentTime = TranslateUtil.currentTime()
            val translationMode = TranslateUtil.getTranslationMode(mode)
            val session = TranslationSession(
                mac = getMac(device),
                translationMode = translationMode,
                startTime = currentTime,
                title = TranslateUtil.formatSessionTime(currentTime),
                endTime = 0
            )
            JL_Log.d(tag, "handleModeChange", "try to insert session. $session")
            // 保存翻译会议信息
            repository.addTranslationSession(session) { id ->
                sessionId = id
                aiTranslation.setSessionId(id)
                handler.removeMessages(MSG_COUNT_WORK_TIME)
                handler.sendMessage(handler.obtainMessage(MSG_COUNT_WORK_TIME, 0, 0))
                JL_Log.d(tag, "handleModeChange", "insert session success. id = $id")
            }
            if (mode.mode == TranslationMode.MODE_FACE_TO_FACE_TRANSLATION) {
                JL_Log.d(tag, "handleModeChange", "init record operation.")
                if (recordOp == null) {
                    RecordOpImpl(rcspController.rcspOp).also {
                        it.addOnRecordStateCallback(recordStateCallback)
                        recordOp = it
                    }
                }
            }
        } else {
            // 退出翻译模式
            finishTranslationSession()
            // 只有「本来在翻译、突然回 IDLE」才需要确认是不是 AI 抢占；
            // 页面初始同步到的 IDLE 直接放行，否则每次进翻译页都要平白等一个确认窗口。
            if (!exitingByUser && translationSessionActive) {
                confirmAIChatPreempt(mode)
                return
            }
            translationSessionActive = false
            exitingByUser = false
        }
        if (resumeTranslationAfterAIChat && mode.mode == TranslationMode.MODE_IDLE) {
            // AI 对话抢占过设备、本页要等它让位后恢复翻译：此时不能把 IDLE 抛给界面 ——
            // BasicTranslationFragment.modeObserver 收到 IDLE 会直接 finish()，翻译就被误触打断了。
            JL_Log.d(tag, "handleModeChange", "ai chat preempted, keep page and skip mode notify.")
            return
        }
        _modeChangeMLD.postValue(mode)
    }

    /**
     * 翻译会话收尾（停录音回调 + 写库）
     *
     * 三条路径共用：设备模式回 IDLE、AI 对话抢占、页面销毁。幂等，避免重复删除/更新同一条会话。
     */
    private fun finishTranslationSession() {
        if (sessionFinishing) return
        sessionFinishing = true
        recordOp?.let {
            it.removeOnRecordStateCallback(recordStateCallback)
            it.destroy()
        }
        recordOp = null
        if (sessionId == INIT_SESSION_ID) return
        repository.queryTranslationRecords(sessionId, 0) { translationRecords ->
            val cacheMode = TranslateUtil.getTranslationMode(_modeChangeMLD.value)
            if (translationRecords.isEmpty()
                || (translationRecords.size == 1 && cacheMode == TranslationMode.MODE_CALL_TRANSLATION)
            ) {
                // 翻译记录为空，无效的翻译会话，删除数据库记录
                repository.removeTranslationSession(sessionId) {
                    JL_Log.d(
                        tag, "finishTranslationSession",
                        "remove session success. id = $sessionId"
                    )
                    sessionId = INIT_SESSION_ID
                    if (!resumeTranslationAfterAIChat && !closingPage) {
                        val code = ErrorCode.SUB_ERR_OP_FAILED
                        _saveSessionRecordMLD.postValue(
                            OpResult(
                                op = OP_SAVE_TRANSLATION_RECORD,
                                code = code,
                                message = ErrorCode.code2Msg(code)
                            )
                        )
                    }
                }
            } else {
                // 有效翻译记录，更新结束时间
                repository.updateSessionEndTime(
                    sessionId,
                    TranslateUtil.currentTime()
                ) {
                    JL_Log.d(
                        tag, "finishTranslationSession",
                        "update session success. id = $sessionId"
                    )
                    if (!resumeTranslationAfterAIChat && !closingPage) {
                        _saveSessionRecordMLD.postValue(
                            OpResult(
                                op = OP_SAVE_TRANSLATION_RECORD,
                                code = ErrorCode.ERR_NONE,
                                data = sessionId
                            )
                        )
                    }
                }
            }
            // 会话结束，统一清理未被任何记录引用的临时音频文件(合并后残留)
            repository.removeUnusedTranslationFiles(getMac(device)) { deleted ->
                if (deleted > 0) {
                    JL_Log.d(
                        tag, "finishTranslationSession",
                        "remove unused translation files. deleted = $deleted"
                    )
                }
            }
        }
    }

    private fun handleWorkTime(time: Int) {
        _workTimeMLD.value = time
        if (isTranslating() && !isPaused()) {
            handler.sendMessageDelayed(
                handler.obtainMessage(MSG_COUNT_WORK_TIME, time + 1, 0), 1000L
            )
        }
    }

    @Suppress("UNCHECKED_CAST")
    class Factory(private val device: BluetoothDevice) : ViewModelProvider.Factory {

        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return TranslateViewModel(device) as T
        }
    }
}
