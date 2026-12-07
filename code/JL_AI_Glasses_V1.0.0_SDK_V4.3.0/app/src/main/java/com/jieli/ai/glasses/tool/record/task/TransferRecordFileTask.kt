package com.jieli.ai.glasses.tool.record.task

import android.bluetooth.BluetoothDevice
import com.jieli.ai.glasses.tool.record.manager.RecordFileManager
import com.jieli.ai.glasses.tool.record.uitl.RecordFileNameUtil
import com.jieli.ai.glasses.tool.translate.codec.OpusCodec
import com.jieli.ai.glasses.util.DeviceUtil
import com.jieli.ai.glasses.util.WavUtil
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.bean.file.op.ReadFileByClusterParam
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.impl.rcsp.RCSPController
import com.jieli.bluetooth.impl.rcsp.record.RecordFileOpImpl
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback
import com.jieli.bluetooth.interfaces.rcsp.callback.OnTaskStateListener
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.filebrowse.bean.RegFile
import com.jieli.filebrowse.bean.SDCardBean
import com.jieli.jl_audio_decode.callback.OnStateCallback
import com.jieli.jl_audio_decode.opus.model.OpusOption
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 下载录音文件
 *
 * 单个文件的流程：下载 OPUS → 解码为 PCM → 转封装为 WAV → 落库到录音目录。
 *
 * **整条链路跑在 [ioExecutor] 上，不跟着回调线程走**（见该字段的注释）。
 *
 * @author zhanghuanming
 * @create 2026/8/24 11:19
 */
class TransferRecordFileTask(
    rcspController: RCSPController,
    private val downloadFileList: List<RegFile>?,
    private val outputPath: String?
) : Runnable {

    companion object {

        private const val TAG = "TransferRecordFileTask"

        /**
         * 单条录音可导入的 PCM 上限：4 小时 @ 16kHz / 16bit / 单声道
         *
         * 设备端 maxDuration 为 0 表示不限时长（见 SDK Duration 的注释），实测出过 12.7 小时的录音，
         * 解成 PCM 是 1.46GB —— 这种文件既转不动、转出来也没法用，下载完就拦掉。
         */
        private const val MAX_PCM_BYTES = 4 * 3600L * 16000 * 2

        /**
         * 设备 OPUS 码流与 16kHz/16bit 单声道 PCM 的体积比（16kbps : 256kbps）
         *
         * 用来在解码前按 OPUS 体积估算 PCM 体积 —— native 解码会把整段 PCM 一次性写到磁盘，
         * 放进去就晚了（先落一个几百 MB 的临时文件，到编码阶段才发现太大）。实测比值精确为 16.0，
         * 固件调整录音码率时需同步改这里。
         */
        private const val OPUS_TO_PCM_RATIO = 16

        /**
         * 临时目录名（挂在输出目录下）
         *
         * 下载的 OPUS、解码出的 PCM、待转封装的 WAV 都放这儿，任务收尾整目录删掉（见 [cleanupTempDir]）。
         */
        private const val TEMP_DIR_NAME = "temp"
    }

    private val device: BluetoothDevice? = rcspController.usingDevice

    private val recordFileOp: RecordFileOpImpl = RecordFileOpImpl.instance(rcspController.rcspOp)

    private val recordFileManager = RecordFileManager.getInstance()

    /**
     * 整条导入链路的执行线程（下载 → 解码 → 转封装 → 落库）
     *
     * **不能跟着回调线程跑**：`jl_audio_decode` 的 `OnStateCallback` 在 V2.1.0 上是 native 线程回调，
     * V2.2.0 起改成 `Handler(mainLooper).post` 投递 —— 跟着它跑，`encodePCMToWAV`（几百 MB 的流式
     * 转封装）和 [RecordFileManager.createRecord]（直接访问 Room）都会落到主线程：前者卡 UI，后者
     * 撞上 Room 的主线程限制（当时异常被仓储吞成 false），表现为「每个文件都下载成功、但一条都进不了
     * 列表」。链路自己定线程，库换回调线程也不受影响；数据层的 `runOnDb` 只兜住「库访问不在主线程」，
     * 挡不住主线程为等查库/等落盘而卡住。
     *
     * 单线程同时保证下载严格串行，不会两个文件同时解码/同时改库。
     */
    private val ioExecutor: ExecutorService =
        Executors.newSingleThreadExecutor { r -> Thread(r, "TransferRecordFileTask-IO") }

    /**
     * 实际下载的队列，[execute] 里按录音时间升序排过
     *
     * 不复用构造参数 [downloadFileList]：它是 val，而且排序属于「怎么下载」而不是「下载什么」。
     */
    private var pendingFiles: List<RegFile> = emptyList()

    /**
     * 下载任务回调列表（支持多个监听者，任务执行期间可动态追加）
     */
    private val callbacks = mutableListOf<TransferRecordFileTaskCallback>()

    /**
     * 回调列表锁：保证 addCallback 与任务结束时的快照/清空互斥，避免监听者挂起或丢失
     */
    private val callbackLock = Any()

    /**
     * 任务是否已结束（完成或出错）
     */
    @Volatile
    private var finished = false

    private var lastErrorCode = 0

    private var lastErrorMessage: String? = null

    /**
     * 成功导入的文件数
     *
     * 用来兜住「一个都没成功」——那种情况多半不是单个坏文件，而是设备端/连接整体异常，
     * 按错误上报比静默收尾成「导入完成 0 条」诚实（见 [downloadNext]）。
     */
    private var successCount = 0

    /**
     * 因设备端读不出来而跳过的文件数（见 [skipBrokenFile]）
     */
    private var failedCount = 0

    /**
     * 因瞬时链路问题（超时 / 断连 / 设备忙）而跳过的文件数
     *
     * 与 [failedCount] 分开：这类文件**没有**坏，重连/稍后重试就能导进来，不能进「导入失败名单」。
     */
    private var transientFailedCount = 0

    /**
     * 因落库失败而丢掉的条数（见 [recordFileManager.createRecord] 返回 null）
     *
     * 下载/解码/转封装都成功、只有库没写进去，属于设备之外的另一类失败，必须单独计数：
     * 不计数就会被当成「什么都没发生」，收尾时对用户报「N 个文件已传输完成」，而列表是空的。
     */
    private var writeFailedCount = 0

    /**
     * 任务是否已结束（完成或出错）
     */
    val isFinished: Boolean
        get() = finished

    override fun run() {
        execute()
    }

    /**
     * 追加一个下载任务回调（任务执行期间可动态添加，用于"继续监听当前下载任务"）。
     *
     * 若任务已结束，则立即回放完成/错误回调，保证监听者不会挂起。
     *
     * @param callback 下载任务回调
     */
    fun addCallback(callback: TransferRecordFileTaskCallback?) {
        if (callback == null) return
        var replayFinish = false
        var replayError = false
        var errCode = 0
        var errMsg: String? = null
        synchronized(callbackLock) {
            val errorMessage = lastErrorMessage
            if (finished && errorMessage != null) {
                replayError = true
                errCode = lastErrorCode
                errMsg = errorMessage
            } else if (finished) {
                replayFinish = true
            } else {
                callbacks.add(callback)
            }
        }
        if (replayFinish) {
            // 任务已结束：把最终的成功条数回放给新监听者，别报 0（这一路只会在上一轮导入刚收尾、
            // 页面重建后 resumeImport 抢在 finished 之前调 addCallback 时走到）
            callback.onFinish(successCount)
        } else if (replayError) {
            callback.onError(errCode, errMsg ?: "")
        }
    }

    /**
     * 异步执行任务
     */
    fun execute() {
        val fileList = downloadFileList
        if (fileList.isNullOrEmpty()) {
            JL_Log.w(TAG, "execute", "下载文件列表为空")
            notifyFinish(0)
            return
        }
        val outPath = outputPath
        if (outPath.isNullOrBlank()) {
            notifyError(ErrorCode.SUB_ERR_PARAMETER, "输出目录为空")
            return
        }
        // 确保输出目录存在
        val outDir = File(outPath)
        if (!outDir.exists() && !outDir.mkdirs()) {
            notifyError(ErrorCode.SUB_ERR_OP_FAILED, "创建输出目录失败: $outPath")
            return
        }
        // 开工前先把上一次的残渣清掉：进程被中途杀掉（掉线、系统回收）时留在 temp 里的半成品
        // 没人负责收，不清就一路堆着（正常情况下收尾已清空，这里是纯兜底）
        // 按录音时间**升序**下载：展示名的序号（现场录音-N）是按导入顺序递增分配的，而设备返回的
        // 目录项顺序只对设备自己录的文件是时间序 —— 用户手工复制进 JL_REC 的（如通话录音）顺序任意，
        // 不排就会出现「序号小的那条录音时间反而更晚」，列表按时间倒序显示时序号也就倒了
        // （实测 C0IHD8DS 比 C0IHD8CK 晚 44s，却因为排在前面拿到了更小的序号）。
        // sortedBy 是稳定排序，时间戳解析失败（-1）的排最前，同值的保持原顺序。
        pendingFiles = fileList.sortedBy { RecordFileNameUtil.getDevRecordFileTimeStamp(it.name) }
        JL_Log.i(TAG, "execute", "开始下载，共 ${pendingFiles.size} 个文件 -> $outPath")
        // 清残渣是磁盘 IO，跟整条链路一起放进工作线程（排序与日志是纯内存操作，留在调用线程）
        ioExecutor.execute {
            cleanupTempDir()
            downloadNext(0)
        }
    }

    /**
     * 循环下载队列中的下一个文件（串行）
     */
    private fun downloadNext(index: Int) {
        val fileList = pendingFiles
        val total = fileList.size
        if (index >= total) {
            if (successCount == 0 &&
                (failedCount > 0 || writeFailedCount > 0 || transientFailedCount > 0)
            ) {
                // 一个都没成功：多半是设备端/连接整体异常，或者本地库/存储写不进去，
                // 而不是某一条坏了。此时静默收尾成「导入完成 0 条」会让用户以为成功了，
                // 按错误上报才诚实。
                JL_Log.e(
                    TAG, "downloadNext",
                    "全部文件均导入失败: 设备端读取失败 $failedCount 个, " +
                            "传输失败 $transientFailedCount 个, 落库失败 $writeFailedCount 个"
                )
                notifyError(ErrorCode.SUB_ERR_OP_FAILED, "所有文件均导入失败")
                return
            }
            JL_Log.i(TAG, "downloadNext", "所有文件下载完成")
            // 传**成功落库**的条数而不是队列长度：跳过的、写库失败的都不算「传输完成」
            notifyFinish(successCount)
            return
        }

        val regFile = fileList[index]
        val fileName = regFile.name
        val cluster = regFile.cluster
        JL_Log.i(TAG, "downloadNext", "下载文件[$index/$total]: $fileName")

        // 临时目录：存放下载的原始 OPUS 与解码后的 PCM
        val tempDir = File(outputPath, TEMP_DIR_NAME)
        if (!tempDir.exists() && !tempDir.mkdirs()) {
            notifyError(ErrorCode.SUB_ERR_OP_FAILED, "创建临时目录失败: ${tempDir.absolutePath}")
            return
        }
        // 输出结果文件（WAV）、临时 OPUS 文件、临时 PCM 文件
        val tmpWAVFilePath = File(tempDir, "$fileName.wav").absolutePath
        val tempDownloadFilePath = File(tempDir, fileName).absolutePath
        val tempPCMFilePath = File(tempDir, "$fileName.pcm").absolutePath

        downloadFile(
            device,
            regFile,
            tempDownloadFilePath,
            object : OnRcspActionCallback<Boolean> {

                override fun onSuccess(device: BluetoothDevice?, success: Boolean?) {
                    if (success != true) {
                        // 下载被取消
                        notifyError(ErrorCode.SUB_ERR_OPERATION_CANCEL, "下载已取消: $fileName")
                        return
                    }
                    // SDK 回调线程不确定，后续步骤（读体积 / 解码 / 转封装 / 落库）一律回到 IO 线程
                    ioExecutor.execute imported@ {
                        JL_Log.i(TAG, "downloadFile", "下载成功[$index]: $fileName")
                        // 解码前先按体积挡一道：native 解码会把整段 PCM 一次性写到磁盘，放进去就晚了
                        val opusSize = File(tempDownloadFilePath).length()
                        if (opusSize * OPUS_TO_PCM_RATIO > MAX_PCM_BYTES) {
                            skipTooLongFile(
                                index, fileName, opusSize, tempDownloadFilePath, tempPCMFilePath
                            )
                            return@imported
                        }
                        // 下载完成：OPUS 解码为 PCM
                        decodeOpusToPCM(
                            tempDownloadFilePath,
                            tempPCMFilePath,
                            object : OnRcspActionCallback<Boolean> {

                                override fun onSuccess(device: BluetoothDevice?, success: Boolean?) {
                                    ioExecutor.execute decoded@ {
                                        // 解码完成：PCM 编码为 WAV（体积估算可能不准，按实际值再挡一道）
                                        val pcmSize = File(tempPCMFilePath).length()
                                        if (pcmSize > MAX_PCM_BYTES) {
                                            skipTooLongFile(
                                                index, fileName, pcmSize,
                                                tempDownloadFilePath, tempPCMFilePath
                                            )
                                            return@decoded
                                        }
                                        encodePCMToWAV(
                                            tempPCMFilePath,
                                            tmpWAVFilePath,
                                            object : OnRcspActionCallback<Boolean> {

                                                override fun onSuccess(
                                                    device: BluetoothDevice?,
                                                    success: Boolean?
                                                ) {
                                                    JL_Log.i(
                                                        TAG, "encodePCMToWAV",
                                                        "转码成功[$index]: $fileName -> $tmpWAVFilePath"
                                                    )
                                                    // 清理临时文件后继续下一个
                                                    cleanupTempFile(tempDownloadFilePath)
                                                    cleanupTempFile(tempPCMFilePath)
                                                    // 保存到录音目录下（展示名与本地文件名由管理器算）
                                                    val type = RecordFileNameUtil.getRecordType(fileName)
                                                    val duration =
                                                        WavUtil.getWavDuration(tmpWAVFilePath) * 1000L
                                                    val timeStamp =
                                                        RecordFileNameUtil.getDevRecordFileTimeStamp(fileName)
                                                    // 源语言码，取值见 SubtitleTranslateLanguage；新建默认「自动」
                                                    val sourceLanguageCode = 0
                                                    val record = recordFileManager.createRecord(
                                                        // 设备地址取归一化形态（MAC 去冒号）：它同时是主键与录音目录名
                                                        deviceAddress = DeviceUtil.formatDeviceAddress(
                                                            deviceAddress()
                                                        ),
                                                        deviceFileName = fileName,
                                                        timestamp = timeStamp,
                                                        duration = duration,
                                                        type = type,
                                                        sourceLanguageCode = sourceLanguageCode,
                                                        cluster = cluster,
                                                        audioSourceFile = File(tmpWAVFilePath)
                                                    )
                                                    cleanupTempFile(tmpWAVFilePath)
                                                    // 落库成功才算数：createRecord 返回 null 时文件没进列表，
                                                    // 计进 successCount 会让「全失败」的兜底失效
                                                    if (record != null) {
                                                        successCount++
                                                    } else {
                                                        // 落库失败（库写不进去 / user dir 为空）：按失败上报，
                                                        // 否则收尾会报「N 个文件已传输完成」，而列表里一条都没有
                                                        skipWriteFailedFile(index, fileName)
                                                    }
                                                    downloadNext(index + 1)
                                                }

                                                override fun onError(
                                                    device: BluetoothDevice?,
                                                    error: BaseError?
                                                ) {
                                                    val code = error?.code ?: ErrorCode.ERR_OTHER
                                                    val msg = error?.message ?: "PCM 转 WAV 失败"
                                                    JL_Log.e(
                                                        TAG, "encodePCMToWAV",
                                                        "PCM 转 WAV 失败[$index]: $fileName code=$code, $msg"
                                                    )
                                                    notifyError(code, msg)
                                                }
                                            }
                                        )
                                    }
                                }

                                override fun onError(device: BluetoothDevice?, error: BaseError?) {
                                    val code = error?.code ?: ErrorCode.ERR_OTHER
                                    val msg = error?.message ?: "OPUS 解码失败"
                                    JL_Log.e(
                                        TAG, "decodeOpusToPCM",
                                        "OPUS 解码失败[$index]: $fileName code=$code, $msg"
                                    )
                                    notifyError(code, msg)
                                }
                            }
                        )
                    }
                }

                override fun onError(device: BluetoothDevice?, error: BaseError?) {
                    val code = error?.code ?: ErrorCode.ERR_OTHER
                    val msg = error?.message ?: "下载失败"
                    JL_Log.e(
                        TAG, "downloadFile",
                        "下载失败[$index]: $fileName code=$code, subCode=${error?.subCode}, $msg"
                    )
                    // 跳过会删临时文件并继续下一个，同属 IO 线程的活
                    ioExecutor.execute {
                        skipBrokenFile(index, fileName, error, tempDownloadFilePath, tempPCMFilePath)
                    }
                }
            },
            object : OnRcspActionCallback<Int> {

                override fun onSuccess(device: BluetoothDevice?, progress: Int?) {
                    notifyProgress(index, progress ?: 0, total)
                }

                override fun onError(device: BluetoothDevice?, error: BaseError?) {
                    // 进度回调失败不阻断下载主流程
                }
            }
        )
    }

    /**
     * 清理临时文件
     */
    private fun cleanupTempFile(filePath: String?) {
        if (filePath == null) return
        val file = File(filePath)
        if (file.exists() && !file.delete()) {
            JL_Log.w(TAG, "cleanupTempFile", "清理临时文件失败: $filePath")
        }
    }

    /**
     * 清掉整个临时目录（连目录本身）
     *
     * 逐文件删（[cleanupTempFile] 的各个调用点）只盖得住「这条走完了」的情况：下载被取消、
     * 解码/转封装失败、进程中途被杀，留在里面的半成品都没人收；就算都删干净了，**目录本身**
     * 也会一直挂在 files/ 下（实测 `files/temp` 就是个空壳）。收尾整目录删一次，两个问题一起了。
     *
     * 输出目录没配时什么都不做（那时也不会有 temp）。
     */
    private fun cleanupTempDir() {
        val dir = File(outputPath.orEmpty(), TEMP_DIR_NAME)
        if (!dir.exists()) return
        val deleted = dir.deleteRecursively()
        JL_Log.i(TAG, "cleanupTempDir", "清理临时目录: ${dir.absolutePath}, deleted=$deleted")
    }

    /* ---------------------------------------- *
     * 下载单个文件
     * ---------------------------------------- */

    private fun downloadFile(
        device: BluetoothDevice?,
        regFile: RegFile,
        outputPath: String,
        finishCallback: OnRcspActionCallback<Boolean>,
        progressCallback: OnRcspActionCallback<Int>
    ) {
        val devHandler = getDevHandler(device, regFile)
        if (device == null || devHandler == null) {
            CommonUtil.callbackErrorEvent(
                TAG, "downloadFile", finishCallback, device, BaseError(ErrorCode.ERR_FILE_OP, "")
            )
            return
        }
        // 以簇号的形式读取
        val readFileParam =
            ReadFileByClusterParam(device, devHandler, 0, regFile.cluster, outputPath)
        recordFileOp.downloadRecordFiles(
            device,
            readFileParam,
            object : OnTaskStateListener {

                override fun onStart() {
                }

                override fun onProgress(progress: Int) {
                    // 下载进度
                    progressCallback.onSuccess(device, progress)
                }

                override fun onStop() {
                    // 下载完成
                    finishCallback.onSuccess(device, true)
                }

                override fun onCancel(reason: Int) {
                    finishCallback.onSuccess(device, false)
                }

                override fun onError(code: Int, message: String?) {
                    CommonUtil.callbackErrorEvent(
                        TAG, "downloadFile", finishCallback, device, BaseError(code, message)
                    )
                }
            }
        )
    }

    /* ---------------------------------------- *
     * 解码OPUS文件为PCM文件
     * ---------------------------------------- */

    private fun decodeOpusToPCM(
        opusFilePath: String,
        pcmFilePath: String,
        finishCallback: OnRcspActionCallback<Boolean>
    ) {
        OpusCodec.decodeFile(
            opusFilePath,
            pcmFilePath,
            OpusOption(),
            object : OnStateCallback {

                override fun onStart() {
                }

                override fun onComplete(s: String?) {
                    finishCallback.onSuccess(null, true)
                }

                override fun onError(i: Int, s: String?) {
                    finishCallback.onError(null, BaseError(i, s))
                }
            }
        )
    }

    /* ---------------------------------------- *
     * PCM文件编码为WAV文件
     * ---------------------------------------- */

    private fun encodePCMToWAV(
        pcmFilePath: String,
        wavFilePath: String,
        finishCallback: OnRcspActionCallback<Boolean>
    ) {
        // 流式转封装：把 PCM 整段读成 byte[] 会 OOM（设备录音的 PCM 动辄几百 MB）
        val result = WavUtil.pcmFileToWav(pcmFilePath, wavFilePath, 16000, 1, 16)
        if (result) {
            finishCallback.onSuccess(null, true)
        } else {
            finishCallback.onError(
                null, BaseError(ErrorCode.SUB_ERR_OP_FAILED, "encodePCMToWAV fail")
            )
        }
    }

    /**
     * 跳过一个体积超限的录音文件：清临时文件、通知上层、继续下一个
     *
     * 必须「跳过并继续」而不是整体报错 —— 超长的那条会一直留在设备端被反复识别成新文件，
     * 整体报错会让排在它后面的所有文件永远导不进来。
     */
    private fun skipTooLongFile(
        index: Int,
        fileName: String,
        size: Long,
        vararg tempPaths: String
    ) {
        JL_Log.w(
            TAG, "skipTooLongFile",
            "文件过大，跳过[$index]: $fileName, size = $size, limit = $MAX_PCM_BYTES"
        )
        skipFile(index, fileName, SkipReason.TOO_LONG, *tempPaths)
    }

    /**
     * 跳过一个读取失败的录音：清临时文件、通知上层、继续下一个
     *
     * 失败必须**按错误码分成两类**，不能一律当成「设备端文件坏了」：
     *
     * - 设备明确说这条文件不行（[isDeviceSideFileError]）：要进「导入失败名单」，否则它每次都被
     *   报成新文件、导入栏亮一次再失败一次；
     * - 链路瞬时问题（命令超时 / 断连 / 设备忙 / 等不到数据 / App 侧拿不到存储）：重连或稍后重试
     *   就能导进来，**不能拉黑**。反例（2026-11-19）：4 个文件只因 0x3007 超时与断开期间的
     *   0x2006 被记进名单，本次连接内再也不上报；重连后同一批文件其实全部下载成功。
     *
     * 与 [skipTooLongFile] 一样是「跳过并继续」：整体报错会让排在它后面的文件永远导不进来。
     */
    private fun skipBrokenFile(
        index: Int,
        fileName: String,
        error: BaseError?,
        vararg tempPaths: String
    ) {
        val deviceSide = isDeviceSideFileError(error)
        JL_Log.w(
            TAG, "skipBrokenFile",
            "读取失败，跳过[$index]: $fileName, subCode=${error?.subCode}, " +
                    "reason=${error?.reason}, deviceSide=$deviceSide"
        )
        if (deviceSide) failedCount++ else transientFailedCount++
        val reason = if (deviceSide) SkipReason.READ_FAILED else SkipReason.TRANSIENT_FAILED
        skipFile(index, fileName, reason, *tempPaths)
    }

    /**
     * 这次读取失败是不是「设备明确说这条文件不行」
     *
     * 只认两种：设备对「开始读」回了非成功状态（`SUB_ERR_RESPONSE_BAD_STATUS`，含实测的
     * `OPERATION_FAILED` + `StartResponse{size=0}` 空条目），以及传输结束时回了坏结果
     * （`SUB_ERR_RESPONSE_BAD_RESULT`，对应 `ReadFileTask.onStop(reason != 0)`）。
     *
     * **`STATUS_BUSY` 要排除**：SDK 本来就会重试 BUSY，重试耗尽只说明当时设备忙，不代表文件坏。
     *
     * 其余（命令超时 0x3007 / 断连 0x2006 / 数据量对不上 0x3014 / App 侧前置检查）一律按可重试
     * 处理 —— 误拉黑的代价是「用户必须重连才能再导」，多试一次的代价只是重查一次目录。
     */
    private fun isDeviceSideFileError(error: BaseError?): Boolean {
        if (error == null) return false
        return when (error.subCode) {
            // 设备对 StartReadFile 回了非成功状态，reason 里是设备状态码
            ErrorCode.SUB_ERR_RESPONSE_BAD_STATUS -> error.reason != StateCode.STATUS_BUSY
            // 传输结束设备回报坏结果（ReadFileTask.onStop(reason != 0)）
            ErrorCode.SUB_ERR_RESPONSE_BAD_RESULT -> true
            else -> false
        }
    }

    /**
     * 跳过一个落库失败的录音：通知上层、继续下一个
     *
     * 这里没有临时文件要清 —— 音频已经搬进录音目录了，写库失败时由
     * [RecordFileManager.createRecord] 把那条记录的目录整个删掉。
     */
    private fun skipWriteFailedFile(index: Int, fileName: String) {
        JL_Log.w(TAG, "skipWriteFailedFile", "落库失败，跳过[$index]: $fileName")
        writeFailedCount++
        notifySkip(index, fileName, SkipReason.WRITE_FAILED)
    }

    /**
     * 跳过收尾：清临时文件、通知上层、继续下一个
     */
    private fun skipFile(
        index: Int,
        fileName: String,
        reason: SkipReason,
        vararg tempPaths: String
    ) {
        for (path in tempPaths) {
            cleanupTempFile(path)
        }
        notifySkip(index, fileName, reason)
        downloadNext(index + 1)
    }

    private fun getDevHandler(device: BluetoothDevice?, regFile: RegFile): Int? {
        val devIndex = regFile.devIndex.toInt()
        for (storage in getOnlineStorages(device)) {
            if (devIndex == storage.index && storage.isOnline) {
                return storage.devHandler
            }
        }
        return null
    }

    private fun getOnlineStorages(device: BluetoothDevice?): List<SDCardBean> {
        if (device == null) return emptyList()
        return recordFileOp.getOnlineStorages(device)
    }

    private fun deviceAddress(): String = device?.address.orEmpty()

    /* ---------------------------------------- *
     * 回调通知
     * ---------------------------------------- */

    private fun notifyProgress(index: Int, progress: Int, total: Int) {
        val snapshot = synchronized(callbackLock) { callbacks.toList() }
        for (callback in snapshot) {
            callback.onProgress(index, progress, total)
        }
    }

    private fun notifySkip(index: Int, fileName: String, reason: SkipReason) {
        val snapshot = synchronized(callbackLock) { callbacks.toList() }
        for (callback in snapshot) {
            callback.onSkip(index, fileName, reason)
        }
    }

    /**
     * 正常收尾
     *
     * @param successCount 成功落库的条数（不是队列长度：跳过与写库失败都不算）
     */
    private fun notifyFinish(successCount: Int) {
        val snapshot = synchronized(callbackLock) {
            finished = true
            val copy = callbacks.toList()
            callbacks.clear()
            copy
        }
        for (callback in snapshot) {
            callback.onFinish(successCount)
        }
        // 回调发完再清：正常路径下每个文件的临时产物都各自删过了，这里连空目录一起收掉
        cleanupTempDir()
    }

    private fun notifyError(code: Int, message: String) {
        JL_Log.w(TAG, "notifyError", "code=$code $message")
        val snapshot = synchronized(callbackLock) {
            finished = true
            lastErrorCode = code
            lastErrorMessage = message
            val copy = callbacks.toList()
            callbacks.clear()
            copy
        }
        for (callback in snapshot) {
            callback.onError(code, message)
        }
        // 中途失败（取消 / 解码失败）时当前那条的临时文件还在，收尾一并清掉
        cleanupTempDir()
    }

    /* ---------------------------------------- *
     * 回调接口
     * ---------------------------------------- */

    interface TransferRecordFileTaskCallback {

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
         * @param successCount 成功落库的条数，界面拿它报「N 个文件已传输完成」
         */
        fun onFinish(successCount: Int)

        fun onError(code: Int, message: String)
    }

    /**
     * 跳过原因
     *
     * 每种原因的用户可操作性完全不同（文件太长 / 设备端文件坏了 / 本地库写不进去 / 链路瞬时失败），
     * 提示文案必须分开，不能合成一条「导入失败」。
     */
    enum class SkipReason {

        /** 体积超限，见 [MAX_PCM_BYTES] */
        TOO_LONG,

        /** 设备明确回报读不出来（文件本身的问题），见 [isDeviceSideFileError] */
        READ_FAILED,

        /** 链路瞬时失败（超时 / 断连 / 设备忙），可重试，见 [isDeviceSideFileError] */
        TRANSIENT_FAILED,

        /** 本地落库失败，见 [skipWriteFailedFile] */
        WRITE_FAILED,
    }
}
