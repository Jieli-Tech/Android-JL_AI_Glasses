package com.jieli.ai.glasses.tool.chat

import android.bluetooth.BluetoothDevice
import android.os.Handler
import android.os.Looper
import com.jieli.ai.glasses.BuildConfig
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.constant.Constants as GlassesConstant
import com.jieli.ai.glasses.data.local.repository.ChatRepository
import com.jieli.ai.glasses.data.model.chat.ChatRecord
import com.jieli.ai.glasses.data.model.chat.ChatSession
import com.jieli.ai.glasses.tool.ai.AIFeatureCoordinator
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIConfig
import com.jieli.ai.glasses.tool.ai.doubao.basic.AIAuthGate
import com.jieli.ai.glasses.tool.ai.doubao.basic.AiKeys
import com.jieli.ai.glasses.tool.ai.doubao.chat.ChatClient
import com.jieli.ai.glasses.tool.ai.doubao.chat.ChatClientConfig
import com.jieli.ai.glasses.tool.ai.doubao.chat.ChatHistorySeed
import com.jieli.ai.glasses.tool.ai.doubao.chat.ChatPrompts
import com.jieli.ai.glasses.tool.ai.doubao.chat.OnChatClientCallback
import com.jieli.ai.glasses.tool.ai.doubao.chat.fc.ChatToolBridge
import com.jieli.ai.glasses.tool.ai.doubao.chat.fc.DefaultToolHandler
import com.jieli.ai.glasses.tool.ai.doubao.chat.fc.DefaultTools
import com.jieli.ai.glasses.tool.ai.doubao.chat.fc.Tool
import com.jieli.ai.glasses.tool.ai.doubao.chat.image.model.request.ImageInput
import com.jieli.ai.glasses.tool.ai.doubao.chat.llm.model.response.ChatLlmResult
import com.jieli.ai.glasses.tool.translate.codec.AudioCodec
import com.jieli.ai.glasses.tool.translate.codec.OpusCodec
import com.jieli.ai.glasses.ui.base.BaseActivity
import com.jieli.ai.glasses.util.DeviceUtil
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.ai.glasses.util.NetworkUtil
import com.jieli.ai.glasses.util.ToastUtil
import com.jieli.bluetooth.bean.ai.AIChatConfig
import com.jieli.bluetooth.bean.ai.AIChatState
import com.jieli.bluetooth.bean.ai.AITtsData
import com.jieli.bluetooth.bean.ai.AnswerResult
import com.jieli.bluetooth.bean.ai.AsrResult
import com.jieli.bluetooth.bean.av.ResourceMessage
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.bean.command.ai.AIOperationCmd
import com.jieli.bluetooth.bean.configuration.BaseDeviceCfg
import com.jieli.bluetooth.bean.data.big_data.AICloudData
import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.impl.rcsp.RCSPController
import com.jieli.bluetooth.impl.rcsp.ai.chat.AIChatImpl
import com.jieli.bluetooth.interfaces.rcsp.ai.chat.AIChatCallback
import com.jieli.bluetooth.interfaces.rcsp.ai.chat.IAIChatApi
import com.jieli.bluetooth.interfaces.rcsp.ai.chat.OnAIChatCallback
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.JL_Log
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * AIChatManager
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/9/9 17:23
 * note: 设备与APP的AI对话功能实现
 *
 * 作为 [IAIChatApi] 注入 [AIChatImpl]（SDK 0x32 AI对话高层模块）：
 * SDK 内置驱动收到设备触发（进入AI对话模式 → WAITING/RECORDING 开麦上行）后，
 * 通过 [startChat]/[writeAudio]/[finishAudio]/[stopChat] 驱动本类，本类再驱动云端
 * [ChatClient]（ASR → LLM → TTS），并把识别文本/应答文本/TTS 语音经 [AIChatCallback]
 * 回给 SDK 下发设备，实现「收到设备的触发，就执行 ChatClient 的功能」。
 *
 * 会话路由约定（按协议文档《3.6.4 AI对话操作 / 4.6 AI对话功能流程》）：
 * - 每进入一次 AI对话模式建一个 [ChatClient]（保存多轮上下文），一次模式可多轮问答
 *   （[AIChatCallback.onFinish] keepConversation=true，设备超时/主动退出才结束模式）。
 * - 每轮设备 WAITING/RECORDING 通知到来时 [ChatClient.start] 新开一轮拾音；
 *   上一轮自然结束（onStop ERR_NONE）后若设备已就绪则补开下一轮。
 * - 设备麦克风为 OPUS(16k)，先用 [OpusCodec] 解码成 PCM 再喂 [ChatClient.writeAudio]；
 *   设备端VAD结束 → SDK [finishAudio] → [ChatClient.finishAudio] 作为本句 ASR 端点。
 * - 应答 TTS 按设备配置路由：
 *   isNeedAnswerTTS=true && isNeedSendAnswerTTS=true  → 边合成边编码 OPUS（每句一个
 *   [TtsEncodeSession]，攒片即发）经 [AIChatCallback.onTtsData] 下发设备播放（走大数据传输）；
 *   isNeedAnswerTTS=true && isNeedSendAnswerTTS=false → 本端(APP)合成并播放(A2DP)，
 *   ChatClient.playTts=true，不下发。
 * - 识别文本/应答文本是否下发由设备回复的 [AIChatConfig] 位决定。
 *
 * 注意：本类依赖 [AIChatImpl] 单例，一个已连接设备同一时刻只应存在一个实例；
 * 设备连接(或需要启用 AI 对话)时创建，断开/退出时调用 [destroy]。
 *
 * 另实现 [ChatToolBridge]：FC 工具拿不到的两类信息由本类提供 —— 设备图片（见 [captureImage]，
 * 设备拍完经 0x2C 上报，落盘后交接给等图的工具线程）与设备会话号（见 [getSessionID]，录像等命令要用）。
 */
class AIChatManager private constructor(val device: BluetoothDevice) : IAIChatApi,
    ChatToolBridge {

    companion object {
        private const val TAG = "AIChatManager"

        /**
         * 未创建会话记录主键时的占位值
         */
        private const val INVALID_DB_SESSION_ID = -1

        /**
         * 是否把送 ASR 的上行音频落盘（排查「漏字 / 识别不到文本」用）
         *
         * **跟随 [BuildConfig.DEBUG]，即 Release 包不落盘。** 实测问题只在真机 + 实际固件上复现，
         * 而现场刷的多半是 Release 包 —— 那时这里是 false，「以为开了其实没开」。需要 Release 也落盘
         * 就把本行临时改成恒 `true`（历史上就是这么开的），排查完改回来。
         *
         * 落盘位置：`Android/data/com.jieli.ai.glasses/files/asr_dump/`
         * 每轮一对同名文件：
         * - `asr_s<会话ID>_r<轮次ID>_<时间戳>.wav` —— 与上送 ASR 的字节完全一致（设备解码后的原始 PCM，上行不做增益）；
         * - `....ops` —— 设备推送过来的原始 OPUS（解码之前的字节），与 wav 逐帧可比；
         * - `....wav.log` —— 本轮时间线：配置、VAD 开口/句尾、端点原因与电平、ASR 最终文本。
         *
         * 会跨轮累积，故每轮开始时按「最多 200 轮 / 最多 3 天」淘汰旧文件
         * （[AsrAudioDumper] 的 `maxKeptRounds` / `maxKeptDays`，要留更久就调这两个值）。
         *
         * **仅用于排查**：内容含用户真实语音，保留策略只是兜底。
         */
        private val DUMP_ASR_AUDIO = BuildConfig.DEBUG

        /**
         * 是否启用「服务端逐句时间轴」端点通道
         *
         * 见 [ChatClientConfig.asrServerEndpoint]。打开后 ASR 切到双向流式端点 (`sauc/bigmodel`),
         * 服务端才会在录音**过程中**返回 `result.utterances[]`；默认端点 (`bigmodel_nostream`，
         * 流式输入/非流式输出) 实测 5010 条响应里只有收尾那两百多条带 utterances，拿不到实时信号。
         *
         * **恒定 true，不跟 [BuildConfig.DEBUG]**：这是「本地 VAD + 服务端 VAD 双保证」里的第二道。
         * 本地那条更快（实测比服务端早约 1.7s 收尾），但在噪声环境下不一定触发（实测 SNR ≈10dB 时
         * 释放帧 `ratio` 只剩 3% 余量）；跟随 DEBUG 会让 Release 包丢掉这道保险，那时本地一失手
         * 就回落到 `maxListenMillis` 的 20s。
         *
         * ⚠️ 已知代价：切到 `bigmodel` 后中途会出增量文本（`onAsrText(text, false)` 不再是空串），
         * 计费口径也与 `_nostream` 不同；且端点延迟 = `asrUtteranceSilenceMillis ÷ 服务端吞吐`
         * （实测服务端只有 0.5~0.6× 实时，即服务端的 1200ms 静音要花约 2.2s 墙上时钟）。
         */
        private val ASR_SERVER_ENDPOINT = true

        /**
         * AI 对话的语言（ISO 639-1）
         *
         * 目前只做中文：[ChatPrompts.SYSTEM_PROMPT] 与 TTS 音色表都按中文口径，识别/应答结果统一按 "zh"
         * 上报（协议下发不带语言字段，SDK 侧只记日志）。
         */
        private const val CHAT_LANGUAGE = "zh"

        /**
         * 图片路径一轮的超时预算（毫秒）—— 经 `onServiceProcessingStatusChange(START, timeout)` 交给 SDK
         *
         * 图片是蓝牙传过来的，慢起来几十秒：等图 40s（[DefaultToolHandler] 的 `PHOTO_CAPTURE_TIMEOUT_MS`）
         * + 识图 15s 都在这一轮里，语音轮默认的 30s 会在图片还没传完时就把整轮掐掉
         * （设备侧表现为 `ExitAIChatMode(REASON_TIMEOUT)`）。
         *
         * 两条图片路径都要声明：FC 工具 `take_photo`（[captureImage]，下发拍照命令前）与设备自主拍照
         * （[startImageRoundOnMain]）。SDK 在本轮结束时自动回到默认值，这里不必复原。
         */
        private const val IMAGE_PATH_STALL_TIMEOUT_MS = 60_000

        /**
         * 认可的图片扩展名（决定 [ImageInput] 的 MIME；不在表内一律按 jpg 处理）
         */
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "bmp", "heic", "heif")

        /**
         * 单例对象
         */
        @Volatile
        private var instance: AIChatManager? = null

        /**
         * 是否已经初始化
         */
        fun isInit(): Boolean = instance != null

        /**
         * 只读获取单例对象（未创建时返回 null）
         *
         * 与 [getInstance] 的区别：不会创建实例，供 AI 功能互斥等跨功能查询使用。
         */
        fun peekInstance(): AIChatManager? = instance

        /**
         * 获取单例对象
         */
        fun getInstance(device: BluetoothDevice): AIChatManager {
            return instance ?: synchronized(AIChatManager::class) {
                instance ?: AIChatManager(device).also { instance = it }
            }
        }
    }

    /**
     * SDK AI对话高层模块（0x32）；本类即注入的云端 [IAIChatApi]
     */
    private val aiChatImpl =
        AIChatImpl.getInstance(RCSPController.getInstance().rcspOp, this, device)

    /**
     * 主线程 Handler（统一 ChatClient 轮次启动/结束与设备状态串行）
     */
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * 会话/资源状态锁（startChat 在驱动 api 线程、onChatSessionEnd 在主线程，互斥保护）
     */
    private val stateLock = Any()

    /**
     * 已销毁
     */
    @Volatile
    private var released = false

    /**
     * 正在收尾（stopChat/会话结束期间丢弃 ChatClient 迟到回调）
     */
    @Volatile
    private var stopping = false

    /**
     * 当前会话配置（已接受的设备配置）
     */
    @Volatile
    private var sessionConfig: AIChatConfig? = null

    /**
     * SDK 注入的云端结果回调（驱动）
     */
    @Volatile
    private var cloudCallback: AIChatCallback? = null

    /**
     * 最近一次设备 AI 对话状态（用于上一轮结束后补开新一轮）
     */
    @Volatile
    private var lastChatState: AIChatState? = null

    /**
     * 设备是否欠着一次「图片已就绪的 WAITING」——设备拍照/上传图片期间的 WAITING 不代表可以拾音。
     *
     * 两条图片路径的设备时序完全一样（设备拍完照 → CAPTURING → WAITING → 0x2C 上报资源 → SDK 读图 →
     * [executeImageUnderstanding]），只是谁接这张图不同：设备自主拍照开图片理解轮
     * （[startImageRoundOnMain]），FC 工具 `take_photo` 由 [captureImage] 的等待线程接手。
     * 后者本轮已开着（[roundConcluded] 为 false），那个 WAITING 本来就被轮次门禁挡住；前者没有在途轮次，
     * 照常补开就会占掉 [roundConcluded]，让随后到达的图片资源在轮次门禁处被拒（图片白拍）——
     * 所以两种路径统一在这里挡。
     *
     * 只依据 App 能看到的设备状态判断（SDK 侧同名的 imagePath 只用于挡开麦，不透传给上层 ——
     * 自定义对话流程的 [OnAIChatCallback] 实现仍要收到全部设备状态）。
     *
     * 生命周期：CAPTURING/UPLOADING 置位；被 [maybeStartNextRound] 吃掉一次 WAITING 后清位；
     * 图片被处置（[startImageRoundOnMain] 开图片轮、或被那里的轮次门禁拒掉）、FC 拍照等待结束
     * （[captureImage]）、会话拆除（[releaseCloudResources]）也清位 —— 拍照失败/超时不来图时
     * 不能把标记留着，否则下一次真正的 WAITING 会被白白吞掉、会话干等到设备侧超时。
     *
     * 清位刻意**不**放在 [executeImageUnderstanding]：资源通知可能早于 WAITING 到达（设备不管 App
     * 读没读完图），读图与主线程排队这段窗口里到的 WAITING 必须仍被吃掉 —— 那一刻 [roundConcluded]
     * 还是 true，放行就会抢开一轮语音轮，把随后的图片轮挤出局（见 [startImageRoundOnMain]）。
     *
     * 线程：置位在设备状态回调（主线程），清位分散在工具线程与主线程，故用 volatile。
     */
    @Volatile
    private var deviceOnImagePath = false

    /**
     * 上一轮是否已收尾（[ChatClient] 的 onStop 已回调到 [handleClientRoundEnd]）。
     *
     * 未收尾时禁止开新一轮：设备在云端应答下发完后就报 WAITING，若此时抢跑
     * [ChatClient.start]，会把上一轮**尚未 emit 的 onStop** 覆盖掉（start 内部重置
     * workState），导致 keepConversation=false 丢不到 SDK，App 不会主动退出 AI 对话模式，
     * 只能等设备 timeout 兜底退出。
     *
     * 线程：读写均在主线程（ChatClient 回调经 postToMain），仅 startChat/endSession 会在
     * 驱动线程重置，故用 volatile 保证可见性。
     */
    @Volatile
    private var roundConcluded = true

    /**
     * 本会话是否已进入收尾（本轮 [AIChatCallback.onFinish] 已告知 SDK keepConversation=false）
     *
     * 为什么需要：SDK 的 `AIChatTurnDriver.handleFinish(keep=false)` 会把 phase 重置回 READY
     * **并**置 `exitAfterDrain=true`，真正拦住开麦的是 `startListening()` 内的 `exitAfterDrain`
     * 判断（SDK 侧行为正确）。但设备播完 TTS 后报 STATE_WAITING 的那个通知是**同一个事件**同时
     * 唤醒两侧的：
     * - SDK 侧 `handleChatState` → `startListening()` → 被 exitAfterDrain 拦下 → `tryExitAfterDrain()` 退出；
     * - App 侧 [aiChatEventCallback] → [maybeStartNextRound] → [startClientRound] 抢先开了一轮云端会话。
     *
     * 实测后果：产生只活 43ms 的「幽灵轮」—— 白建一次 ChatClient、白连一次 ASR，
     * 随后被 stopChat 的 release 掐断（日志里表现为只有 `AsrAudioDumper [start]` 而没有
     * `[finish] saved`）。所以 App 侧必须自己知道「本会话已在收尾」，不能再补开。
     */
    @Volatile
    private var sessionExiting = false

    /**
     * 本会话最后一次云端失败的错误码（[ErrorCode.ERR_NONE] = 没失败过）
     *
     * [onChatSessionEnd] 只拿得到协议原因码，而 `AIChatReason.sdkError2Reason` 把绝大多数 App 侧
     * 错误（含网络类 [ErrorCode.SUB_ERR_IO_EXCEPTION]）都归到 `REASON_CLOUD_SERVICE_ERROR`——
     * 光看原因码分不出「网络断了」还是「云端出错」，也就给不出对得上的提示。所以在
     * [handleClientRoundEnd] 拿到错误码时就记一笔，会话结束时据此决定提示文案。
     *
     * 线程：写在主线程（ChatClient 回调经 postToMain），读在设备状态回调，故用 volatile。
     */
    @Volatile
    private var lastCloudErrorCode = ErrorCode.ERR_NONE

    /**
     * 本会话最后一次云端失败的描述（与 [lastCloudErrorCode] 同生命周期，仅用于日志）
     */
    @Volatile
    private var lastCloudErrorMessage: String? = null

    /**
     * 云端对话编排器（每会话一个，多轮复用）
     */
    private var aiChatClient: ChatClient? = null

    /**
     * 设备麦克风 OPUS 解码器（每会话一个）
     */
    private var decoder: OpusCodec? = null

    /**
     * 当前句的 TTS 流式编码会话（每句一个）。
     *
     * **只在 [encodeExecutor] 的任务体内部读写** —— 回调体（主线程）只负责把操作投递进去，
     * 不要在回调体里直接访问，否则会与编码线程并发操作同一个编码器。
     */
    @Volatile
    private var ttsEncodeSession: TtsEncodeSession? = null

    /**
     * 会话记录主键 ([ChatSession.id], 落库用)
     */
    @Volatile
    private var dbSessionId: Int = INVALID_DB_SESSION_ID

    /**
     * 本轮图片理解落盘的图片路径 (设备上传的图片)
     *
     * 与 [ChatClient] 落库的 assistant 记录里那份 imagePath 是两回事: 记录里存的是"已被引用"的图片,
     * 这里跟踪的是"本轮还没被任何记录引用"的图片 —— 本轮失败(云端报错/理解失败)时记录不会写
     * imagePath, 文件就成了孤儿, 由 [discardPendingImage] 及时删掉, 避免残留占空间。
     */
    @Volatile
    private var pendingImagePath: String? = null

    /**
     * 拍照请求锁（见 [captureImage]）
     *
     * 工具线程「放弃等待」与拦截线程「交接图片」必须互斥：少了这把锁，超时那一瞬间两边都会以为
     * 图片归自己处理 —— 结果要么是图被交给一个已经没人等的请求（文件成孤儿），要么工具白等一场。
     */
    private val photoLock = Any()

    /**
     * 在途的拍照请求（FC 工具 `take_photo` 用，同一时刻只允许一个）
     *
     * 工具线程在 [captureImage] 注册后阻塞等图，设备图片到达时由 [deliverPhotoToRequest] 交接并唤醒。
     */
    private val pendingPhotoRequest = AtomicReference<PendingPhotoRequest?>(null)

    /**
     * TTS 编码串行线程（保证多句下发顺序）
     */
    private val encodeExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    /**
     * 是否已向设备同步「云端处理中（START）」而尚未同步结束（END）
     *
     * 设备语义：收到 START → 进入 PROCESSING 并**取消**等待看门狗；收到 END → 切回 WAITING 并重新启动看门狗。
     * 所以两者必须严格成对（见 [notifyCloudProcessingStart] / [notifyCloudProcessingEnd]），
     * 用本标志保证不漏发 END（漏了设备会一直停在 PROCESSING）、也不重复发 START/END。
     *
     * volatile: 读写可能跨线程（语音轮的主线程回调 / 会话拆除时的 SDK 驱动 api 线程）。
     */
    @Volatile
    private var cloudProcessingNotified = false

    /* ---------------------------------------- *
     * 设备事件回调（SDK → 本类）
     * ---------------------------------------- */

    /**
     * 设备AI对话事件回调
     *
     * 由 SDK `CbBasicHelper.postCbEvent` 统一切主线程分发，故这里可直接驱动 [ChatClient] 轮次。
     *
     * 关键点：**设备侧只负责开麦上行，云端这一轮的 [ChatClient.start] 要由本类来开**，
     * 而设备是否可对话只有状态通知知道 —— 所以在 [onChatStateChange] 里记录状态并补开轮次：
     * - WAITING/RECORDING: 设备就绪/已在拾音 → 开新一轮（上一轮已结束才有意义）
     * - 其余状态（IDLE/PROCESSING/PLAYING/CAPTURING）: 仅记录，用于上一轮结束后的补开判定
     *
     * 图片理解路径（设备拍照/上传图片）上的 WAITING 由本类自己挡下（见 [deviceOnImagePath]）：
     * 那个 WAITING 只是"图片已就绪"，抢开一轮会占掉 [roundConcluded]，随后 [executeImageUnderstanding]
     * 的图片轮反被门禁拒掉（图片白拍）。
     *
     * 其余事件（音频走 [writeAudio]、资源/录音停止由 SDK 内置流程处理）本类不做干预。
     */
    private val aiChatEventCallback = object : OnAIChatCallback {
        override fun onChatSessionStart(device: BluetoothDevice, config: AIChatConfig) {
            JL_Log.d(TAG, "onChatSessionStart", "config : $config")
            AIFeatureCoordinator.onAIChatSessionStarted(device, config.sessionID)
        }

        override fun onChatStateChange(device: BluetoothDevice, state: AIChatState) {
            if (!BluetoothUtil.deviceEquals(device, this@AIChatManager.device)) return
            // 记录最近状态：startChat 被回调时可能已错过本会话的 WAITING（通知先于 startChat 到达）
            lastChatState = state
            // 设备拍照/上传图片：其后的 WAITING 是"图片已就绪"而非"可以拾音"（见 [deviceOnImagePath]）
            if (state.state == AIChatState.STATE_CAPTURING || state.state == AIChatState.STATE_UPLOADING) {
                deviceOnImagePath = true
            }
            // 设备就绪/正在拾音 → 补开新一轮（内部按 sessionID 拦截旧会话状态）
            maybeStartNextRound()
        }

        override fun onReceiveAudioData(device: BluetoothDevice, audioData: AudioData) {
            // 音频由驱动经 IAIChatApi.writeAudio 上行，不在此处理
        }

        override fun onResourceChange(device: BluetoothDevice, resource: ResourceMessage) {
        }

        override fun onRecordStop(device: BluetoothDevice, reason: Int) {
        }

        override fun onChatSessionEnd(device: BluetoothDevice, reason: Int) {
            JL_Log.i(TAG, "onChatSessionEnd", "reason : ${AIOperationCmd.printReason(reason)}")
            notifySessionErrorTips(reason)
            // 会话收尾统一由 SDK 的 stopChat 驱动：
            // AIChatImpl.handleSessionEnd → AIChatTurnDriver.handleStop → IAIChatApi.stopChat，
            // 任意会话结束路径(STATE_IDLE/断开/退出失败兜底/空闲超时/设备主动退出)都会走到，
            // 这里不再重复 endSession（stopChat 里已做幂等收尾）。
            AIFeatureCoordinator.onAIChatSessionEnded(device, reason)
        }

        override fun onError(device: BluetoothDevice, error: BaseError) {
            JL_Log.w(TAG, "onError", "error : $error")
            // 记下失败原因供会话结束时提示用: 驱动级的失败(如 syncActionState 出错)会直接中止整轮并退出
            // 对话模式, 这条路 ChatClient 是被 release 而不是 stop —— [onClientStop] 不会来, 只靠那里赋值
            // 的话 [notifySessionErrorTips] 读到 ERR_NONE 直接返回, 用户全程看不到任何反馈
            // (SDK 侧 AIChatImpl.handleChatFlowError 在发退出命令前先上报, 早于 onChatSessionEnd)。
            // 是否真的提示由会话结束原因码把关, 见 notifySessionErrorTips。
            if (error.subCode != ErrorCode.ERR_NONE) {
                lastCloudErrorCode = error.subCode
                lastCloudErrorMessage = error.message
            }
        }
    }

    init {
        JL_Log.d(
            TAG,
            "init",
            "device : ${
                BluetoothUtil.printBtDeviceInfo(
                    GlassesApplication.application,
                    device
                )
            }, clazz : $this"
        )
        aiChatImpl.addAIChatCallback(aiChatEventCallback)
    }

    /* ---------------------------------------- *
     * 对外能力（IAIChatApi 实现 / 会话生命周期）
     * ---------------------------------------- */

    fun isSupportAIChat(): Boolean = aiChatImpl.isSupportAiChat

    /**
     * 当前云端是否正在工作（一轮进行中）
     */
    override fun isWorking(): Boolean = aiChatClient?.isWorking() ?: false

    /**
     * 是否存在活跃的 AI 对话会话（会话级，不是单轮）
     *
     * SDK 的 `handleSessionStart` 会先于 [startChat] 写入会话配置，所以两边都要看，
     * 否则 ENTER 刚被接受、startChat 还没回调的窗口内会误判为“没有会话”。
     */
    fun isSessionActive(): Boolean =
        !released && (sessionConfig != null || aiChatImpl.sessionConfig != null)

    /**
     * App 主动结束 AI 对话会话
     *
     * 走 SDK 的 0x32 EXIT：ACK 后 SDK 仍会等设备回 `STATE_IDLE`（5s 兜底），最终统一经
     * `handleSessionEnd → stopChat → endSession` 收尾，并回调 [aiChatEventCallback] 的
     * `onChatSessionEnd` —— AI 功能互斥的等待方以那个回调为准，**不是**本命令的 ACK。
     */
    fun requestExitSession(reason: Int = AIOperationCmd.REASON_NORMAL) {
        if (!isSessionActive()) {
            JL_Log.d(TAG, "requestExitSession", "no active session, skip.")
            return
        }
        JL_Log.i(
            TAG,
            "requestExitSession",
            "reason : ${AIOperationCmd.printReason(reason)}, sessionId : ${getSessionID()}"
        )
        aiChatImpl.exitAIChatMode(reason, null)
    }

    override fun getPlatform(): Int = AICloudData.PLATFORM_DOUBAO

    /**
     * 启动AI对话会话（SDK 进入 AI对话模式被设备接受后调用）
     *
     * 创建设备地址对应的云端 [ChatClient]，并按设备接受的配置决定 ASR 文本/应答文本/TTS 路由。
     */
    override fun startChat(
        config: AIChatConfig,
        callback: AIChatCallback
    ) {
        JL_Log.i(TAG, "startChat", "config : $config")
        if (released) {
            callback.onError(ErrorCode.SUB_ERR_OP_FAILED, "AIChatManager is released.")
            return
        }
        val authMissing = synchronized(stateLock) {
            // 清理上一次会话残留（若存在）；lastChatState 保留：可能已记录本会话的 WAITING（通知先于本回调），
            // 由末尾 maybeStartNextRound 读取并补开第一轮（触发时会按 sessionID 匹配，旧会话状态不会误触发）
            releaseCloudResources()
            stopping = false
            // 新会话：本轮尚未开始，允许开第一轮；退出标志一并复位（上一会话若以单轮收尾会留着 true）
            roundConcluded = true
            sessionExiting = false
            // 上一会话的失败原因不能带进新会话（否则新会话正常结束时也会拿旧错误码去提示）
            lastCloudErrorCode = ErrorCode.ERR_NONE
            lastCloudErrorMessage = null
            sessionConfig = config.copy()
            cloudCallback = callback

            val asrKey = AiKeys.speech()
            val arkKey = AiKeys.ark()
            if (asrKey.isEmpty() || arkKey.isEmpty()) {
                JL_Log.e(TAG, "startChat", "AI Key is empty. asr=$asrKey, ark=$arkKey")
                sessionConfig = null
                cloudCallback = null
                callback.onError(
                    ErrorCode.SUB_ERR_AUTH_DEVICE,
                    "AI API Key 未配置，请先完成 AI 鉴权。"
                )
                true
            } else {
                val client = ChatClient(buildChatConfig(config, asrKey, arkKey))
                aiChatClient = client
                decoder = OpusCodec().also {
                    it.startDecodeStream(decoderCallback)
                }
                // 会话记录（落库由 ChatClient 内部完成，会话ID从 config 提取并注入 ChatClient）
                createDbSession(config)
                // 新会话是张白纸（ChatClient 随上一会话销毁）：回灌上一段对话，让用户隔几秒再问时接得上
                loadHistorySeed(client)
                false
            }
        }
        if (authMissing) {
            // AI对话由设备按键触发，界面没有发起入口，因此走全局提示引导用户扫码：
            // 1. startChat 跑在 SDK 的 AIChatTurnDriver api 线程，弹窗必须切回主线程；
            // 2. 必须放在 synchronized 块外，否则主线程的提示链路若回调进本类会与 stateLock 死锁。
            // 会话已被 SDK 收尾(设备退出对话模式)，扫码成功后没有可续接的上下文，用户需重新按键发起。
            mainHandler.post {
                BaseActivity.top()?.ensureAIAuth(AIAuthGate.Purpose.CHAT) {}
            }
            return
        }
        // 若设备已处于 WAITING/RECORDING（通知先于本回调到来），补开第一轮
        mainHandler.post { maybeStartNextRound() }
    }

    /**
     * 上行音频数据（设备麦克风 OPUS → PCM → ChatClient ASR）
     */
    override fun writeAudio(audioData: AudioData) {
        if (released || stopping) return
        val data = audioData.audioData
        if (data.isEmpty()) return
        if (audioData.type == Constants.AUDIO_TYPE_PCM) {
            // 兜底：设备端偶发直接给 PCM 时不再解码
            aiChatClient?.writeAudio(data)
            return
        }
        // 排查用：把设备推送过来的原始 OPUS（解码之前）另存一份，与送 ASR 的 wav 同名、后缀 .ops，
        // 用于判断「设备推送 / BLE 传输 / 解码」哪一环有问题（见 AsrAudioDumper 与 DUMP_ASR_AUDIO）
        aiChatClient?.appendUplinkOpus(data)
        val codec = decoder
        if (codec != null) {
            try {
                codec.writeAudioData(audioData)
            } catch (e: Exception) {
                JL_Log.w(TAG, "writeAudio", "decode error. ${e.message}")
            }
        }
    }

    /**
     * 结束一段语音（设备端VAD结束 → 本句 ASR 端点）
     */
    override fun finishAudio() {
        aiChatClient?.finishAudio()
    }

    /**
     * 执行图片理解（设备拍照 → SDK 读取图片资源 → 交云端多模态理解）
     *
     * SDK 侧(`AIChatImpl`/`AIChatTurnDriver`)已完成门禁与读图：会话期间收到的图片资源都会走到这里
     * （会话号按「资源通知的会话号就是 AI 会话号」判活 —— 与固件约定的口径；不属于当前会话的迟到资源在
     * 读图前就被丢弃，见 `AIChatTurnDriver.handleImageResource`），并且已经挡掉本轮的麦克风（图片路径不开麦）。本类做两件事：
     * 1. **图片落盘** —— 对话记录列表按 `ChatRecord.fcResult.imagePath` 展示该图片，
     *    删除会话/记录时 [ChatRepository] 也按这个路径删文件，所以不能只留在内存里；
     * 2. **开一轮 [ChatClient.startImageUnderstanding]** —— 与语音轮共用轮次门禁与回调桥接
     *    ([newClientCallback] → [handleClientRoundEnd] → SDK 的 `onFinish`)，因此 TTS 下发、落库、
     *    单轮/多轮收尾全部复用现有链路，不引入第二条路径。
     *
     * 线程：由 SDK 驱动的 api 线程调用（非主线程），落盘与 Base64 直接在此完成；
     * 开轮次必须回主线程串行（见 [startImageRoundOnMain]）。
     *
     * @param resourceMsg  ResourceMessage 设备上报的图片资源信息
     * @param resourceData byte[] 图片原始数据
     */
    override fun executeImageUnderstanding(resourceMsg: ResourceMessage, resourceData: ByteArray) {
        if (released || stopping) return
        if (resourceData.isEmpty()) {
            // SDK 侧已挡掉空数据，这里只是防御
            notifyCloudError(ErrorCode.SUB_ERR_MISSING_DATA, "image resource data is empty.")
            return
        }
        if (AiKeys.ark().isEmpty()) {
            // 图片理解只用方舟（不需要 ASR）；与 startChat 一致，走全局扫码引导
            JL_Log.e(TAG, "executeImageUnderstanding", "ARK API Key is empty.")
            mainHandler.post { BaseActivity.top()?.ensureAIAuth(AIAuthGate.Purpose.CHAT) {} }
            notifyCloudError(ErrorCode.SUB_ERR_AUTH_DEVICE, "AI API Key 未配置，请先完成 AI 鉴权。")
            return
        }
        val image = saveDeviceImage(resourceMsg, resourceData)
        if (image == null) {
            notifyCloudError(ErrorCode.SUB_ERR_WRITE_DATA, "save device image failed.")
            return
        }
        JL_Log.i(
            TAG, "executeImageUnderstanding",
            "bytes=${resourceData.size}, path=${image.filePath}, resource : $resourceMsg"
        )
        // FC 工具 take_photo 正在等这张图：直接交接给工具线程（由它识图并作为工具结果回填模型），
        // 不再开图片理解轮 —— 那会与正在跑的 FC 轮抢同一个 ChatClient，被轮次门禁拒绝后图片白拍。
        if (deliverPhotoToRequest(image)) return
        mainHandler.post { startImageRoundOnMain(image) }
    }

    /* ---------------------------------------- *
     * FC 工具桥接（拍照识图 / 设备会话号）
     * ---------------------------------------- */

    /**
     * 当前 AI 对话的设备会话号（FC 工具的音视频命令要用，见 [ChatToolBridge.getSessionID]）
     *
     * 取自设备下发的 [AIChatConfig.sessionID]（会话建立时记录）；未建立会话时返回
     * [ChatSession.INVALID_SESSION_ID]，工具侧会兜底成一个随机值。
     */
    override fun getSessionID(): Int = sessionConfig?.sessionID ?: ChatSession.INVALID_SESSION_ID

    /**
     * 放宽本轮的超时预算（见 [ChatToolBridge.extendTurnTimeout]）—— 复用「云端处理中」的状态同步：
     * 设备侧按新预算续期，SDK 侧的轮次看门狗也按它重新上弦
     */
    override fun extendTurnTimeout(timeoutMillis: Int) = notifyCloudProcessingStart(timeoutMillis)

    /**
     * 日程工具需要日历权限（见 [ChatToolBridge.notifyCalendarPermissionNeeded]）
     *
     * 与 [ensureAIAuth] 一样切回主线程: 本方法由工具线程调用, 而拉起权限弹窗只能主线程做。
     * 交给 [BaseActivity.requestCalendarPermission] 判断有没有前台界面 —— 没有（App 在后台）就
     * 记账, 等界面回到前台再弹。
     */
    override fun notifyCalendarPermissionNeeded() {
        mainHandler.post { BaseActivity.requestCalendarPermission() }
    }

    /**
     * 触发设备拍照，并阻塞等待图片回传（FC 工具 `take_photo` 用）
     *
     * 由工具线程调用（ChatLlm 的工作线程），所以这里可以阻塞 —— 图片回传要等设备拍照 + 大数据
     * 文件读取，是秒级操作。图片本身不在这里读：设备拍完经 0x2C 上报资源，SDK 读图后回调
     * [executeImageUnderstanding]，那里把图交接给这里注册的请求。
     *
     * 注册与下发命令之间不加锁：命令失败时 [finishPhotoRequest] 会立刻唤醒等待线程（不必干等超时），
     * 而「先注册后下发」保证命令的成功回包与图片上报都不会撞上空窗口。
     *
     * 命令的回调可能是**同步**的（设备不支持拍照 / 未连接时 `AIChatImpl.takePhoto` 在调用栈里直接回调，
     * 不切线程），也就是「onError 先于本方法走到等待」—— 这不影响正确性：
     * [PendingPhotoRequest.latch] 记的是「还剩几次放行」，已被 `countDown` 归零时 `await` 立即返回，
     * 不会空等到超时。但要按终态决定**还要不要为这一轮铺垫**（见下方对 START 的门控）。
     *
     * @param timeoutMillis 等待上限（毫秒），超时后本请求作废，迟到的图片由拦截方丢弃
     * @return 设备回传的图片；不支持拍照/命令失败/超时/被打断返回 null
     */
    override fun captureImage(timeoutMillis: Long): ImageInput? {
        if (released || stopping) {
            JL_Log.w(
                TAG,
                "captureImage",
                "session unavailable. released=$released, stopping=$stopping"
            )
            return null
        }
        val request = PendingPhotoRequest()
        if (!pendingPhotoRequest.compareAndSet(null, request)) {
            // 同一时刻只允许一个在途请求：并行两个请求时图片没有可靠的归属（设备也不标轮次）
            JL_Log.w(TAG, "captureImage", "another photo request is pending, reject.")
            return null
        }
        JL_Log.i(TAG, "captureImage", "send takePhoto cmd. timeout=${timeoutMillis}ms")
        val cmdAt = System.currentTimeMillis()
        try {
            aiChatImpl.takePhoto(object : OnRcspActionCallback<Boolean> {
                override fun onSuccess(device: BluetoothDevice?, message: Boolean?) {
                    // 只是命令回执，不代表拍完：图片走资源通知（0x2C）另报
                }

                override fun onError(device: BluetoothDevice?, error: BaseError?) {
                    JL_Log.w(TAG, "captureImage", "takePhoto cmd error : $error")
                    finishPhotoRequest(request, "takePhoto failed : ${error?.message}")
                }
            })
        } catch (t: Throwable) {
            // SDK 同步抛异常(设备已断开/未初始化)时不会有任何回调: 直接失败, 别让工具白等 40s
            JL_Log.w(TAG, "captureImage", "takePhoto cmd throw. $t")
            finishPhotoRequest(request, "takePhoto throw : $t")
        }
        // 命令已被同步拒绝(设备不支持拍照/未连接)时不必再铺垫: 请求已是终态, 这一轮不会再有图,
        // 别白发一次 START、别把本轮看门狗放宽到 60s
        if (!isPhotoRequestFinished(request)) {
            // 命令已受理、要等图了: 发 START 让设备进入 PROCESSING 续期, 同时把本轮看门狗放宽到
            // 图片路径预算(图片走蓝牙回传, 几十秒都可能; 语音轮默认 30s 会把整轮掐掉)。
            // SDK 在本轮结束时自动回到默认值
            notifyCloudProcessingStart(IMAGE_PATH_STALL_TIMEOUT_MS)
        }
        var received = false
        try {
            received = request.latch.await(timeoutMillis, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            // 会话拆除（ChatLlm.release → shutdownNow）会打断工具线程：让上层直接放弃本轮
            Thread.currentThread().interrupt()
        }
        val image = settlePhotoWait(
            request,
            if (received) "no image delivered" else "timeout after ${timeoutMillis}ms"
        )
        if (image == null) {
            JL_Log.w(
                TAG, "captureImage",
                "no image. received=$received, error=${request.error}, " +
                        "cost=${System.currentTimeMillis() - cmdAt}ms"
            )
        } else {
            JL_Log.i(
                TAG, "captureImage",
                "image ready in ${System.currentTimeMillis() - cmdAt}ms. path=${image.filePath}"
            )
        }
        // 本次拍照等待到此结束（拿到图/命令失败/超时都会走到这里）：App 侧的图片路径结束，之后设备
        // 再报的 WAITING 恢复"可以拾音"。不清的话，拍失败这一轮会把下一个真 WAITING 白白吞掉，
        // 会话要干等到设备侧超时。（迟到的图片由 executeImageUnderstanding 再清一次）
        deviceOnImagePath = false
        return image
    }

    /**
     * 拍照请求是否已有结论（图片已交接 / 命令失败 / 会话拆除 / 已主动放弃）
     *
     * 唤醒方（[finishPhotoRequest] / [deliverPhotoToRequest] / [releasePendingPhoto]）都是**先写字段
     * 再 `countDown()`**，所以「字段非空」必然先于「latch 放行」可见 —— 据此可在等待前判断这一轮
     * 还有没有戏，不必依赖「先 countDown 再 await 立即返回」这条 latch 语义。
     */
    private fun isPhotoRequestFinished(request: PendingPhotoRequest): Boolean =
        request.image != null || request.abandoned || request.error != null

    /**
     * 收尾一次拍照等待：没拿到图就作废请求并摘掉引用，返回最终拿到的图（可能为 null）
     *
     * 与 [deliverPhotoToRequest] 的「交接图片」在同一把 [photoLock] 下互斥 —— 图片交接恰好发生在
     * 等待结束之后也照常返回（不白瞎一次拍照），更晚到的图片则由拦截方直接丢弃。
     *
     * @param reason 没拿到图的原因（此前没有更具体的原因时才记入 [PendingPhotoRequest.error]，仅日志用）
     */
    private fun settlePhotoWait(request: PendingPhotoRequest, reason: String): ImageInput? {
        return synchronized(photoLock) {
            if (request.image == null) {
                request.abandoned = true
                if (request.error == null) {
                    request.error = reason
                }
                pendingPhotoRequest.compareAndSet(request, null)
            }
            request.image
        }
    }

    /**
     * 结束一次拍照请求（命令回执失败时提前唤醒等待线程，图片不会再来）
     */
    private fun finishPhotoRequest(request: PendingPhotoRequest, error: String) {
        request.error = error
        request.latch.countDown()
    }

    /**
     * 把设备回传的图片交接给等待中的拍照请求（见 [captureImage]）
     *
     * @return true = 已交接（本轮由工具线程自己识图，调用方不要再开图片理解轮）；
     *         false = 没有在途请求（设备自主拍照），按原路径开图片理解轮
     */
    private fun deliverPhotoToRequest(image: ImageInput): Boolean {
        var target: PendingPhotoRequest? = null
        var delivered = false
        synchronized(photoLock) {
            target = pendingPhotoRequest.getAndSet(null)
            val request = target
            if (request != null && !request.abandoned) {
                // 「交接」与 captureImage 的「放弃等待」必须在**同一把锁内**完成: 否则会出现
                // 工具判定「没图」按失败返回、图片却被交接给一个没人等的请求 —— 记录不会引用它,
                // pendingImagePath 又在轮次正常收尾时被清空, 文件就成了没人管的孤儿
                request.image = image
                // 与图片理解轮同一套跟踪: 本轮异常收尾时由 discardPendingImage 清理
                pendingImagePath = image.filePath
                request.latch.countDown()
                delivered = true
            }
        }
        val request = target ?: return false
        if (!delivered) {
            // 工具已放弃（超时/被打断/会话拆除）：这张图没人要，直接删掉，不留孤儿文件，
            // 也不能再开图片理解轮 —— FC 轮还没收尾，开轮会被轮次门禁拒绝，白读一次图
            JL_Log.w(TAG, "deliverPhoto", "request abandoned(${request.error}), discard image.")
            discardImage(image.filePath)
            return true
        }
        JL_Log.i(
            TAG,
            "deliverPhoto",
            "deliver image to pending photo request. path=${image.filePath}"
        )
        return true
    }

    /**
     * 唤醒并作废在途的拍照请求（会话拆除时调用），让工具线程立刻收手，不必干等到超时
     *
     * 用途是**不等**：工具一旦等到超时才返回，就正好与 [ChatClient.release] 的线程中断撞在一起，
     * 「被中断后继续跑 FC 循环」的窗口更长。这里提前放行，工具随即返回失败。
     */
    private fun releasePendingPhoto(reason: String) {
        val request = pendingPhotoRequest.getAndSet(null) ?: return
        synchronized(photoLock) {
            request.abandoned = true
        }
        JL_Log.w(TAG, "releasePendingPhoto", "abort pending photo request. $reason")
        request.error = reason
        request.latch.countDown()
    }

    /**
     * 结束AI对话会话（SDK 退出 AI对话模式）
     */
    override fun stopChat(reason: Int, message: String?) {
        JL_Log.i(
            TAG,
            "stopChat",
            "reason : ${AIOperationCmd.printReason(reason)}, message : $message"
        )
        endSession(reason)
    }

    /**
     * 释放资源（断开设备/不再使用 AI 对话时调用）
     */
    fun destroy() {
        if (released) return
        released = true
        // 设备断开视为正常结束: 有记录的会话补结束时间, 空会话删除 (不按失败删除)
        endSession(AIOperationCmd.REASON_NORMAL)
        aiChatImpl.removeAIChatCallback(aiChatEventCallback)
        aiChatImpl.destroy()
        if (!encodeExecutor.isShutdown) {
            encodeExecutor.shutdownNow()
        }
        // 兜底释放流式编码器: shutdownNow 会丢弃 releaseCloudResources 投递的 abort 任务,
        // 不补这一刀会漏掉 native 编码器资源。abort 自身幂等, 且与在途的 write/finish 由
        // TtsEncodeSession 的锁串行(最坏等一个在途编码帧), 所以跨线程直接调是安全的。
        ttsEncodeSession?.abort()
        ttsEncodeSession = null
        JL_Log.i(TAG, "destroy", "released. clazz : $this")
        instance = null
        // 断开/释放不会再有 onChatSessionEnd（回调已先摘掉），必须在这里复位互斥协调器
        AIFeatureCoordinator.onAIChatManagerReleased(device)
    }

    /* ---------------------------------------- *
     * 配置/会话记录
     * ---------------------------------------- */

    /**
     * 根据设备接受的配置构建 ChatClient 配置
     */
    private fun buildChatConfig(
        config: AIChatConfig,
        asrKey: String,
        arkKey: String
    ): ChatClientConfig {
        val needTts = config.isNeedAnswerTTS
        return ChatClientConfig(
            asrApiKey = asrKey,
            arkApiKey = arkKey,
            model = AIConfig.ARK_DEFAULT_MODEL,
            // 设备播放(TTS 走大数据)时本端只合成不下发不播放；本地 A2DP 播放时由 ChatClient 内部播放
            needTts = needTts,
            playTts = needTts && !config.isNeedSendAnswerTTS,
            // voiceType 留空 → ChatClient 内部按 AI 助手当前男女角色解析音色
            systemPrompt = ChatPrompts.SYSTEM_PROMPT,
            // 工具列表按设备能力裁剪: 不具备的能力不下发给模型(见 buildToolList)
            tools = buildToolList(),
            // this 同时作为 [ChatToolBridge]: 拍照工具要等的设备图片、录像工具要用的会话号都在本类
            toolHandler = DefaultToolHandler(device, this),
            mac = DeviceUtil.getDeviceMac(device).orEmpty(),
            // 网络类失败按处境分流(弱网重试 / 无网络收尾): ChatClient 是纯逻辑类不碰 Context,
            // 判定由这里注入。lambda 不捕获上下文快照 —— 每次调用现查当前网络状态
            networkAvailable = { NetworkUtil.hasAvailableNetwork(GlassesApplication.application) },
            // 排查漏字/识别不到文本期间的音频落盘开关, 见 DUMP_ASR_AUDIO
            dumpAsrAudio = DUMP_ASR_AUDIO,
            // 服务端逐句时间轴端点 (实验项), 见 ASR_SERVER_ENDPOINT
            asrServerEndpoint = ASR_SERVER_ENDPOINT
        )
    }

    /**
     * 按设备能力裁剪 FC 工具列表（见 [DefaultTools.listFor]）
     *
     * 能力判定与 SDK 里各命令自己的校验同源 —— 拍照/录像看设备配置的视频功能位（`VideoFunction`），
     * 录音看音频功能位（`AudioFunction` 的录音文件位）；
     * 音量调节与播放控制**不裁剪**（播放控制的原因见 [DefaultTools.listFor] 的说明）。
     * 会话建立时取一次即可：AI 对话期间设备配置不会变。
     */
    private fun buildToolList(): List<Tool> {
        val controller = RCSPController.getInstance()
        val deviceInfo = controller?.getDeviceInfo(device)
        val videoFunction =
            (controller?.getDeviceConfiguration(device) as? BaseDeviceCfg)?.videoFunction
        val supportTakePhoto =
            videoFunction != null && videoFunction.isSupportVideo && videoFunction.isSupportTakePhoto
        val supportVideoRecord =
            videoFunction != null && videoFunction.isSupportVideo && videoFunction.isSupportVideoRecord
        // 录音是**另一套功能位**（音频功能的录音文件位），与视频功能位互不影响：
        // 设备可能能录像不能录音（或反之），所以各判各的
        val audioFunction =
            (controller?.getDeviceConfiguration(device) as? BaseDeviceCfg)?.audioFunction
        val supportAudioRecord =
            audioFunction != null && audioFunction.isSupportAudio && audioFunction.isSupportRecordFile
        val tools = DefaultTools.listFor(supportTakePhoto, supportVideoRecord, supportAudioRecord)
        // 日志里连能力位一起打: 工具没下发时(如「播放音乐」被模型当成调音量)先看这里是不是判定项不对
        JL_Log.i(
            TAG, "buildToolList",
            "takePhoto=$supportTakePhoto, videoRecord=$supportVideoRecord, " +
                    "audioRecord=$supportAudioRecord, " +
                    "btMode=${controller?.isSupportBluetoothMode(device)}, " +
                    "devMusic=${controller?.isSupportDeviceMusic(device)}, " +
                    "functionMask=${String.format(Locale.US, "0x%X", deviceInfo?.functionMask ?: 0)}, " +
                    "tools=${tools.map { it.function.name }}"
        )
        return tools
    }

    /**
     * 创建设备 AI 对话会话记录（用于 AI 对话记录落库）
     *
     * 会话ID取自 SDK 回调的 [AIChatConfig.sessionID]（在 [startChat] 中提取并注入），
     * 会话记录与对话记录共用该值作为业务标识，不依赖数据库自增主键。
     */
    private fun createDbSession(config: AIChatConfig) {
        val mac = DeviceUtil.getDeviceMac(device).orEmpty()
        if (mac.isEmpty()) return
        val now = System.currentTimeMillis()
        // 库内归属键: 设备会话号每次连接从 1 重来(1~255), 直接当键会让「重连后的新会话」与
        // 「上一次连接里同号的那次会话」共用一批记录 —— 列表里同一批消息挂在两条会话卡片下,
        // 删一条会连带删另一条。改用 (mac, 设备会话号, 开始时间) 的哈希, 见 [buildSessionKey]。
        val sessionKey = buildSessionKey(mac, config.sessionID, now)
        // 排查用: 库内键与设备会话号的对应关系只有这里能对上 —— 事后从日志能反查这次会话是设备端的哪一次
        JL_Log.i(
            TAG, "createDbSession",
            "mac=$mac, deviceSessionID=${config.sessionID}, sessionKey=$sessionKey, startTime=$now"
        )
        val session = ChatSession(
            mac = mac,
            sessionID = sessionKey,
            // 设备会话号单独存一列: 归属靠 sessionKey, 但它要和设备端日志/asr_dump 对照时要用
            deviceSessionID = config.sessionID,
            startTime = now,
            endTime = 0L
        )
        // 先注入会话键, ChatClient 落库的对话记录无需等待会话记录插入回调;
        // 设备会话号另留一份, 只用于日志/音频落盘命名(与设备端日志对照时认它)
        aiChatClient?.setSessionID(config.sessionID)
        aiChatClient?.setRecordSessionId(sessionKey)
        ChatRepository.getInstance().addChatSession(session) { id ->
            if (released || id <= INVALID_DB_SESSION_ID) return@addChatSession
            // 会话可能已结束/切换（sessionID 不匹配则丢弃）
            if (sessionConfig?.sessionID != config.sessionID) return@addChatSession
            dbSessionId = id
        }
    }

    /**
     * 会话的库内唯一键（[ChatSession.sessionID] / [ChatRecord.sessionID] 存的就是它）
     *
     * 设备会话号每次连接从 1 重新开始, 不能直接当库内归属键(重连后会与上一次连接的同号会话撞车)。
     * 用 `mac + 设备会话号 + 开始时间` 拼串后取哈希: 开始时间精确到毫秒, 三元组实际上唯一;
     * [String.hashCode] 是规范里写死的算法, 不依赖进程随机种子, 同一台机器上稳定。
     *
     * `and 0x7fffffff` 是必须的: [ChatSession.INVALID_SESSION_ID] 为 -1, 而 `isRecordEnabled` 等
     * 判定都要求键 > -1, 负的哈希会让本条会话**一条记录都落不了库**。
     *
     * 代价: 这是概率唯一(31 位), 理论上两次会话可能撞到同一个键 —— 量级上要同一台设备积累到
     * 上万次会话才有 ~1% 的碰撞概率, 相对「必须新增一列/迁移」可以接受; 若要做到严格唯一,
     * 得改用会话行的自增主键当键(需要在建会话时同步拿到主键)。
     */
    private fun buildSessionKey(mac: String, deviceSessionID: Int, startTime: Long): Int =
        "$mac|$deviceSessionID|$startTime".hashCode() and 0x7fffffff

    /**
     * 取上一段对话作为新会话的历史种子（跨会话上下文延续）
     *
     * 设备每次按键发起的是**新会话**（设备会话号递增），而 ChatClient 的对话历史是实例字段、
     * 随会话销毁（见 [releaseCloudResources]）—— 不注入的话，用户隔几秒再问一句，模型完全接不上
     * 上一句（见 [ChatClient.seedHistory]）。
     *
     * 只取**同一台设备、锚点所在那个会话**的记录（判定口径见 [ChatHistorySeed]：60 秒间隔、上一轮不是
     * FC、走到 `<END>` 为止、条数/字节数超限则整段放弃）。
     *
     * 查询是异步的（走 [ChatRepository] 的串行线程），**不阻塞开轮**：首轮真正发 LLM 请求在 ASR
     * 出结果之后（秒级），种子必然已经就位（见 [ChatClient.seedHistory] 对迟到种子的兜底）。
     *
     * @param client 本次会话新建的 ChatClient（结果只回灌给它，会话已被换掉时丢弃）
     */
    private fun loadHistorySeed(client: ChatClient) {
        val mac = DeviceUtil.getDeviceMac(device).orEmpty()
        if (mac.isEmpty()) return
        val sessionStartTime = System.currentTimeMillis()
        ChatRepository.getInstance().queryHistorySeedRecords(
            mac = mac,
            beforeTime = sessionStartTime,
            // 多查一条：收尾点要连同它的提问一起带，边界上需要多看一条（见 ChatHistorySeed.MAX_RECORDS）
            limit = ChatHistorySeed.MAX_RECORDS + 1
        ) { records ->
            mainHandler.post {
                if (released || !isCurrentClient(client)) return@post
                val history = ChatHistorySeed.build(records, sessionStartTime)
                if (history.isEmpty()) {
                    JL_Log.i(TAG, "loadHistorySeed", "no history seed.")
                    return@post
                }
                client.seedHistory(history)
            }
        }
    }

    /* ---------------------------------------- *
     * 轮次管理（ChatClient 单轮一次 start）
     * ---------------------------------------- */

    /**
     * 请求开启一轮 ChatClient（投递主线程串行）
     */
    private fun startClientRound() {
        mainHandler.post { startClientRoundOnMain() }
    }

    private fun startClientRoundOnMain() {
        if (released || stopping) return
        // 上一轮尚未收尾（onStop 未回调）时不得抢跑：ChatClient.start 会重置 workState，
        // 覆盖上一轮待发的 onStop，使 keepConversation 丢失（见 [roundConcluded]）
        if (!roundConcluded) return
        val config = sessionConfig ?: return
        val client = aiChatClient ?: return
        if (client.isWorking()) return
        synchronized(stateLock) {
            if (!roundConcluded || client.isWorking()) return
            JL_Log.i(TAG, "startClientRound", "sessionId : ${config.getSessionID()}")
            roundConcluded = false
            // 每轮录音都是设备端**重建**的一段编码流，解码器必须同样从零开始：沿用上一轮的解码器会
            // 把它的合成滤波记忆带进本轮开头（实测追问轮前 ~50ms 多出一段设备端并未产生的 -40dBFS
            // 衰减瞬态，约 0.79s 后才与"该轮包的忠实解码"收敛到逐样本一致）。放在这里而不是
            // maybeStartNextRound：这里才是"确实要开新一轮"的决策点。
            decoder?.resetDecodeStream(decoderCallback)
            client.start(newClientCallback(client))
        }
    }

    /**
     * 上一轮结束(keep=true)后，若设备已处于 WAITING/RECORDING 则补开新一轮
     *
     * 内部经 [startClientRound] 投递主线程，故可在任意线程调用。
     */
    private fun maybeStartNextRound() {
        if (released || stopping) return
        // 本会话已决定收尾(上一轮 keep=false)：设备播完 TTS 回到 WAITING 的通知会同时唤醒
        // SDK 的 exitChat 与本方法，这里必须让路，否则抢开一轮又立刻被 stopChat 掐断（见 sessionExiting）
        if (sessionExiting) return
        val config = sessionConfig ?: return
        val state = lastChatState ?: return
        if (config.sessionID != state.sessionID) return
        val st = state.state
        if (st == AIChatState.STATE_WAITING || st == AIChatState.STATE_RECORDING) {
            // 图片路径上的 WAITING 只是"图片已就绪"（设备自主拍照与 FC take_photo 两条路径时序相同，
            // 见 [deviceOnImagePath]）：照常补开一轮会占掉 [roundConcluded]，随后到达的图片资源在轮次
            // 门禁处被拒（图片白拍）。只吃掉这一次 —— 图片轮结束后设备再报的 WAITING 是新的拾音机会。
            if (st == AIChatState.STATE_WAITING && deviceOnImagePath) {
                deviceOnImagePath = false
                JL_Log.i(TAG, "maybeStartNextRound", "device on image path, this WAITING means image ready. skip.")
                return
            }
            startClientRound()
        }
    }

    /**
     * ChatClient 单轮结束（主线程回调）
     */
    private fun handleClientRoundEnd(code: Int, message: String?, keepConversation: Boolean) {
        // 本轮结束(成功/失败都算): 若还停在「云端处理中」补一个 END, 让设备切回 WAITING 并恢复看门狗
        notifyCloudProcessingEnd()
        // 图片理解轮的图片: 成功则已被 assistant 记录引用(等删会话/删记录时清理), 失败则删掉这个孤儿文件。
        // 放在提前 return 之前: 会话收尾(stopping)时也要清掉
        if (code == ErrorCode.ERR_NONE) {
            pendingImagePath = null
        } else {
            discardPendingImage()
        }
        if (released || stopping) return
        val cb = cloudCallback ?: return
        if (code == ErrorCode.ERR_NONE) {
            JL_Log.i(
                TAG, "onClientStop",
                "turn success. keepConversation=$keepConversation"
            )
            // 本轮已收尾（onStop 已回调），允许开下一轮
            roundConcluded = true
            // keep=false 表示本会话即将退出：在**决策点**就置位，而不是等 scheduleRoundFinish 排完
            // 编码队列再置 —— 那期间设备可能已经播完 TTS 并报 WAITING，[maybeStartNextRound] 会抢开
            // 一轮云端会话，随后被 stopChat 掐断（见 sessionExiting）
            sessionExiting = !keepConversation
            // 仅多轮(keepConversation=true)才补开新一轮：单轮时 SDK 会在下发队列清空后
            // 自动退出 AI 对话模式（driver 的 exitAfterDrain），这里抢跑会让 keepConversation=false
            // 传不到 SDK，App 不会主动退出、只能等设备 timeout 兜底
            if (keepConversation) {
                // 先让云端就绪(若设备已 WAITING/RECORDING)，避免设备重开录音时 ChatClient 尚未开始
                maybeStartNextRound()
            }
            // 待本轮 TTS 编码全部下发后再宣告本轮结束，由 SDK 在队列清空后重开/退出
            scheduleRoundFinish(
                cb,
                sessionConfig?.sessionID ?: ChatSession.INVALID_SESSION_ID,
                keepConversation
            )
        } else {
            JL_Log.w(TAG, "onClientStop", "code: ${ErrorCode.code2Msg(code)}, message: $message")
            // 记下失败原因: 会话真正结束时要靠它区分「网络断了」与「云端出错」给出对的提示
            // (协议原因码把两者都归到 REASON_CLOUD_SERVICE_ERROR, 见 lastCloudErrorCode)
            lastCloudErrorCode = code
            lastCloudErrorMessage = message
            // 云端本轮失败 → SDK 的 onError 会走 exitChat 退出整个会话，App 侧同样不该再补开
            sessionExiting = true
            cb.onError(code, message ?: ErrorCode.code2Msg(code))
        }
    }

    /**
     * 会话因云端/网络异常结束时，给用户一个明确提示
     *
     * 这类结束原本是**静默**的：设备直接退出 AI 对话模式，界面上什么都没有，用户只看到「按了没反应」
     * （实测网络中断时连续触发多次，全程无任何反馈）。提示走当前前台界面 —— 可能不是眼镜页，所以用
     * [BaseActivity.top] 而不是某个具体的 Fragment；App 在后台时无人可见，直接丢弃。
     *
     * 两道门禁缺一不可：
     * - 原因码必须是网络/云服务类。设备侧空闲超时等**正常**收尾也会走到本回调，不加门禁就成了噪音；
     * - 本会话确实上报过云端错误（[lastCloudErrorCode]）。原因码是设备侧的结论，而
     *   `REASON_CLOUD_SERVICE_ERROR` 是 SDK 对「未知 App 错误」的兜底值 —— 只认原因码会在
     *   「用户主动退出」等场景误报。
     *
     * 读取后立刻清位：提示只对**本次**结束负责，不能让旧错误码影响下一次收尾。
     *
     * 文案三选一（云服务 / 无可用网络 / 网络异常），见方法体里的分流。
     */
    private fun notifySessionErrorTips(reason: Int) {
        val errorCode = lastCloudErrorCode
        val errorMessage = lastCloudErrorMessage
        lastCloudErrorCode = ErrorCode.ERR_NONE
        lastCloudErrorMessage = null
        if (errorCode == ErrorCode.ERR_NONE) return
        if (reason != AIOperationCmd.REASON_NETWORK_EXCEPTION
            && reason != AIOperationCmd.REASON_CLOUD_SERVICE_ERROR
        ) return
        val isNetworkError = errorCode == ErrorCode.SUB_ERR_IO_EXCEPTION
        // 网络类还要再分一层: 「没有可用通路」和「有通路但请求失败(弱网)」对用户是两件事, 提示与
        // 后续动作都不同(前者要去开网, 后者稍后重试即可)。判定在会话结束这一刻现查 —— 提示要回答的
        // 是「现在该怎么办」。
        //
        // 这里比 ChatClient 的分流多用了 isNetworkValidated: 连着 WiFi 但出不去(拔了路由器上行网线、
        // 假热点)对用户就是「没网」, 该提示去检查网络。VALIDATED 有「刚连上还没探测完」的窄窗口,
        // 但它只影响文案措辞, 不影响重试/收尾决策(那个只认 hasAvailableNetwork)。
        val noNetwork = isNetworkError && (
                !NetworkUtil.hasAvailableNetwork(GlassesApplication.application)
                        || !NetworkUtil.isNetworkValidated(GlassesApplication.application)
                )
        val tipsId = when {
            !isNetworkError -> R.string.ai_chat_tips_cloud_error
            noNetwork -> R.string.tips_no_network
            else -> R.string.tips_network_error
        }
        JL_Log.w(
            TAG, "notifySessionErrorTips",
            "cloud error ended the session. reason : ${AIOperationCmd.printReason(reason)}, " +
                    "code : ${ErrorCode.code2Msg(errorCode)}, networkError : $isNetworkError, " +
                    "noNetwork : $noNetwork, message : $errorMessage"
        )
        mainHandler.post {
            BaseActivity.top()?.let { ToastUtil.showTips(it, it.getString(tipsId)) }
        }
    }

    /**
     * 把任务投递到 [encodeExecutor]（本类对编码器的读写都只在这条单线程上）。
     *
     * 投递这一步必须挡：[destroy] 会 `shutdownNow()`，而 TTS 回调是经主线程 `postToMain` 过来的——
     * 已经排在主线程队列里的回调，任务体里的 `released` 判断救不了它（`execute` 自身就抛
     * `RejectedExecutionException`），异常落在主线程会直接崩进程。任务体再包一层 try/catch：
     * 单线程池里任务抛异常会静默丢掉后续下发，这里只兜「不把线程和调用方带崩」。
     */
    private fun runOnEncode(block: () -> Unit) {
        if (encodeExecutor.isShutdown) return
        try {
            encodeExecutor.execute {
                try {
                    block()
                } catch (t: Throwable) {
                    JL_Log.w(TAG, "runOnEncode", "encode task failed. $t")
                }
            }
        } catch (e: RejectedExecutionException) {
            // isShutdown 判定与 execute 之间被 destroy 抢先关掉（窄窗口）
            JL_Log.w(TAG, "runOnEncode", "encode executor rejected. $e")
        }
    }

    /**
     * 待本轮 TTS 编码全部下发给 SDK 后再宣告本轮结束。
     *
     * [ChatClient] 已保证 onStop 在本轮所有 TTS 合成完成后回调；设备播放路径下，每句的 PCM 分片
     * 经 [TtsEncodeSession] 边收边编码、攒片即发（[AIChatCallback.onTtsData]），这里往 [encodeExecutor]
     * 投递一个 drain marker 排在它们后面。
     *
     * marker 之所以仍是可靠的屏障：[TtsEncodeSession.finish] 在该 executor 上阻塞等待编码器冲刷完
     * 尾片（`onStop` 回调中先 flush 再放行）才返回，所以 marker 执行时本句所有分片必已发出。
     * 由此避免 SDK 在 TTS 尚未入队时就回到 READY 重开设备录音（设备一边录音一边收到上一轮 TTS）。
     */
    private fun scheduleRoundFinish(cb: AIChatCallback, sessionId: Int, keepConversation: Boolean) {
        runOnEncode {
            if (released || stopping) return@runOnEncode
            if (sessionConfig?.sessionID != sessionId) return@runOnEncode
            mainHandler.post {
                if (released || stopping) return@post
                if (cloudCallback !== cb || sessionConfig?.sessionID != sessionId) return@post
                JL_Log.i(
                    TAG, "onClientStop",
                    "turn success. keepConversation=$keepConversation, sessionId=$sessionId"
                )
                cb.onFinish(sessionId, AIOperationCmd.REASON_NORMAL, keepConversation)
            }
        }
    }

    /**
     * 当前轮次ID（[ChatClient.getRoundID]：语音轮与图片轮共用一套自增，从 1 开始；0 = 未开轮）
     *
     * 仅供 SDK 日志排障 —— 协议下发不带轮次字段，SDK 不据此过滤结果。
     */
    private fun currentTurnId(): Int = aiChatClient?.getRoundID() ?: 0

    /* ---------------------------------------- *
     * 图片理解：设备图片落盘 / 清理
     * ---------------------------------------- */

    /**
     * 主线程开一轮图片理解（与 [startClientRoundOnMain] 同一套轮次门禁）
     *
     * [roundConcluded] 门禁对图片轮同样必要：图片理解进行中若设备又上报 WAITING，
     * [maybeStartNextRound] 会去开语音轮，把正在跑的图片轮覆盖掉（语音路径上的幽灵轮同源问题）。
     *
     * 入口处清掉 [deviceOnImagePath]：图片已经交到这里处置（开轮或被下面任一条门禁拒掉），
     * 图片路径到此结束，之后设备再报的 WAITING 恢复"可以拾音"的含义。清位只能放在这里 ——
     * 资源通知可能**早于** WAITING 到达，若在 [executeImageUnderstanding] 就清，那段读图/排队窗口里
     * 到的 WAITING 会趁 [roundConcluded] 还是 true 抢开一轮语音轮，本图片轮反被拒掉（图片白拍）。
     */
    private fun startImageRoundOnMain(image: ImageInput) {
        deviceOnImagePath = false
        if (released || stopping || !roundConcluded || sessionExiting) {
            JL_Log.w(
                TAG, "startImageRound",
                "skip image round. released=$released, stopping=$stopping," +
                        " roundConcluded=$roundConcluded, sessionExiting=$sessionExiting"
            )
            discardImage(image.filePath)
            return
        }
        val client = aiChatClient ?: run {
            discardImage(image.filePath)
            return
        }
        if (client.isWorking()) {
            // 设备在语音轮中途上报图片属协议异常：直接报错让 SDK 收尾，
            // 否则本轮永远拿不到结果，只能等 SDK 的 30s 看门狗超时
            JL_Log.w(TAG, "startImageRound", "another round is running, reject image resource.")
            discardImage(image.filePath)
            notifyCloudError(ErrorCode.SUB_ERR_OPERATION_IN_PROGRESS, "AI chat is in progress.")
            return
        }
        synchronized(stateLock) {
            if (released || stopping || !roundConcluded || sessionExiting || client.isWorking()) {
                discardImage(image.filePath)
                return
            }
            JL_Log.i(TAG, "startImageRound", "sessionId : ${sessionConfig?.sessionID}")
            // 先登记待引用图片再开轮：本轮失败时由 discardPendingImage 删掉
            pendingImagePath = image.filePath
            roundConcluded = false
            // 图片理解没有 ASR 回调，这里主动同步「云端开始处理」（设备进入 PROCESSING、取消等待看门狗），
            // 结束由 clientCallback.onAnswer / handleClientRoundEnd 成对发 END；
            // 带上图片路径的超时预算 —— 设备自主拍照这条路也是蓝牙传图 + 云端识图，比语音轮慢得多
            notifyCloudProcessingStart(IMAGE_PATH_STALL_TIMEOUT_MS)
            client.startImageUnderstanding(listOf(image), ChatPrompts.IMAGE_PROMPT, newClientCallback(client))
        }
    }

    /**
     * 保存设备上传的图片到 App 目录，并构造 [ImageInput]（Base64 供方舟识图）
     *
     * 会读文件并 Base64（同步 I/O），调用方须确保不在主线程 —— 本类只在 SDK 驱动的 api 线程调用。
     * 失败返回 null（调用方转为错误上报，让 SDK 收尾）。
     */
    private fun saveDeviceImage(resourceMsg: ResourceMessage, data: ByteArray): ImageInput? {
        val dir = FileUtil.createFunctionFolder(
            GlassesApplication.application, DeviceUtil.getDeviceMac(device),
            GlassesConstant.DIR_CHAT
        )
        val ext = imageExt(resourceMsg.filePath)
        val file = File(dir, "img_${resourceMsg.sessionID}_${System.currentTimeMillis()}.$ext")
        return try {
            file.writeBytes(data)
            // fromFile 内部按扩展名解析 MIME 并转 Base64；不用 fromBytes 是为了避免在这里再维护一张 MIME 表
            ImageInput.fromFile(file.absolutePath)
        } catch (t: Throwable) {
            JL_Log.w(TAG, "saveDeviceImage", "save image failed : $t")
            file.delete()
            null
        }
    }

    /**
     * 设备图片扩展名（按资源信息里的文件名推断，缺省 jpg）
     *
     * 扩展名决定 [ImageInput] 解析出的 MIME（jpg→image/jpeg），进而决定方舟收到的 data URL 类型。
     */
    private fun imageExt(filePath: String?): String {
        val ext = filePath?.substringAfterLast('.', "")?.lowercase(Locale.ROOT).orEmpty()
        return if (ext in IMAGE_EXTENSIONS) ext else "jpg"
    }

    /**
     * 删除一张没有被任何记录引用的图片（失败轮/异常跳过轮的图片），避免残留占用空间
     */
    private fun discardImage(path: String?) {
        if (path.isNullOrEmpty()) return
        try {
            if (File(path).delete()) {
                JL_Log.i(TAG, "discardImage", "deleted : $path")
            }
        } catch (t: Throwable) {
            JL_Log.w(TAG, "discardImage", "delete $path failed : $t")
        }
    }

    /**
     * 丢弃本轮尚未被记录引用的图片（本轮结束/会话拆除时调用）
     */
    private fun discardPendingImage() {
        val path = pendingImagePath
        pendingImagePath = null
        discardImage(path)
    }

    /* ---------------------------------------- *
     * 云端处理状态同步（设备端看门狗）
     * ---------------------------------------- */

    /**
     * 通知设备「云端开始处理」，并可顺带声明本段的超时预算
     *
     * 设备收到后进入 PROCESSING 并**取消等待看门狗**（所以处理期间不会再因 AIChatConfig.timeout 被踢），
     * 但从此这段就由 App 负责收尾 —— **必须成对发出 [notifyCloudProcessingEnd]**，否则设备一直停在
     * PROCESSING（看门狗已是取消态，不会自己超时退回来）。
     *
     * **按处理阶段成对**：一次 LLM 调用是一段（START 由 [newClientCallback] 的 onLlmStageStart 发，
     * END 由 onLlmStageEnd 发）；每个耗时工具（联网搜索/拍照）的执行各是一段（START 由工具经
     * [extendTurnTimeout] / [captureImage] 发，END 由 onToolStageEnd 发）—— 一个 FC 轮里有多个耗时
     * 工具时各自成对，后一个的预算不会被前一个吞掉。图片理解没有 LLM 段，整轮就是一段 ——
     * START 在 [startImageRoundOnMain] 开轮时发。
     *
     * 设备对**重复 START** 回 `RESULT_IN_PROCESS(3)`「操作进行中，请勿重复操作」，而 SDK 把它当命令
     * 失败 → 直接退出 AI 对话模式（实测 2026-10-14 10:33 的 web_search 轮整轮作废）。所以这里
     * 一旦发现本段 START 已发过就**什么都不做** —— 不做「重复下发以放宽超时」那种事。
     *
     * @param timeoutMillis 本段的超时预算（毫秒），透传给 SDK 调整它的轮次看门狗（<=0 = 用默认值）
     */
    private fun notifyCloudProcessingStart(timeoutMillis: Int = 0) {
        // 工具线程（联网搜索/拍照）会调到这里, 而 LLM 段结束是经 postToMain 到主线程发的 ——
        // 两个队列各走各的, 主线程一忙就会「START 先于 END 到达设备」, 重复 START 的老问题原样复现。
        // 统一收敛到主线程, 让同一段的 START/END 进同一条 FIFO 队列
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { notifyCloudProcessingStart(timeoutMillis) }
            return
        }
        if (cloudProcessingNotified) {
            JL_Log.d(
                TAG, "notifyCloudProcessingStart",
                "already processing, skip. timeout=$timeoutMillis"
            )
            return
        }
        cloudProcessingNotified = true
        JL_Log.d(
            TAG, "notifyCloudProcessingStart",
            "sync cloud processing START. timeout=$timeoutMillis"
        )
        cloudCallback?.onServiceProcessingStatusChange(true, timeoutMillis)
    }

    /**
     * 通知设备「云端处理结束」：设备切回 WAITING 并**重新启动等待看门狗**（回到正常节奏）
     *
     * 幂等且与 [notifyCloudProcessingStart] 严格配对：没发过 START 就不发 END（避免多推一条无意义的
     * 状态同步）。路径覆盖 —— LLM 段结束（onLlmStageEnd）、每个耗时工具执行完（onToolStageEnd）、应答/兜底到达
     * （onAnswer）、本轮异常结束（[handleClientRoundEnd]）、会话拆除（[releaseCloudResources]）。
     * SDK 收到 END 后一并把轮次看门狗恢复默认值（云处理已收口，不再需要宽限期）。
     */
    private fun notifyCloudProcessingEnd() {
        // 同 [notifyCloudProcessingStart]: 收敛到主线程, 与 START 共用一条队列保证先后
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { notifyCloudProcessingEnd() }
            return
        }
        if (!cloudProcessingNotified) return
        cloudProcessingNotified = false
        JL_Log.d(TAG, "notifyCloudProcessingEnd", "sync cloud processing END.")
        cloudCallback?.onServiceProcessingStatusChange(false, 0)
    }

    /**
     * 上报 App 侧错误给 SDK（SDK 转成协议退出原因码并退出 AI 对话模式）
     *
     * 用于不经过 [ChatClient] 的失败（如设备图片落盘失败）：此时 SDK 的驱动正在等本轮结果，
     * 不上报就只能等它的看门狗超时。
     */
    private fun notifyCloudError(code: Int, message: String) {
        JL_Log.w(TAG, "notifyCloudError", "code=${ErrorCode.code2Msg(code)}, message=$message")
        cloudCallback?.onError(code, message)
    }

    /* ---------------------------------------- *
     * TTS PCM 分片 → OPUS → AITtsData 下发
     * ---------------------------------------- */

    /**
     * 是否需要把 TTS 下发给设备播放（设备能力位决定；与 [buildChatConfig] 的 playTts 互补）
     */
    private fun isDeviceTtsDownlink(): Boolean {
        val config = sessionConfig ?: return false
        return config.isNeedAnswerTTS && config.isNeedSendAnswerTTS
    }

    /**
     * 下发一条编码后的 TTS 分片（OPUS，交给 SDK 走大数据通道下发设备）。
     *
     * 由 [TtsEncodeSession] 在攒够一片或冲刷尾片时回调，**运行在编码回调线程**；
     * 调用方 ([TtsEncodeSession]) 在编码器内部锁内上抛，保证片序与编码产出顺序一致。
     */
    private fun sendTtsChunk(cb: AIChatCallback, tts: AITtsData) {
        if (released || stopping) return
        cb.onTtsData(tts)
    }

    /* ---------------------------------------- *
     * 会话结束/资源回收
     * ---------------------------------------- */

    /**
     * 结束当前会话：停止云端 ChatClient、释放解码器、清空会话状态、落库收尾。
     * 幂等，可在 stopChat/onChatSessionEnd/destroy 多处调用。
     *
     * @param reason 结束原因码 (AIOperationCmd.REASON_*)
     *               - REASON_NORMAL / REASON_TIMEOUT: 视为正常收尾 → 空会话删除, 有记录补结束时间
     *               - 其余(录音失败/资源缺失/网络异常/鉴权失败/云服务错误/会话ID不匹配): 删除会话及其记录
     */
    private fun endSession(reason: Int = AIOperationCmd.REASON_NORMAL) {
        val sessionIdToClose: Int
        synchronized(stateLock) {
            stopping = true
            releaseCloudResources()
            sessionConfig = null
            cloudCallback = null
            lastChatState = null
            // 会话已结束：轮次/退出标记复位，避免残留 false 挡住下一次会话的第一轮
            roundConcluded = true
            sessionExiting = false
            sessionIdToClose = dbSessionId
            dbSessionId = INVALID_DB_SESSION_ID
        }
        if (sessionIdToClose <= INVALID_DB_SESSION_ID) return
        val repo = ChatRepository.getInstance()
        // 超时退出按正常收尾处理: REASON_TIMEOUT 来自**设备端等待看门狗**(AIChatConfig.timeout),
        // 是设备/链路计时先到, 不代表这轮对话本身失败 —— 实测会话里往往已经有完整的问答记录,
        // 直接按失败删掉会把用户看得见的对话一起删了 (log_app_20260910194510 里 id=36/37 就是这样)。
        // finishChatSession 自身区分「有记录 → 补结束时间 / 空会话 → 删除」, 语义正好覆盖本条要求。
        val normalEnd = reason == AIOperationCmd.REASON_NORMAL ||
                reason == AIOperationCmd.REASON_TIMEOUT
        if (normalEnd) {
            // 正常结束/超时: 空会话删除, 有记录的会话补结束时间
            JL_Log.i(
                TAG, "endSession",
                "reason=${AIOperationCmd.printReason(reason)}, finish session. id=$sessionIdToClose"
            )
            repo.finishChatSession(sessionIdToClose, System.currentTimeMillis())
        } else {
            // 真实失败(设备/云端异常): 删除会话及其记录
            JL_Log.w(
                TAG, "endSession",
                "reason=${AIOperationCmd.printReason(reason)}, remove session. id=$sessionIdToClose"
            )
            repo.removeChatSession(sessionIdToClose)
        }
    }

    /**
     * 释放 ChatClient 与解码器（不清理会话状态，供 startChat/endSession 复用）
     */
    private fun releaseCloudResources() {
        val client = aiChatClient
        aiChatClient = null
        client?.release()
        // 会话（或上一轮）拆除时：若还停在「云端处理中」要补一个 END（否则设备一直等不到收尾），
        // 再清掉本轮未被引用的图片
        notifyCloudProcessingEnd()
        // 先放行还在等图的拍照请求（工具线程），否则它要干等到超时才返回，
        // 正好与 ChatClient.release 的线程中断撞上（见 releasePendingPhoto）
        releasePendingPhoto("cloud resources released")
        discardPendingImage()
        // 会话(或上一轮)拆除：图片路径一并作废，别让残留标记吞掉下一会话的第一个 WAITING
        deviceOnImagePath = false
        val codec = decoder
        decoder = null
        codec?.release()
        // 流式编码会话: 会话正在拆除, 丢弃编码器不再向设备补发音频。
        // 必须经 encodeExecutor 串行处理, 避免与在途的 write/finish 并发操作编码器。
        runOnEncode {
            ttsEncodeSession?.abort()
            ttsEncodeSession = null
        }
    }

    /* ---------------------------------------- *
     * 云端结果 → SDK（AIChatCallback 桥接）
     * ---------------------------------------- */

    /**
     * 回调发起方是否仍是当前会话的 [ChatClient]
     *
     * 会话拆除（[releaseCloudResources]）会把 [aiChatClient] 置空，此后所有回调一律丢弃。
     */
    private fun isCurrentClient(client: ChatClient): Boolean = aiChatClient === client

    /**
     * 生成某次会话的云端回调
     *
     * **必须按会话实例化**：回调由 [ChatClient] 经 `postToMain` 投递，旧客户端被
     * [releaseCloudResources] 释放后，它已经排进主线程队列的回调仍会执行。若共用一个类级对象，
     * 这些迟到回调会拿**旧轮次**的结果去收尾新会话 —— SDK 侧按 sessionID 判活拦不住（两边会话号相同，
     * 见 [onAsrResult] 的注释），一次迟到的 onStop/onAnswer 就能把刚建立的新会话报错关掉、或把设备
     * 从 PROCESSING 打回 WAITING。故每个回调首行都用 [isCurrentClient] 校验发起方。
     */
    private fun newClientCallback(owner: ChatClient): OnChatClientCallback = object : OnChatClientCallback {
        override fun onStart() {
            if (!isCurrentClient(owner)) return
            JL_Log.d(TAG, "onClientStart", "")
        }

        override fun onAsrText(text: String, isFinal: Boolean) {
            if (!isCurrentClient(owner)) return
            if (!isFinal) return
            val config = sessionConfig ?: return
            val cb = cloudCallback ?: return
            if (text.isBlank()) {
                // 空识别也要发 START: ChatClient 会为它播一句兜底话术("没听清")并下发设备, 而设备的
                // 等待看门狗(AIChatConfig.timeout, 实测 5s)只有收到「云端处理中」才会取消 —— 不发的话
                // 兜底话术还没合成完, 设备就 ExitAIChatMode(REASON_TIMEOUT) 把整段会话踢掉。
                // 结束由 handleClientRoundEnd 成对发 END(兜底话术也走同一条收尾路径)。
                notifyCloudProcessingStart()
                return
            }
            if (config.isNeedSendAsrText) {
                cb.onAsrResult(
                    AsrResult()
                        // 会话ID必须与设备下发的 AIChatConfig.sessionID 一致：SDK 据此丢弃跨会话
                        // 迟到的结果（上一会话的识别/应答/收尾跑到新会话里）
                        .setSessionID(config.sessionID)
                        .setTurnID(currentTurnId())
                        .setLanguage(CHAT_LANGUAGE)
                        .setAsrText(text)
                )
            }
            // 这里不再发 START: 识别文本送出后云端才开始跑 LLM, 「云端处理中」改由 onLlmStageStart
            // 发出 —— 与 LLM 段一一对应, 不会像从前那样被后面的 FC 段叠成重复 START
        }

        override fun onAnswerDelta(text: String) {
            // 应答文本以 onAnswer 整段下发，避免增量小包刷大数据通道
        }

        override fun onAnswer(result: ChatLlmResult) {
            if (!isCurrentClient(owner)) return
            val config = sessionConfig ?: return
            val cb = cloudCallback ?: return
            val content = result.content
            // 应答(或兜底)已拿到, 同步「处理结束」; 不论是否下发应答文本都要同步 ——
            // 设备据此切回 WAITING 并重新启动等待看门狗(语音轮/图片轮同一条收尾路径)
            notifyCloudProcessingEnd()
            if (config.isNeedSendAnswerText && content.isNotBlank()) {
                cb.onAnswerResult(
                    AnswerResult()
                        // 与设备下发的会话ID一致，见 onAsrResult
                        .setSessionID(config.sessionID)
                        .setTurnID(currentTurnId())
                        .setLanguage(CHAT_LANGUAGE)
                        .setContent(content)
                        // 成功应答。失败码(非0)会让 SDK 把文本当「错误提示」下发而不是应答，而本端的
                        // 应答失败(ASR/LLM/TTS 出错)已由 ChatClient 折算成兜底话术按正常应答回上来
                        // (handleAnswerFailed，真实错误码落库在记录里)，所以这里恒为 ERR_NONE；
                        // 走到本回调的 content 也可能就是那句兜底话术，设备照常播报才是对的。
                        .setCode(ErrorCode.ERR_NONE)
                )
            }
        }

        override fun onTtsAudio(pcm: ByteArray) {
            if (!isCurrentClient(owner)) return
            // 整句完整 PCM。设备下发路径已由 onTtsAudioChunk 边收边编码下发, 这里不再重复编码 ——
            // 若在此再调一次编码, 同一句会被下发两遍。
            JL_Log.d(
                TAG, "onTtsAudio",
                "synth done. bytes=${pcm.size}, deviceDownlink=${isDeviceTtsDownlink()}"
            )
        }

        /**
         * TTS 合成分片: 边收边编码, 攒够一片即下发设备。
         *
         * 只有「需要合成 且 需要下发给设备播放」时才编码; 本机 A2DP 播放路径由 ChatClient 内部完成,
         * ChatClient 也不会为该路径回调本方法。
         */
        override fun onTtsAudioChunk(seq: Int, pcm: ByteArray) {
            if (!isCurrentClient(owner)) return
            if (!isDeviceTtsDownlink() || pcm.isEmpty()) return
            val sessionId = sessionConfig?.sessionID ?: return
            runOnEncode {
                if (released || stopping) return@runOnEncode
                val cb = cloudCallback ?: return@runOnEncode
                if (sessionConfig?.sessionID != sessionId) return@runOnEncode
                var session = ttsEncodeSession
                if (session == null || session.seq != seq) {
                    // 换句(或跨轮): 收尾上一句的编码器(冲刷其尾片), 再为这一句新建
                    session?.finish()
                    session = TtsEncodeSession(seq, sessionId) { tts -> sendTtsChunk(cb, tts) }
                    if (!session.start()) {
                        // 编码器创建失败: 本句降级为不下发, 不影响其他流程
                        ttsEncodeSession = null
                        return@runOnEncode
                    }
                    ttsEncodeSession = session
                }
                session.write(pcm)
            }
        }

        /**
         * 本句 TTS 结束: 冲刷尾片并释放编码器。
         *
         * ChatClient 保证本回调晚于该句所有 [onTtsAudioChunk], 且早于本轮 onStop, 因此
         * 「末片下发」必然先于「本轮结束」。
         */
        override fun onTtsAudioFinished(seq: Int) {
            if (!isCurrentClient(owner)) return
            runOnEncode {
                // 会话收尾中不再冲刷尾片: releaseCloudResources 已投递 abort 清理编码器
                if (released || stopping) return@runOnEncode
                val session = ttsEncodeSession ?: return@runOnEncode
                // seq 不匹配说明已是下一句的会话, 不能误收尾
                if (session.seq != seq) return@runOnEncode
                ttsEncodeSession = null
                session.finish()
            }
        }

        override fun onLlmStageStart() {
            if (!isCurrentClient(owner)) return
            // 每次调用大模型都开一段「云端处理中」(含 FC 追问轮), 与 onLlmStageEnd 成对
            notifyCloudProcessingStart()
        }

        override fun onLlmStageEnd() {
            if (!isCurrentClient(owner)) return
            notifyCloudProcessingEnd()
        }

        override fun onToolStageEnd() {
            if (!isCurrentClient(owner)) return
            // 该工具没开过段(快工具)时 notifyCloudProcessingEnd 自己会忽略
            notifyCloudProcessingEnd()
        }

        override fun onStop(code: Int, message: String?, keepConversation: Boolean) {
            if (!isCurrentClient(owner)) return
            handleClientRoundEnd(code, message, keepConversation)
        }
    }

    /* ---------------------------------------- *
     * 设备麦克风 OPUS 解码 → ChatClient PCM
     * ---------------------------------------- */

    private val decoderCallback = object : AudioCodec.OnAudioStreamCallback {
        override fun onStart(type: Int) {
        }

        override fun onStream(srcType: Int, audioType: Int, data: ByteArray) {
            if (data.isEmpty()) return
            // 解码回调线程可能与 ChatClient 状态线程不同；ChatClient.writeAudio 内部自行切 ASR 工作线程
            aiChatClient?.writeAudio(data)
        }

        override fun onStop(type: Int, result: String) {
        }

        override fun onError(type: Int, code: Int, message: String) {
            JL_Log.w(TAG, "decoderCallback", "onError code=$code, $message")
        }
    }

    /* ---------------------------------------- *
     * 内部类
     * ---------------------------------------- */

    /**
     * PendingPhotoRequest - 一次拍照请求（FC 工具 `take_photo` 等图用）
     *
     * 工具线程在 [latch] 上等，设备图片由 [deliverPhotoToRequest] 交接、命令失败由
     * [finishPhotoRequest]、会话拆除由 [releasePendingPhoto] 唤醒 —— 三条路径都只会放行一次。
     * 唤醒方与等待方用 [abandoned] 判定图片归属：为 true 表示工具已放弃等待（超时/被打断），
     * 迟到的图片应当直接丢弃（见 [deliverPhotoToRequest]）。
     */
    private class PendingPhotoRequest {
        /**
         * 等图信号（图片到达 / 命令失败 / 会话拆除 / 被动放弃时放行）
         */
        val latch = CountDownLatch(1)

        /**
         * 设备回传的图片（null 表示没拿到）
         */
        @Volatile
        var image: ImageInput? = null

        /**
         * 结果说明（失败原因，仅日志用）
         */
        @Volatile
        var error: String? = null

        /**
         * 工具线程是否已放弃等待（超时/被打断/会话拆除）
         */
        @Volatile
        var abandoned = false
    }
}
