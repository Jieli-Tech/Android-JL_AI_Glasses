package com.jieli.ai.glasses.tool.ai.doubao.tts

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.jieli.ai.glasses.GlassesApplication

import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.data.model.translation.RoleInfo
import com.jieli.ai.glasses.tool.ai.doubao.tts.model.TtsTask
import com.jieli.ai.glasses.tool.translate.codec.AudioCodec
import com.jieli.ai.glasses.tool.translate.codec.JLAV2Codec
import com.jieli.ai.glasses.tool.translate.codec.OpusCodec
import com.jieli.ai.glasses.tool.translate.player.AudioPlayer
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.ai.glasses.util.TranslateUtil
import com.jieli.ai.glasses.util.WavUtil
import com.jieli.bluetooth.bean.translation.AudioData
import com.jieli.bluetooth.bean.translation.TranslationMode
import com.jieli.bluetooth.constant.Constants
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import com.jieli.ai.glasses.data.constant.Constants as GlassesConstants

/**
 * TtsManager - TTS任务队列管理器
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 后台线程管理TTS任务队列: 合成译文→编码→BLE下发。原文WAV不再随翻译合成,
 *       改为打开记录页/播放原文时懒合成 (见 [LazySourceTtsSynthesizer])
 */
class TtsManager private constructor() {

    companion object {
        private const val TAG = "TtsManager"
        const val STATE_IDLE = 0
        const val STATE_WORKING = 1

        /** 流式编码结束的看门狗超时 (编码线程异常未回调时强制收尾) */
        private const val ENCODE_STOP_TIMEOUT_MS = 2000L

        /** 单条 TTS 任务 (译文合成) 的看门狗超时: 超时强制终止当前任务并放行队列, 防止一次卡死永久冻结整条串行 TTS 队列 */
        private const val TTS_TASK_TIMEOUT_MS = 20000L

        /**
         * 合成"无进展"看门狗: 译文合成开始后, 连续这么久既没有新的音频分片产出也没有终态回调
         * (典型: TTS 会话被服务端掐断但 onClosed/SessionFinished 都没回来, 编码看门狗无从触发),
         * 判定会话卡死 → 立即强收当前任务并兜底上抛译文文字, 不让整条翻译管线冻结。
         *
         * 该值必须小于上层译音看门狗(见 AITranslationImpl), 否则解码看门狗会抢先掐断整个会话。
         */
        private const val SYNTH_STALL_TIMEOUT_MS = 4000L

        /** 任务终态等待的轮询间隔: 分片唤醒以检测"无进展卡死", 而非一次性睡满剩余超时 */
        private const val TASK_POLL_INTERVAL_MS = 300L

        /** 队列空闲时轮询间隔: 无任务时短暂休眠复查, 替代 wait/notify, 消除 addTtsTask 的 lost-wakeup 竞态 */
        private const val IDLE_POLL_TIMEOUT_MS = 50L

        /**
         * stop() 后旧 handle 线程尚在退出时, 新任务到来等待旧线程真正结束的时长上限。
         * 防止新旧两个 HandleThread/TtsGenerator 同时持有 TTS socket
         * (火山单向流式单连接单会话, 快速并发会触发 "session number limit exceeded")
         */
        private const val OLD_THREAD_JOIN_TIMEOUT_MS = 300L

        @Volatile
        private var instance: TtsManager? = null

        fun getInstance(): TtsManager {
            return instance ?: synchronized(this) {
                instance ?: TtsManager().also { instance = it }
            }
        }
    }

    private var handleThread: HandleThread? = null
    private var stateCallback: ((Int) -> Unit)? = null
    private var workState: Int = STATE_IDLE

    /**
     * 流式下发分包阈值 (每个 AudioData 载荷攒到该字节数再上抛)
     *
     * 0 = 使用默认 AudioData#blockMtu; 可由上层注入设备端接收MTU (无 40~230 上限, 可以很大)
     */
    @Volatile
    private var streamBlockMtu: Int = 0

    fun setStreamBlockMtu(mtu: Int) {
        streamBlockMtu = mtu
    }

    fun isCreateTts(): Boolean = handleThread?.isCreateTts == true
    fun isIdleState(): Boolean = handleThread?.isIdleState ?: true

    fun setStateCallback(callback: ((Int) -> Unit)?) {
        stateCallback = callback
    }

    fun addTask(
        mac: String,
        roleInfo: RoleInfo,
        isUseA2DP: Boolean,
        result: com.jieli.bluetooth.bean.translation.TranslationResult,
        callback: OnTtsResultCallback?
    ): Boolean {
        val thread = handleThread
        if (thread == null || !thread.isWorking) {
            // stop() 后旧线程正在退出, 但其 TTS socket 可能尚未完全关闭; 若立刻新建线程会短暂存在两个
            // HandleThread/TtsGenerator → 两个并发 TTS 会话 → 服务端按会话上限拒绝新会话 (session number limit exceeded)
            if (thread != null && thread.isAlive) {
                try {
                    thread.join(OLD_THREAD_JOIN_TIMEOUT_MS)
                } catch (_: InterruptedException) {
                }
            }
            JL_Log.d(TAG, "addTask", "create handle thread")
            handleThread = HandleThread(this::postWorkState)
            handleThread?.start()
        }
        val ret =
            handleThread?.addTtsTask(TtsTask(mac, roleInfo, isUseA2DP, result, callback)) ?: false
        if (ret) {
            postWorkState(STATE_WORKING)
        }
        return ret
    }

    fun stop() {
        JL_Log.d(TAG, "stop", "stop tts thread")
        handleThread?.let {
            if (it.isWorking) it.stopThread()
            postWorkState(STATE_IDLE)
        }
        handleThread = null
    }

    /**
     * 清空待播任务并停止当前 TTS
     *
     * 切换翻译模式/退出翻译时调用, 避免上一模式的语音继续播到新界面。
     * 与 [stop] 的区别: 保留处理线程, 后续任务不必重建线程/等旧线程退出。
     */
    fun clearPendingTasks() {
        val thread = handleThread ?: return
        thread.clearPendingTasks()
        postWorkState(STATE_IDLE)
    }

    private fun postWorkState(state: Int) {
        if (workState != state) {
            workState = state
            stateCallback?.invoke(workState)
        }
    }

    // ============================================================
    // HandleThread - 后台TTS处理线程
    // ============================================================

    private inner class HandleThread(
        private val stateCallback: (Int) -> Unit
    ) : Thread("tts_handle_thread") {

        private val ttsGenerator = TtsGenerator()
        private val taskQueue = LinkedBlockingQueue<TtsTask>()
        private val uiHandler = Handler(Looper.getMainLooper())

        /**
         * 流式播放器 (本地 A2DP/外放播报; 与 handle 线程同生命周期, 任务间串行播放)
         */
        private val streamPlayer = TtsStreamPlayer().apply {
            preemptHook = { AudioPlayer.getInstance().stop() }
            onPlayCompleted = {
                JL_Log.i(TAG, "streamPlayer", "local TTS playback completed.")
            }
        }

        /**
         * 进行中的流式编码会话 (线程销毁时中止)
         */
        @Volatile
        private var activeEncodeSession: StreamEncodeSession? = null

        @Volatile
        var isWorking: Boolean = false
            private set

        @Volatile
        var isCreateTts: Boolean = false
            private set

        @Volatile
        var isIdleState: Boolean = true
            private set

        private var isQueueEmpty: Boolean = true
        private var result: Int = -1
        private var threadState: Int = STATE_IDLE

        /** 当前任务是否已到达终态 (finishTtsTask / callbackTtsError / 看门狗强制收尾); 跨线程访问需 volatile */
        @Volatile
        private var taskCompleted: Boolean = false

        /** 当前任务译文侧是否已回调 onStop (finalizeDest 执行后为 true); 跨线程访问需 volatile */
        @Volatile
        private var destFinalized: Boolean = false

        /** 当前任务第二段终态(带文件的 onStop / finishTtsTask)是否已投递; 保证同一任务只落库一次, 防止重复合并 */
        @Volatile
        private var finishDelivered: Boolean = false

        /** 最近一次合成进展时刻(收到 TTS 分片/终态即刷新), 供任务看门狗检测"无进展卡死" */
        @Volatile
        private var lastSynthProgressMs: Long = 0L

        /** 正在处理的任务 (出队即记录, 供 stop 冲刷/看门狗兜底定位) */
        @Volatile
        private var currentTask: TtsTask? = null

        /** 任务终态等待锁: 串行 worker 阻塞等待当前任务完成, 由终态回调唤醒 (有界等待, 见 [waitTaskTermination]) */
        private val taskCompletion = Object()

        override fun start() {
            isWorking = true
            super.start()
        }

        override fun run() {
            try {
                while (isWorking) {
                    // 用带超时的 poll 轮询队列: 无任务时短暂休眠复查, 彻底规避 wait/notify 的 lost-wakeup
                    val task = taskQueue.poll(IDLE_POLL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    if (task != null) {
                        currentTask = task
                        isQueueEmpty = false
                        isIdleState = false
                        postThreadState(STATE_WORKING)
                        handleTtsTask(task)
                        currentTask = null
                        isQueueEmpty = taskQueue.isEmpty()
                        isIdleState = isQueueEmpty && !isCreateTts
                        if (isIdleState) postThreadState(STATE_IDLE)
                        continue
                    }
                    // 队列空: 更新空闲状态 (供 MachineTranslation AST onStop / TTS 空闲落库判断)
                    isQueueEmpty = taskQueue.isEmpty()
                    isIdleState = isQueueEmpty && !isCreateTts
                    if (isIdleState) postThreadState(STATE_IDLE)
                }
            } catch (_: InterruptedException) {
                // 线程被中断 → 退出
            } finally {
                taskQueue.clear()
                currentTask = null
                isQueueEmpty = true
                isIdleState = true
                isWorking = false
                streamPlayer.stop()
                activeEncodeSession?.abort()
                activeEncodeSession = null
                uiHandler.removeCallbacksAndMessages(null)
            }
        }

        fun stopThread() {
            taskQueue.clear()
            isWorking = false
            // 若 worker 正阻塞在当前任务的有界等待上, 唤醒它感知 isWorking=false 并退出
            wakeTaskWait()
        }

        fun addTtsTask(task: TtsTask): Boolean {
            if (!isWorking) return false
            // 工作线程用 poll(timeout) 轮询队列, 入队后无需手动唤醒, 由超时轮询自然取出
            return try {
                taskQueue.put(task)
                true
            } catch (_: InterruptedException) {
                false
            }
        }

        /**
         * 清空待播任务并中止当前任务 (线程保留)
         *
         * 切模式时旧模式的语音不能再播: 只清队列不够, 当前任务可能正卡在合成/编码/本地播报,
         * 必须连同 TTS 连接、编码会话、播放器一起停掉。
         */
        fun clearPendingTasks() {
            taskQueue.clear()
            ttsGenerator.forceStop()
            activeEncodeSession?.abort()
            activeEncodeSession = null
            streamPlayer.stop()
            // 唤醒阻塞在 waitTaskTermination 的 worker, 让它放弃当前任务 (队列已空 → 转为空闲)
            if (!taskCompleted) {
                taskCompleted = true
                signalTaskCompleted()
            }
        }

        // ---- Thread Control ----

        private fun postThreadState(state: Int) {
            if (this.threadState != state) {
                this.threadState = state
                stateCallback(state)
            }
        }

        // ---- Task Processing ----
        // 只合成译文（用于BLE下发/播报）；原文 WAV 由记录页懒合成，不再占用串行队列

        private fun handleTtsTask(task: TtsTask) {
            result = -1
            taskCompleted = false
            destFinalized = false
            finishDelivered = false
            lastSynthProgressMs = SystemClock.uptimeMillis()
            isCreateTts = true
            val filePaths = mutableListOf<String>()
            try {
                synthesizedDestText(task, filePaths)
                if (!taskCompleted) {
                    waitTaskTermination(task, filePaths)
                }
            } catch (t: Throwable) {
                JL_Log.w(TAG, "handleTtsTask", "exception: ${t.message}")
                if (!taskCompleted) {
                    taskCompleted = true
                    callbackTtsError(
                        task, ErrorCode.SUB_ERR_OP_FAILED,
                        "TTS task exception: ${t.message}", filePaths
                    )
                }
            } finally {
                isCreateTts = false
            }
        }

        /**
         * 有界等待当前任务到达终态:
         *
         * 正常由 [finishTtsTask] / [callbackTtsError] 通过 [signalTaskCompleted] 唤醒;
         * 若一次合成/编码异常导致终态回调丢失, 在 [TTS_TASK_TIMEOUT_MS] 后由看门狗 [abortTask] 强制收尾,
         * 保证串行 TTS 队列不会被单次卡死的任务永久冻结。
         */
        private fun waitTaskTermination(task: TtsTask, filePaths: MutableList<String>) {
            val deadline = SystemClock.uptimeMillis() + TTS_TASK_TIMEOUT_MS
            var abortReason = ""
            synchronized(taskCompletion) {
                while (!taskCompleted && isWorking) {
                    val now = SystemClock.uptimeMillis()
                    if (now >= deadline) {
                        abortReason = "task watchdog timeout"
                        break
                    }
                    // 无进展卡死: 合成开始后连续 SYNTH_STALL_TIMEOUT_MS 既无音频分片也无终态
                    // (TTS 会话被服务端静默掐断等场景) → 不等总超时, 立即强收并兜底上抛译文文字
                    if (now - lastSynthProgressMs >= SYNTH_STALL_TIMEOUT_MS) {
                        abortReason = "synth stall timeout"
                        break
                    }
                    try {
                        (taskCompletion as Object).wait(
                            minOf(TASK_POLL_INTERVAL_MS, deadline - now).coerceAtLeast(1L)
                        )
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
            if (!taskCompleted && isWorking) {
                JL_Log.w(TAG, "handleTtsTask", "$abortReason, abort current task.")
                abortTask(task, filePaths)
            }
        }

        /** 记录一次合成进展 (收到 TTS 分片或终态时调用), 用于喂「无进展卡死」看门狗 */
        private fun touchSynthProgress() {
            lastSynthProgressMs = SystemClock.uptimeMillis()
        }

        /** 任务终态信号: 通知正在 [waitTaskTermination] 等待的工作线程 */
        private fun signalTaskCompleted() {
            synchronized(taskCompletion) {
                taskCompleted = true
                (taskCompletion as Object).notifyAll()
            }
        }

        /** 仅唤醒任务等待 (停止线程时使用, 不置终态标志, 让等待方自行感知 isWorking=false) */
        private fun wakeTaskWait() {
            synchronized(taskCompletion) {
                (taskCompletion as Object).notifyAll()
            }
        }

        /**
         * 看门狗超时强制收尾当前任务: 终止仍在进行的合成/编码/本地播放,
         * 再按译文侧是否已上抛补一次终态回调, 确保翻译管线不悬挂、队列可继续处理后续任务
         */
        private fun abortTask(task: TtsTask, filePaths: MutableList<String>) {
            if (taskCompleted) return
            taskCompleted = true
            // 终止进行中的资源; forceStop 会置 STOP 态, 迟到的合成回调被 callbackFinish 拦截, 不会二次走收尾逻辑
            ttsGenerator.forceStop()
            activeEncodeSession?.abort()
            activeEncodeSession = null
            streamPlayer.stop()
            if (!destFinalized) {
                // 译文文字已由翻译引擎产出 → 兜底上抛第一段(纯文本)落库, 防止卡死超时把整句文字丢掉
                destFinalized = true
                task.translationResult.translationTTSData = null
                callbackTtsSuccess(task, emptyList())
                // 有已生成文件再补第二段(带文件), 否则仅放行队列
                if (filePaths.isNotEmpty()) {
                    finishTtsTask(task, filePaths)
                } else {
                    signalTaskCompleted()
                }
            } else if (filePaths.isNotEmpty()) {
                // 译文已上抛且已产生文件 (译文 WAV) → 补一次带文件的 onStop, 让记录正常落库
                finishTtsTask(task, filePaths)
            } else {
                // 译文已上抛、无文件可补 → 仅放行队列, 避免重复回调
                signalTaskCompleted()
            }
        }

        // ---- TTS Synthesis: 译文 (流式边合成边播放/编码) ----

        private fun synthesizedDestText(task: TtsTask, filePaths: MutableList<String>) {
            val destLanguage = task.translationResult.destLanguage
            val destText = task.translationResult.translationText

            val request = task.buildTtsRequest(destLanguage, destText)
            if (request == null) {
                callbackTtsError(task, ErrorCode.SUB_ERR_PARAMETER, "No TTS Task.", filePaths)
                return
            }

            val isLocalPlay = task.isUseA2DP || task.roleInfo.isUseSpeaker()
            val isBroadcastMode = task.roleInfo.translationMode != TranslationMode.MODE_AUDIO_TRANSLATION
            JL_Log.d(
                TAG, "synthesizedDestText",
                "isUseA2DP=${task.isUseA2DP}, isUseSpeak=${task.roleInfo.isUseSpeaker()}, isLocalPlay=$isLocalPlay"
            )

            // 本地播报: 整段作为一个 Sentence 流式送入播放器 (首片即播, 边合成边播)
            val sentence = if (isLocalPlay && isBroadcastMode) Sentence() else null
            sentence?.let { s ->
                streamPlayer.useSpeaker = task.roleInfo.isUseSpeaker()
                streamPlayer.enqueue(s)
            }

            // 下发设备: 流式编码 (PCM 分片 → OPUS/JLA_V2) + 按分包阈值 (默认 blockMtu / 注入的设备接收MTU) 攒包上抛
            val encodeSession: StreamEncodeSession? = if (!isLocalPlay) {
                StreamEncodeSession(task, resolveEncodeBlockMtu(task)).also {
                    activeEncodeSession = it
                }
            } else null

            // 译文段收尾: 先即时上屏(无音频文件), 再直接收尾释放串行队列。
            // 原文 WAV 改为打开记录页时懒合成(见 LazySourceTtsSynthesizer): 原先每句都要额外跑一次
            // 原文 TTS(只存档、不播报), 而队列是串行的, 它会把下一句的译文合成与播报整段推后 ——
            // 同声传译的延迟随句数累积, 句长时尤其明显。
            // destFinalized 使用成员字段, 供任务级看门狗判断译文侧是否已上抛 (见 handleTtsTask / abortTask)
            val finalizeDest = Runnable {
                if (destFinalized || taskCompleted) return@Runnable
                destFinalized = true
                activeEncodeSession = null
                // 流式音频包已逐包经 onAudioData 上抛, 这里置空避免 SDK 再收到整块大包
                task.translationResult.translationTTSData = null
                uiHandler.post {
                    if (taskCompleted) return@post
                    callbackTtsSuccess(task, emptyList())
                    finishTtsTask(task, filePaths)
                }
            }
            encodeSession?.onFinished = { finalizeDest.run() }
            encodeSession?.onFailed = { code, msg ->
                JL_Log.w(TAG, "synthesizedDestText", "encode failed. code=$code, $msg")
                finalizeDest.run()
            }
            encodeSession?.start()

            ttsGenerator.start(request) { stateResult ->
                if (taskCompleted) return@start
                when (stateResult.state) {
                    StateResult.STATE_WORKING -> {
                        touchSynthProgress()
                        // 分片: 边收边喂播放器/编码器 (首片即播/即编码)
                        val pcmData = stateResult.data ?: return@start
                        if (pcmData.isEmpty()) return@start
                        if (sentence != null) {
                            sentence.putChunk(pcmData)
                        } else {
                            encodeSession?.write(pcmData)
                        }
                    }

                    StateResult.STATE_STOP -> {
                        touchSynthProgress()
                        val isSuccess = stateResult.isSuccess()
                        val fullPcm = stateResult.data
                        if (isSuccess && fullPcm != null && fullPcm.isNotEmpty()) {
                            // 用完整 PCM 保存译文 WAV (记录回放/落库)
                            val id = task.translationResult.id
                            val dirPath = FileUtil.createFunctionFolder(
                                GlassesApplication.application, task.mac,
                                GlassesConstants.DIR_TRANSLATION,
                            )
                            if (dirPath.isEmpty()) {
                                //目录解析不出来时不能拼路径: dirPath 为空拼出的是根目录下的绝对路径,
                                //写失败只会被下面的 else 记一行警告, 译文 WAV 就悄悄丢了
                                JL_Log.w(
                                    TAG, "synthesizedDestText",
                                    "translation dir is unavailable, skip saving dest wav."
                                )
                            } else {
                                val filename = "tts_dest_${id}_${TranslateUtil.dateString}"
                                val wavFilePath = "$dirPath${File.separator}$filename.wav"
                                if (WavUtil.pcmToWav(fullPcm, wavFilePath)) {
                                    filePaths.add(wavFilePath)
                                } else {
                                    JL_Log.w(TAG, "synthesizedDestText", "Failed to save wav file. $wavFilePath")
                                }
                            }
                        }
                        if (encodeSession != null) {
                            // 下发设备: 结束编码 (内部 flush 末包), onFinished 后继续原文
                            encodeSession.finish()
                        } else {
                            // 本地播报/纯记录: 立即收尾, 播放器在后台异步播完
                            sentence?.finish(isSuccess && fullPcm != null && fullPcm.isNotEmpty())
                            finalizeDest.run()
                        }
                    }
                }
            }
        }

        /**
         * 解析流式下发分包阈值
         *
         * 优先取外部注入的设备端接收MTU [TtsManager.setStreamBlockMtu]
         * 未注入 (<=0) 时回退默认 AudioData#blockMtu (OPUS/PCM=200, JLA_V2=210)
         */
        private fun resolveEncodeBlockMtu(task: TtsTask): Int {
            val injected = this@TtsManager.streamBlockMtu
            return if (injected > 0) {
                injected
            } else {
                task.translationResult.translationTTSData?.blockMtu ?: 200
            }
        }

        // ---- Streaming Encode Session ----

        /**
         * 流式编码会话
         *
         * 承接 TTS PCM 分片 → [AudioCodec] 流式编码 → 编码字节按分包阈值 [batchSize] 攒包后回调
         * [OnTtsResultCallback.onAudioData] (末包除外, 不足阈值保留; [finish] 后 flush 为末包)。
         * 每个 [AudioData] 保留默认 blockMtu (OPUS=200/JLA=210), 由 SDK 按 blockMtu 拆空包下发。
         *
         * 生命周期: [start] → [write](N次) → [finish] → 编码线程回调 onStop → flush 末包 → [onFinished]
         */
        private inner class StreamEncodeSession(
            private val task: TtsTask,
            private val batchSize: Int
        ) {
            private val source: Int
            private val type: Int
            val codec: AudioCodec

            /** 缓冲锁 (编码回调线程写 / finish 读) */
            private val lock = Object()

            /** 未达阈值的编码字节缓冲 */
            private val buffer = ByteArrayOutputStream()

            /** 是否还在接收 PCM 分片 */
            @Volatile
            private var feeding: Boolean = false

            /** 是否已结束 (onStop/onError/abort 后置 true) */
            @Volatile
            private var finished: Boolean = false

            /**
             * 编码结束停滞看门狗
             *
             * finish() 后若编码线程既无新帧产出也未回调 onStop, 延时强制收尾, 防止 handle 线程永久阻塞;
             * 每次 [append] (finish 后仍有编码帧产出 = 正常 drain) 会重新计时, 避免正常的慢速 flush 被误中断
             */
            private val stallWatchdog = Runnable { onEncodeFinished() }

            /** 编码线程 flush 结束回调 (收尾: flush 末包 → 继续原文) */
            var onFinished: (() -> Unit)? = null

            /** 编码失败回调 */
            var onFailed: ((Int, String) -> Unit)? = null

            init {
                val ttsData = task.translationResult.translationTTSData
                // 与旧全量编码一致: 仅 JLA_V2 走 JLA 编码, 其余 (OPUS/PCM/未知) 一律编码为 OPUS
                type = if (ttsData?.type == Constants.AUDIO_TYPE_JLA_V2) {
                    Constants.AUDIO_TYPE_JLA_V2
                } else {
                    Constants.AUDIO_TYPE_OPUS
                }
                source = ttsData?.source ?: AudioData.SOURCE_PHONE_MIC
                codec = when (type) {
                    Constants.AUDIO_TYPE_JLA_V2 -> JLAV2Codec()
                    else -> OpusCodec()
                }
            }

            fun start() {
                if (finished) return
                feeding = true
                codec.startEncodeStream(object : AudioCodec.OnEncodeStreamCallback {
                    override fun onStart(type: Int) {}

                    override fun onEncodeStream(type: Int, data: ByteArray) {
                        if (data.isNotEmpty()) append(data)
                    }

                    override fun onStop(type: Int, result: String) {
                        JL_Log.d(TAG, "StreamEncodeSession", "encode onStop. result: $result")
                        onEncodeFinished()
                    }

                    override fun onError(type: Int, code: Int, message: String) {
                        JL_Log.w(TAG, "StreamEncodeSession", "encode onError. code=$code, $message")
                        onEncodeFailed(code, message)
                    }
                })
            }

            /** 写入 PCM 分片 (边合成边编码) */
            fun write(pcm: ByteArray) {
                if (pcm.isEmpty() || !feeding || finished) return
                codec.writePcmData(pcm)
            }

            /**
             * TTS 合成结束: 结束编码, 等编码线程 flush 后回调 [onFinished]
             *
             * 停滞看门狗只在「无任何编码帧产出」时强制收尾 (见 [stallWatchdog])
             */
            fun finish() {
                if (finished) return
                feeding = false
                codec.stopEncodeStream()
                armStallWatchdog()
            }

            /** 中止 (线程销毁/打断): 直接丢弃, 不回调 */
            fun abort() {
                if (finished) return
                finished = true
                feeding = false
                disarmStallWatchdog()
                onFinished = null
                onFailed = null
                releaseCodec()
            }

            // ---- Internal ----

            /** 编码输出累积, 满 [batchSize] 即分包上抛 (剩余不足阈值保留在缓冲) */
            private fun append(data: ByteArray) {
                if (finished) return
                // 编码仍在产出 → 刷新任务级"无进展卡死"看门狗 (覆盖末尾 drain 慢、无新 PCM 进编码的场景)
                touchSynthProgress()
                val packets = mutableListOf<AudioData>()
                synchronized(lock) {
                    buffer.write(data)
                    val buf = buffer.toByteArray()
                    buffer.reset()
                    var offset = 0
                    while (buf.size - offset >= batchSize) {
                        packets.add(
                            AudioData(source, type, buf.copyOfRange(offset, offset + batchSize))
                        )
                        offset += batchSize
                    }
                    if (offset < buf.size) buffer.write(buf, offset, buf.size - offset)
                }
                packets.forEach { packet ->
                    // 统一投递主线程回调 (SDK 下发 + 上层状态), 避免阻塞编码线程
                    uiHandler.post { task.callback?.onAudioData(task.translationResult, packet) }
                }
                // finish() 后仍在产出编码帧 → 属于正常的末尾 drain, 重置停滞看门狗, 避免误中断
                if (!feeding) armStallWatchdog()
            }

            /** flush 剩余字节为末包 (不足阈值也发) */
            private fun flushLast() {
                val tail: ByteArray = synchronized(lock) {
                    val t = buffer.toByteArray()
                    buffer.reset()
                    t
                }
                if (tail.isNotEmpty()) {
                    val packet = AudioData(source, type, tail)
                    uiHandler.post { task.callback?.onAudioData(task.translationResult, packet) }
                }
            }

            // ---- Stall Watchdog ----

            /** 重新计时停滞看门狗 (只有 finish() 后未收到新帧才会真正触发) */
            private fun armStallWatchdog() {
                uiHandler.removeCallbacks(stallWatchdog)
                uiHandler.postDelayed(stallWatchdog, ENCODE_STOP_TIMEOUT_MS)
            }

            private fun disarmStallWatchdog() {
                uiHandler.removeCallbacks(stallWatchdog)
            }

            private fun onEncodeFinished() {
                if (finished) return
                finished = true
                feeding = false
                disarmStallWatchdog()
                flushLast()
                releaseCodec()
                onFinished?.invoke()
            }

            private fun onEncodeFailed(code: Int, message: String) {
                if (finished) return
                finished = true
                feeding = false
                disarmStallWatchdog()
                releaseCodec()
                onFailed?.invoke(code, message)
            }

            private fun releaseCodec() {
                try {
                    codec.stopEncodeStream()
                } catch (_: Exception) {
                }
                try {
                    codec.release()
                } catch (_: Exception) {
                }
            }
        }

        // ---- Callbacks ----

        private fun callbackTtsError(
            task: TtsTask, code: Int, message: String,
            filePaths: List<String>
        ) {
            JL_Log.w(TAG, "callbackTtsError", "code: ${CommonUtil.formatInt(code)}, $message")
            val callback = task.callback
            if (callback != null) {
                uiHandler.post { callback.onError(task.translationResult, code, message) }
            }
            if (filePaths.isNotEmpty()) { //清除临时生成的文件
                for (filePath in filePaths) {
                    FileUtil.deleteFile(File(filePath))
                }
            }
            result = code
            signalTaskCompleted()
        }

        private fun callbackTtsSuccess(task: TtsTask, filePaths: List<String>) {
            uiHandler.post {
                JL_Log.d(
                    TAG, "callbackTtsSuccess",
                    "src: ${task.translationResult.nlpText}, dest: ${task.translationResult.translationText}"
                )
            }
            val callback = task.callback
            if (callback != null) {
                val paths = if (filePaths.isNotEmpty()) filePaths.toTypedArray() else null
                uiHandler.post { callback.onStop(task.translationResult, paths) }
            }
            if (!filePaths.isEmpty()) {
                result = 0
            }
        }

        /**
         * 任务最终收尾: 回调 onStop (含文件路径) 并确保解锁 handle 线程
         *
         * 同一任务仅允许收尾一次 (finishDelivered 幂等): 防止合成终态/看门狗多次触发
         * 导致第二段(带文件)回调重复 → 翻译记录被重复合并。
         * 即使未生成任何音频文件 (如全链路失败) 也解锁, 防止任务永久阻塞
         */
        private fun finishTtsTask(task: TtsTask, filePaths: List<String>) {
            if (finishDelivered) return
            finishDelivered = true
            callbackTtsSuccess(task, filePaths)
            if (result == -1) {
                result = 0
            }
            signalTaskCompleted()
        }
    }
}
