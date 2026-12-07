package com.jieli.ai.glasses.tool.record.task

import com.jieli.ai.glasses.tool.ai.doubao.recognition.model.TranscribeAudioParam
import com.jieli.ai.glasses.tool.record.bean.RecordInfo
import com.jieli.ai.glasses.tool.record.bean.SubtitleInfoList
import com.jieli.ai.glasses.tool.record.constant.SubtitleTranslateLanguage
import com.jieli.ai.glasses.tool.record.impl.AIRecordRecognitionCallBack
import com.jieli.ai.glasses.tool.record.impl.AIRecordRecognitionImpl
import com.jieli.ai.glasses.tool.record.impl.AIRecordTranslateCallBack
import com.jieli.ai.glasses.tool.record.impl.AIRecordTranslateImpl
import com.jieli.ai.glasses.tool.record.manager.RecordFileManager
import com.jieli.ai.glasses.tool.record.uitl.SubtitleUtil
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.JL_Log
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 转写音频任务
 *
 * 封装单个录音文件的完整转写流程（可提交到线程池执行）：
 * - Step1 语音识别（ASR）：通过 [AIRecordRecognitionImpl] 流式识别
 * - Step2 结果处理：识别 JSON 已在识别层解析成字幕列表
 * - Step3 翻译（可选）：将字幕内容翻译为目标语言
 * - Step4 状态持久化：保存字幕文件 + 更新识别状态
 *
 * 一条有效字幕都没有（静音 / 全程没说话）时不走 Step3/4，改走 [clearTranscription]：删掉字幕文件、
 * 把记录还原成「未转写」，并回调 [TranscribeTaskCallback.onNoSpeech]。
 *
 * 使用方式：
 * ```
 * val task = TranscribeAudioTask(recordInfo, param)
 * task.setApiKey("xxx")
 * task.execute(callback)   // 异步执行
 * // 或
 * executor.submit(task)    // 作为 Runnable 提交
 * ```
 *
 * @author zhanghuanming
 * @create 2026/8/12 20:28
 */
class TranscribeAudioTask(
    val recordInfo: RecordInfo,
    val transcribeParam: TranscribeAudioParam
) : Runnable {

    companion object {

        private const val TAG = "TranscribeAudioTask"

        private const val ASR_TIMEOUT_SECONDS = 120L

        /**
         * 收尾线程（全局共享，不随任务销毁）
         *
         * 收尾要按身份读回当前记录、把 transcribeResultCode 写回去、还会删字幕文件 —— 而 ASR 的结果
         * 回调是 `AudioStreamRecognition` 用 `uiHandler` 投到主线程的（`parseResultJson` /
         * `callbackStop`），翻译回调又来自网络线程。两条回调链的线程都不可控，收尾一律搬到这条线程：
         * 既不让主线程为查库/写文件卡住，也不受回调线程影响。
         *
         * 单线程：转写任务在 `AIRecordManager` 的 worker 上本就串行，同一时刻只有一个收尾在跑。
         * 全局一份而不是每个任务建一个 —— 任务是**一次性**的，建了不关就是每次转写漏一个线程。
         */
        private val finishExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
            Thread(r, "TranscribeAudioTask-Finish")
        }
    }

    private var apiKey: String? = null

    private val recordFileManager = RecordFileManager.getInstance()

    private var recognition: AIRecordRecognitionImpl? = null

    private var taskId = 0

    private val cancelled = AtomicBoolean(false)

    private var completionLatch: CountDownLatch? = null

    /** 翻译任务（用于取消） */
    @Volatile
    private var translateImpl: AIRecordTranslateImpl? = null

    @Volatile
    private var translateTaskId = 0

    @Volatile
    private var finalSubtitleList: SubtitleInfoList? = null

    val isCancelled: Boolean
        get() = cancelled.get()

    /**
     * 本次转写的结局；任务还没收尾时为 `null`
     *
     * 任务自己的回调传的是 null（收尾一律由 [com.jieli.ai.glasses.tool.record.AIRecordManager.executeJob]
     * 分流），结局得留在这里供它反推。**不能用「字幕列表是否为空」反推** —— ASR 中途报错时列表里
     * 可能已经有半截结果，那同样是失败，说成「转写成功」就会跳进一个空字幕的详情页。
     */
    @Volatile
    var outcome: Outcome? = null
        private set

    fun setApiKey(apiKey: String?) {
        this.apiKey = apiKey
    }

    override fun run() {
        execute(null)
    }

    /**
     * 异步执行转写任务
     */
    fun execute(callback: TranscribeTaskCallback?) {
        if (apiKey.isNullOrEmpty()) {
            notifyError(callback, ErrorCode.SUB_ERR_PARAMETER, "API Key is empty.")
            return
        }
        val audioFile = recordInfo.audioFile
        if (audioFile == null || !audioFile.exists()) {
            notifyError(callback, ErrorCode.SUB_ERR_PARAMETER, "Audio file not found.")
            return
        }

        cancelled.set(false)
        completionLatch = CountDownLatch(1)
        finalSubtitleList = null

        JL_Log.i(
            TAG, "execute",
            "转写任务开始: ${recordInfo.displayName} translate=${transcribeParam.isTranslateEnabled}"
        )

        startAsrRecognition(audioFile, transcribeParam.sourceLanguage, callback)
    }

    /**
     * 取消任务
     */
    fun cancel() {
        cancelled.set(true)
        if (taskId > 0) {
            recognition?.cancelRecognition(taskId)
        }
        // 取消翻译任务（若已启动）
        if (translateTaskId > 0) {
            translateImpl?.cancelTranslate(translateTaskId)
        }
        completionLatch?.countDown()
    }

    /**
     * 阻塞当前线程直到任务完成
     */
    fun await(): Boolean {
        val latch = completionLatch ?: return false
        return try {
            latch.await(ASR_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            false
        }
    }

    fun getFinalSubtitleList(): SubtitleInfoList? {
        if (completionLatch != null) await()
        return finalSubtitleList
    }

    /* ---------------------------------------- *
     * Step1: ASR 识别
     * ---------------------------------------- */

    /**
     * 把收尾动作排到 [finishExecutor] 执行
     *
     * 收尾里既有写库也有放行 [completionLatch]，**必须同一个线程按顺序做完**：`executeJob`
     * 一被放行就会去读列表，写库还没落完的话刷出来的仍是旧状态（这正是「转写成功但状态不变」
     * 的另一半原因）。
     */
    private fun finish(block: () -> Unit) {
        finishExecutor.execute(block)
    }

    private fun startAsrRecognition(
        audioFile: File,
        sourceLanguage: String?,
        callback: TranscribeTaskCallback?
    ) {
        val impl = AIRecordRecognitionImpl()
        recognition = impl
        impl.setApiKey(apiKey)
        // auto 对应的语言代码为 null
        val targetLanguage = if (sourceLanguage == "auto") null else sourceLanguage
        impl.startRecognition(
            audioFile.absolutePath,
            targetLanguage,
            object : AIRecordRecognitionCallBack {

                override fun onStart(taskId: Int) {
                    this@TranscribeAudioTask.taskId = taskId
                }

                override fun onRecognitionResult(taskId: Int, result: String) {
                }

                override fun onRecognitionSubtitleList(
                    taskId: Int,
                    subtitleList: SubtitleInfoList
                ) {
                    finalSubtitleList = subtitleList
                }

                override fun onRecognitionError(taskId: Int, code: Int, message: String?) {
                    JL_Log.e(TAG, "onRecognitionError", "ASR 失败: code=$code $message")
                    finish {
                        if (!cancelled.get()) {
                            notifyError(callback, code, message)
                        }
                        completionLatch?.countDown()
                    }
                }

                override fun onRecognitionCompleted(taskId: Int, code: Int, message: String?) {
                    finish {
                        if (cancelled.get()) {
                            completionLatch?.countDown()
                            return@finish
                        }
                        if (code != ErrorCode.ERR_NONE) {
                            notifyError(callback, code, message)
                            completionLatch?.countDown()
                            return@finish
                        }
                        // Step2+3+4: 处理结果 → 翻译 → 持久化
                        onAsrCompleted(callback)
                    }
                }
            }
        )
    }

    /* ---------------------------------------- *
     * Step2+3+4: 结果处理 → 翻译 → 持久化
     * ---------------------------------------- */

    private fun onAsrCompleted(callback: TranscribeTaskCallback?) {
        // Step2: 字幕列表（已由识别层解析成统一格式）
        // 识别层没回调过字幕列表（ASR 中途没给出终态包）时按「一条都没有」处理
        val subtitleList = finalSubtitleList ?: SubtitleInfoList()

        // 静音 / 没识别到说话人：一条有效字幕都没有。**绝不能按「转写成功」收尾** —— 那会写一个空字幕
        // 文件、把记录标成已转写，界面上就是「转写成功」+ 一片空白。现场 2026-10-16：静音录音的 ASR 回
        // {"audio_info":{...},"result":{"text":""}}（既无 utterances、text 也是空串），解析出一条
        // content="" 的字幕，于是整条转写被判成成功。
        if (subtitleList.subtitleList.isEmpty()) {
            finish {
                if (!cancelled.get()) {
                    clearTranscription(callback)
                }
                completionLatch?.countDown()
            }
            return
        }

        // Step3: 翻译（可选）
        val needTranslate = transcribeParam.isTranslateEnabled &&
                !transcribeParam.targetLanguage.isNullOrEmpty()

        if (needTranslate) {
            translateSubtitle(subtitleList, callback)
        } else {
            // Step4: 不翻译，直接持久化
            persistResult(subtitleList, callback)
        }
    }

    /**
     * 「未识别到说话人」的收尾：清掉本次转写的产物，并把记录还原成「未转写」
     *
     * 删字幕文件是必须的：本次可能刚写出一个空文件，也可能是**重转覆盖**了上一次的成果 ——
     * 两种都不能留，否则 `hasTranscription` 会因为「字幕文件在」把这条记录当成已转写。
     */
    private fun clearTranscription(callback: TranscribeTaskCallback?) {
        JL_Log.w(TAG, "clearTranscription", "未识别到说话人: ${recordInfo.displayName}")
        outcome = Outcome.NO_SPEECH
        // 重新取一次当前记录：本地文件名跟着展示名走，而转写期间用户可能改过名（同 saveSubtitle）
        val current = recordFileManager.getRecord(
            recordInfo.deviceAddress, recordInfo.deviceFileName
        ) ?: recordInfo
        val subtitleFile = recordFileManager.subtitleFileOf(current)
        val deleted = subtitleFile.exists() && subtitleFile.delete()
        JL_Log.i(
            TAG, "clearTranscription",
            "字幕文件已清理: ${subtitleFile.absolutePath}, deleted=$deleted"
        )
        recordFileManager.resetTranscribeResult(current)
        callback?.onNoSpeech(recordInfo)
    }

    /**
     * Step3: 将字幕原文翻译为目标语言，回填 translatedContent 后持久化
     */
    private fun translateSubtitle(
        subtitleList: SubtitleInfoList,
        callback: TranscribeTaskCallback?
    ) {
        val subtitles = subtitleList.subtitleList
        val srcTexts = subtitles.map { it.content }

        JL_Log.i(
            TAG, "translateSubtitle",
            "开始翻译: ${recordInfo.displayName} 条数=${srcTexts.size} "
                    + "${transcribeParam.sourceLanguage} -> ${transcribeParam.targetLanguage}"
        )
        // auto 对应的语言代码为 null
        val sourceLanguage =
            if (transcribeParam.sourceLanguage == "auto") null else transcribeParam.sourceLanguage
        val translate = AIRecordTranslateImpl()
        translateImpl = translate
        val persisted = AtomicBoolean(false)
        translate.startTranslate(
            srcTexts, sourceLanguage, transcribeParam.targetLanguage,
            object : AIRecordTranslateCallBack {

                override fun onStart(taskId: Int) {
                    translateTaskId = taskId
                }

                override fun onTranslateResult(taskId: Int, results: List<String>) {
                    // 译文按原文顺序回填
                    for (i in subtitles.indices) {
                        if (i >= results.size) break
                        val translated = results[i]
                        if (translated.isNotEmpty()) {
                            subtitles[i].translatedContent = translated
                        }
                    }
                }

                override fun onTranslateError(taskId: Int, code: Int, message: String?) {
                    JL_Log.w(TAG, "onTranslateError", "翻译失败: code=$code $message")
                    // 已取消：不再持久化
                    if (cancelled.get()) return
                    // 翻译失败不影响主流程，直接用原文保存（但失败码要落库，见 persistResult）
                    finish {
                        if (persisted.compareAndSet(false, true)) {
                            persistResult(subtitleList, callback, code)
                        }
                    }
                }

                override fun onTranslateCompleted(taskId: Int, code: Int, message: String?) {
                    // **服务端把失败也走这个回调**：实测超时/拒绝时这里收到 4113 而不是 onTranslateError，
                    // 所以必须按 code 判定 —— 早先无条件当成功，字幕里没有译文却照样报「转写成功」
                    if (code == ErrorCode.ERR_NONE) {
                        JL_Log.i(TAG, "onTranslateCompleted", "翻译完成: code=$code")
                    } else {
                        JL_Log.w(TAG, "onTranslateCompleted", "翻译失败: code=$code $message")
                    }
                    // 已取消：不再持久化
                    if (cancelled.get()) return
                    finish {
                        if (persisted.compareAndSet(false, true)) {
                            persistResult(subtitleList, callback, code)
                        }
                    }
                }
            }
        )
    }

    /**
     * Step4: 保存字幕（含译文）+ 更新识别/翻译状态，并结束任务
     *
     * @param translateResultCode 本次翻译的结果码：没开翻译 = [ErrorCode.ERR_UNKNOWN]，
     *        翻译成功 = [ErrorCode.ERR_NONE]，失败 = 实际错误码。**翻译失败也照样保存原文**
     *        （用户至少能拿到文字），但状态必须如实落库，否则界面上「转写成功」而字幕没有译文，
     *        看起来就像「重转了却没变化」。
     */
    private fun persistResult(
        subtitleList: SubtitleInfoList,
        callback: TranscribeTaskCallback?,
        translateResultCode: Int = ErrorCode.ERR_UNKNOWN
    ) {
        try {
            val subtitleFile = saveSubtitle(subtitleList)
            updateTranscribeResult(ErrorCode.ERR_NONE, translateResultCode)

            JL_Log.i(
                TAG, "persistResult",
                "转写任务完成: ${recordInfo.displayName} 字幕=${subtitleList.subtitleList.size}条" +
                        ", translateResultCode=$translateResultCode"
            )
            outcome = Outcome.COMPLETED
            notifyCompleted(callback, subtitleFile)
        } catch (e: Exception) {
            JL_Log.w(TAG, "persistResult", "结果处理异常: ${e.message}")
            notifyError(callback, ErrorCode.SUB_ERR_OP_FAILED, "Processing failed: ${e.message}")
        } finally {
            completionLatch?.countDown()
        }
    }

    private fun saveSubtitle(subtitleList: SubtitleInfoList): File {
        // 重新取一次当前记录：本地文件名跟着展示名走，而转写期间用户可能改过名
        val current = recordFileManager.getRecord(
            recordInfo.deviceAddress, recordInfo.deviceFileName
        ) ?: recordInfo
        val subtitleFile = recordFileManager.subtitleFileOf(current)
        SubtitleUtil.writeToFile(subtitleFile, subtitleList)
        JL_Log.i(
            TAG, "saveSubtitle",
            "字幕已保存: ${subtitleFile.absolutePath} (${subtitleList.subtitleList.size} 条)"
        )
        return subtitleFile
    }

    /**
     * 把本次识别结果码写回记录
     *
     * 成功写 [ErrorCode.ERR_NONE]，失败写实际错误码 —— 失败原因落库后，重试前就能看出是
     * 「Key 过期」「云端繁忙」还是「文件损坏」，不必翻日志。语言配置两路都写，但转写没成功的记录
     * 弹窗不读它（见 [RecordInfo.transcribeSourceLanguage]），只作留痕。
     */
    private fun updateTranscribeResult(
        transcribeResultCode: Int,
        translateResultCode: Int = ErrorCode.ERR_UNKNOWN
    ) {
        val sourceLanguageCode =
            SubtitleTranslateLanguage.fromLanguage(transcribeParam.sourceLanguage).code
        // 翻译关时写 -1，不能把弹窗里那个没显示出来的目标语种一起写进去 ——
        // 库里靠它区分「仅转写」与「转写 + 翻译」（见 RecordInfo.transcribeWithTranslation）
        val targetLanguageCode = if (transcribeParam.isTranslateEnabled) {
            SubtitleTranslateLanguage.fromLanguage(transcribeParam.targetLanguage).code
        } else {
            SubtitleTranslateLanguage.UNKNOWN.code
        }
        val translateEnable = if (transcribeParam.isTranslateEnabled) 1 else 0
        if (recordFileManager.updateTranscribeResult(
                recordInfo.deviceAddress, recordInfo.deviceFileName,
                transcribeResultCode, sourceLanguageCode, targetLanguageCode,
                translateEnable, translateResultCode
            )
        ) {
            JL_Log.i(
                TAG, "updateTranscribeResult",
                "记录已更新: transcribeResultCode=$transcribeResultCode" +
                        ", translateResultCode=$translateResultCode"
            )
        }
    }

    /* ---------------------------------------- *
     * 回调通知
     * ---------------------------------------- */

    private fun notifyCompleted(callback: TranscribeTaskCallback?, subtitleFile: File) {
        callback?.onCompleted(recordInfo, subtitleFile)
    }

    private fun notifyError(callback: TranscribeTaskCallback?, code: Int, message: String?) {
        JL_Log.w(TAG, "notifyError", "转写失败: code=$code $message")
        outcome = Outcome.ERROR
        // 失败原因落库。只在任务真的跑起来之后写（completionLatch 在 execute 里建）：前置校验
        // （没 Key / 文件不在）说明这次请求根本没发出去，不该覆盖这条记录已有的识别状态。
        // 用户主动取消同理 —— 取消不是识别结果。
        if (completionLatch != null && !cancelled.get()) {
            updateTranscribeResult(code)
        }
        callback?.onError(recordInfo, code, message)
    }

    /* ---------------------------------------- *
     * 回调接口
     * ---------------------------------------- */

    interface TranscribeTaskCallback {

        fun onCompleted(record: RecordInfo, subtitleFile: File)

        /**
         * 没识别到任何有效语音（静音录音）
         *
         * 与 [onError] 分开：这不是「转写失败」，重试多少次都是同一结果，界面该说的是
         * 「未识别到说话人」而不是「转写失败」。
         */
        fun onNoSpeech(record: RecordInfo)

        fun onError(record: RecordInfo, code: Int, message: String?)
    }

    /**
     * 一次转写的结局
     */
    enum class Outcome {
        /** 转写成功：字幕已落盘、记录已标为已转写 */
        COMPLETED,

        /** 静音 / 没识别到说话人：字幕文件已清掉、记录已还原成未转写 */
        NO_SPEECH,

        /** 转写失败（ASR 报错 / 超时 / 落盘异常） */
        ERROR
    }
}
