package com.jieli.ai.glasses.tool.record

import com.jieli.ai.glasses.tool.ai.doubao.basic.AiKeys
import com.jieli.ai.glasses.tool.ai.doubao.recognition.model.TranscribeAudioParam
import com.jieli.ai.glasses.tool.record.bean.RecordInfo
import com.jieli.ai.glasses.tool.record.task.QueryRecordFileTask
import com.jieli.ai.glasses.tool.record.task.TranscribeAudioTask
import com.jieli.ai.glasses.tool.record.task.TransferRecordFileTask
import com.jieli.ai.glasses.tool.record.task.TransferRecordFileTask.SkipReason
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.impl.rcsp.RCSPController
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.filebrowse.bean.RegFile
import java.io.File
import java.util.concurrent.BlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AI录音管理器
 *
 * 职责：
 * 1. 查询设备端新增录音文件（与本地记录对比）
 * 2. 转写任务队列：支持多次调用 [transcribeAudio] 追加任务，FIFO 串行执行
 *
 * @author zhanghuanming
 * @create 2026/8/12 17:13
 */
class AIRecordManager private constructor() {

    companion object {

        private const val TAG = "AIRecordManager"

        /**
         * 单例实例
         */
        @Volatile
        private var instance: AIRecordManager? = null

        /**
         * 获取单例实例（双重检查锁）
         */
        fun getInstance(): AIRecordManager {
            return instance ?: synchronized(this) {
                instance ?: AIRecordManager().also { instance = it }
            }
        }
    }

    /* ---------------------------------------- *
     * 任务队列
     * ---------------------------------------- */

    /**
     * 任务队列（FIFO，阻塞队列）
     */
    private val jobQueue: BlockingQueue<TranscribeJob> = LinkedBlockingQueue()

    /**
     * 工作线程
     */
    private var workerThread: Thread? = null

    /**
     * 是否停止
     */
    private val stopped = AtomicBoolean(false)

    /**
     * 当前正在执行的转写任务（用于取消）
     */
    @Volatile
    private var currentTask: TranscribeAudioTask? = null

    /**
     * 当前正在执行的查询任务（同一时刻最多一个）
     */
    @Volatile
    private var currentQueryTask: QueryRecordFileTask? = null

    /**
     * 当前正在执行的下载任务（同一时刻最多一个）
     */
    @Volatile
    private var currentDownloadTask: TransferRecordFileTask? = null

    /**
     * 本次连接内导入失败的文件名（设备端读不出来的坏条目）
     *
     * 不加这个的话，失败的条目永远导不进来、也就永远被当成「新文件」，导入入口会一直挂着，
     * 点进去只看得到它。**设备断开时清空** —— 重连后设备端可能已经变了（固件修了、用户删了）。
     */
    private val failedFileNames: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /* ---------------------------------------- *
     * 转写入队
     * ---------------------------------------- */

    /**
     * 对单个录音文件进行转写（加入队列）
     */
    fun transcribeAudio(param: TranscribeAudioParam, recordInfo: RecordInfo) {
        transcribeAudio(param, recordInfo, null)
    }

    /**
     * 对单个录音文件进行转写（加入队列，带回调）
     */
    fun transcribeAudio(
        param: TranscribeAudioParam,
        recordInfo: RecordInfo?,
        listener: TranscribeListener?
    ) {
        // 每次入队都重新取服务端下发的统一语音侧 API Key (与 TTS/AST/MT 共用)，
        // 不能跨调用缓存: 重新扫码后新 Key 必须立即生效
        val apiKey = AiKeys.speech()
        if (apiKey.isEmpty()) {
            listener?.onError(recordInfo, ErrorCode.SUB_ERR_PARAMETER, "API Key is not set.")
            return
        }
        if (recordInfo?.audioFile?.exists() != true) {
            listener?.onError(recordInfo, ErrorCode.SUB_ERR_PARAMETER, "Audio file not found.")
            return
        }

        stopped.set(false)
        jobQueue.offer(TranscribeJob(recordInfo, param, listener, apiKey))
        JL_Log.d(TAG, "transcribeAudio", "入队: ${recordInfo.displayName} 队列=${jobQueue.size}")

        startWorkerIfNeeded()
    }

    /* ---------------------------------------- *
     * 查询设备端新增录音文件
     * ---------------------------------------- */

    /**
     * 查询设备端新增的录音文件（与本地已同步记录对比）。
     *
     * 异步执行：先查询设备端录音文件列表，再与本地 [RecordInfo] 列表对比，
     * 将本地不存在的新文件通过 [QueryRecordFileListener.onFoundNewFiles] 回调。
     *
     * @param listener 查询结果回调
     */
    fun queryRecordFile(listener: QueryRecordFileListener?) {
        if (!RCSPController.isInit()) {
            listener?.onError(ErrorCode.SUB_ERR_FUNC_NOT_INIT, "RCSP is not initialized.")
            return
        }
        val controller = RCSPController.getInstance()
        if (controller == null || controller.usingDevice == null) {
            listener?.onError(ErrorCode.SUB_ERR_REMOTE_DEVICE_DISCONNECT, "Device is not connected.")
            return
        }

        val callback = wrapQueryListener(listener)

        synchronized(this) {
            val task = currentQueryTask
            if (task != null && !task.isFinished) {
                // 已有查询任务在执行，继续监听该任务，不重复发起查询
                JL_Log.i(TAG, "queryRecordFile", "已有查询任务执行中，继续监听当前查询任务")
                task.addCallback(callback)
                return
            }
            // 无查询任务，或上一个任务已结束：创建并启动新任务
            val newTask = QueryRecordFileTask(controller)
            newTask.addCallback(callback)
            currentQueryTask = newTask
            newTask.execute()
        }
    }

    /**
     * 将对外回调 [QueryRecordFileListener] 包装为任务内部回调。
     */
    private fun wrapQueryListener(listener: QueryRecordFileListener?): QueryRecordFileTask.QueryRecordFileTaskCallback {
        return object : QueryRecordFileTask.QueryRecordFileTaskCallback {

            override fun onFoundNewFiles(newFiles: List<RegFile>) {
                // 滤掉本次连接里已确认导不进来的（设备端坏条目）：留着的话导入入口会一直挂着，
                // 点进去只看得到它，再点一次还是失败
                val importable = newFiles.filterNot { failedFileNames.contains(it.name) }
                val filtered = newFiles.size - importable.size
                if (filtered > 0) {
                    JL_Log.w(
                        TAG, "wrapQueryListener",
                        "过滤掉 $filtered 个导入失败的文件，剩余 ${importable.size} 个"
                    )
                }
                JL_Log.i(TAG, "wrapQueryListener", "查询到新增录音文件: ${importable.size} 个")
                listener?.onFoundNewFiles(importable)
            }

            override fun onError(code: Int, message: String) {
                JL_Log.w(TAG, "wrapQueryListener", "查询新增录音文件失败: code=$code, $message")
                listener?.onError(code, message)
            }
        }
    }

    /* ---------------------------------------- *
     * 下载设备端录音文件
     * ---------------------------------------- */

    /**
     * 是否正在下载设备端录音文件
     */
    val isDownloading: Boolean
        get() {
            val task = currentDownloadTask
            return task != null && !task.isFinished
        }

    /**
     * 下载设备端录音文件（同一时刻仅允许一个下载任务）。
     *
     * 若当前已有下载任务在执行，则新传入的 listener 会挂到该任务上，
     * 继续监听当前下载任务的进度/完成/错误回调，不会重复启动下载。
     *
     * @param downloadFileList 待下载的设备端录音文件列表
     * @param outputPath       下载输出目录
     * @param listener         下载结果回调
     */
    fun downloadRecordFile(
        downloadFileList: List<RegFile>?,
        outputPath: String,
        listener: DownloadRecordFileListener?
    ) {
        if (!RCSPController.isInit()) {
            listener?.onError(ErrorCode.SUB_ERR_FUNC_NOT_INIT, "RCSP is not initialized.")
            return
        }
        val controller = RCSPController.getInstance()
        if (controller == null || controller.usingDevice == null) {
            listener?.onError(ErrorCode.SUB_ERR_REMOTE_DEVICE_DISCONNECT, "Device is not connected.")
            return
        }

        val callback = wrapDownloadListener(listener)

        synchronized(this) {
            val task = currentDownloadTask
            if (task != null && !task.isFinished) {
                // 已有下载任务在执行，继续监听该任务
                JL_Log.i(TAG, "downloadRecordFile", "已有下载任务执行中，继续监听当前下载任务")
                task.addCallback(callback)
                return
            }
            // 无下载任务，或上一个任务已结束：创建并启动新任务
            val newTask = TransferRecordFileTask(controller, downloadFileList, outputPath)
            newTask.addCallback(callback)
            currentDownloadTask = newTask
            newTask.execute()
        }
    }

    /* ---------------------------------------- *
     * 导入失败名单
     * ---------------------------------------- */

    /**
     * 记下一个导入失败的文件名，本次连接内不再作为新文件上报
     *
     * 调用方是下载流程的「设备端读取失败」分支（见 `TransferRecordFileTask.skipBrokenFile`）。
     * 只按文件名记、不区分设备：同一时刻只有一个设备在导入。
     */
    fun markImportFailed(fileName: String) {
        if (failedFileNames.add(fileName)) {
            JL_Log.w(TAG, "markImportFailed", "加入导入失败名单: $fileName")
        }
    }

    /**
     * 清空导入失败名单（设备断开时调）
     */
    fun clearFailedFileNames() {
        if (failedFileNames.isEmpty()) return
        JL_Log.i(TAG, "clearFailedFileNames", "清空导入失败名单，共 ${failedFileNames.size} 条")
        failedFileNames.clear()
    }

    /**
     * 将对外回调 [DownloadRecordFileListener] 包装为任务内部回调。
     */
    private fun wrapDownloadListener(listener: DownloadRecordFileListener?): TransferRecordFileTask.TransferRecordFileTaskCallback {
        return object : TransferRecordFileTask.TransferRecordFileTaskCallback {

            override fun onProgress(index: Int, progress: Int, total: Int) {
                listener?.onProgress(index, progress, total)
            }

            override fun onSkip(index: Int, fileName: String, reason: SkipReason) {
                // 只有「设备明确回报这条文件读不出来」才记进名单，下次查询不再把它当新文件。
                // 超时/断连（TRANSIENT_FAILED）不能记：重连后它大概率能导进来，记了就锁死到下次断连
                if (reason == SkipReason.READ_FAILED) {
                    markImportFailed(fileName)
                }
                listener?.onSkip(index, fileName, reason)
            }

            override fun onFinish(successCount: Int) {
                listener?.onFinish(successCount)
            }

            override fun onError(code: Int, message: String) {
                JL_Log.w(TAG, "wrapDownloadListener", "下载设备录音文件失败: code=$code, $message")
                listener?.onError(code, message)
            }
        }
    }

    /* ---------------------------------------- *
     * 队列控制
     * ---------------------------------------- */

    /**
     * 清空所有排队任务，并取消当前任务
     */
    fun cancelAll() {
        stopped.set(true)
        jobQueue.clear()
        // 取消正在执行的转写任务（会中断识别/翻译并释放 await 阻塞）
        val task = currentTask
        task?.cancel()
        currentTask = null
        // 打断工作线程，使其从 take() 阻塞中退出
        val worker = workerThread
        worker?.interrupt()
        workerThread = null
        JL_Log.i(TAG, "cancelAll", "已取消所有转写任务")
    }

    /**
     * 队列中等待的任务数
     */
    fun getQueueLength(): Int = jobQueue.size

    /**
     * 是否有任务待执行或正在执行
     */
    fun isBusy(): Boolean {
        val worker = workerThread
        return jobQueue.isNotEmpty() || (worker != null && worker.isAlive)
    }

    /* ---------------------------------------- *
     * 工作线程
     * ---------------------------------------- */

    @Synchronized
    private fun startWorkerIfNeeded() {
        val worker = workerThread
        if (worker != null && worker.isAlive) return
        stopped.set(false)
        workerThread = Thread(::runWorkerLoop, "AIRecordManager-Worker").also { it.start() }
    }

    private fun runWorkerLoop() {
        JL_Log.i(TAG, "runWorkerLoop", "工作线程启动")
        while (!stopped.get()) {
            try {
                val job = jobQueue.take() ?: break
                if (stopped.get()) break
                executeJob(job)
            } catch (e: InterruptedException) {
                break
            }
        }
        workerThread = null
        JL_Log.i(TAG, "runWorkerLoop", "工作线程退出")
    }

    /* ---------------------------------------- *
     * 执行单个转写任务（阻塞）
     * ---------------------------------------- */

    private fun executeJob(job: TranscribeJob) {
        if (stopped.get()) return

        val record = job.recordInfo
        JL_Log.i(TAG, "executeJob", "开始转写: ${record.displayName}")

        var task: TranscribeAudioTask? = null
        try {
            // Step1+2+3+4: 使用 TranscribeAudioTask 执行完整转写流程
            task = TranscribeAudioTask(record, job.param)
            task.setApiKey(job.apiKey)
            currentTask = task
            task.execute(null)
            // 等收尾跑完（最长 120s）；结局一律以任务记的 outcome 为准，不看它的返回值
            task.await()

            // 已取消：不再回调，避免用户取消后仍提示"转写成功/失败"
            if (task.isCancelled) {
                JL_Log.i(TAG, "executeJob", "转写已取消: ${record.displayName}")
                return
            }

            // 任务自己的回调传的是 null（收尾一律在这里分流），所以结局从任务反推。**不能靠「字幕列表
            // 是否为空」** —— ASR 中途报错时列表里可能已经有半截结果，那同样是失败，说成成功会跳进一个
            // 空字幕的详情页。「没识别到说话人」的清理（删字幕文件 + 记录还原成未转写）在任务里已经做完，
            // 这里只负责把结局翻译成回调。
            when (task.outcome) {
                TranscribeAudioTask.Outcome.COMPLETED -> {
                    JL_Log.i(TAG, "executeJob", "转写成功: ${record.displayName}")
                    job.listener?.onCompleted(record, record.subtitleFile)
                }

                TranscribeAudioTask.Outcome.NO_SPEECH -> {
                    JL_Log.w(TAG, "executeJob", "未识别到说话人: ${record.displayName}")
                    job.listener?.onNoSpeech(record)
                }

                // outcome 为 null = 120s 没等到收尾
                else -> {
                    JL_Log.w(TAG, "executeJob", "转写失败: ${record.displayName}")
                    job.listener?.onError(record, ErrorCode.SUB_ERR_NOT_FOUND_DATA, "Recognition returned no result.")
                }
            }
        } catch (e: Exception) {
            JL_Log.w(TAG, "executeJob", "转写异常: ${record.displayName} ${e.message}")
            job.listener?.onError(record, ErrorCode.SUB_ERR_OP_FAILED, e.message)
        } finally {
            if (task != null && currentTask === task) {
                currentTask = null
            }
        }
    }

    /* ---------------------------------------- *
     * 回调接口
     * ---------------------------------------- */

    /**
     * 下载设备端录音文件回调
     */
    interface DownloadRecordFileListener {

        /**
         * 传输进度
         *
         * @param index    文件索引
         * @param progress 文件传输进度
         */
        fun onProgress(index: Int, progress: Int, total: Int)

        /**
         * 跳过某个文件（体积超限 / 设备端读取失败 / 链路瞬时失败 / 落库失败），任务继续
         *
         * @param index    文件索引
         * @param fileName 被跳过的文件名
         * @param reason   跳过原因，上层据此区分提示文案；只有 READ_FAILED 会进导入失败名单
         */
        fun onSkip(index: Int, fileName: String, reason: SkipReason)

        /**
         * 传输完成
         *
         * @param successCount 成功落库的条数（不是提交下载的条数）
         */
        fun onFinish(successCount: Int)

        fun onError(code: Int, message: String?)
    }

    /**
     * 查询设备端新增录音文件回调
     */
    interface QueryRecordFileListener {

        /**
         * 查询成功，返回本地不存在的新文件列表（可能为空，表示无新增）
         *
         * @param fileList 新增的录音文件
         */
        fun onFoundNewFiles(fileList: List<RegFile>?)

        fun onError(code: Int, message: String?)
    }

    interface TranscribeListener {

        fun onCompleted(record: RecordInfo?, subtitleFile: File?)

        /**
         * 没识别到任何有效语音（静音录音）
         *
         * 与 [onError] 分开：这不是「转写失败」，重试多少次都是同一结果，界面该说的是
         * 「未识别到说话人」而不是「转写失败」。收尾时字幕文件已删、记录已还原成未转写。
         */
        fun onNoSpeech(record: RecordInfo?)

        fun onError(record: RecordInfo?, code: Int, message: String?)
    }

    /* ---------------------------------------- *
     * 内部类：队列任务
     * ---------------------------------------- */

    private class TranscribeJob(
        val recordInfo: RecordInfo,
        val param: TranscribeAudioParam,
        val listener: TranscribeListener?,
        /** 入队时快照的语音侧 API Key，避免 worker 线程读到已被重新扫码替换的值 */
        val apiKey: String
    )
}
