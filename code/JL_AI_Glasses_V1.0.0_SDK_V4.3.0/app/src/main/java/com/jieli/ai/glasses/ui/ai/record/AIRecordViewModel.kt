package com.jieli.ai.glasses.ui.ai.record

import android.bluetooth.BluetoothDevice
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.ai.AIRecordItem
import com.jieli.ai.glasses.data.model.record.RecordType
import com.jieli.ai.glasses.tool.ai.doubao.recognition.model.TranscribeAudioParam
import com.jieli.ai.glasses.tool.record.AIRecordManager
import com.jieli.ai.glasses.tool.record.bean.RecordInfo
import com.jieli.ai.glasses.tool.record.manager.RecordFileManager
import com.jieli.ai.glasses.tool.record.task.TransferRecordFileTask.SkipReason

import com.jieli.ai.glasses.ui.base.BaseViewModel
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.bluetooth.bean.av.RecordAudioSettings
import com.jieli.bluetooth.bean.av.RecordVideoSettings
import com.jieli.bluetooth.bean.av.RecordingAudioState
import com.jieli.bluetooth.bean.av.RecordingVideoState
import com.jieli.bluetooth.bean.av.ResourceMessage
import com.jieli.bluetooth.bean.command.av.AudioVideoCtrlCmd
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.impl.rcsp.RCSPController
import com.jieli.bluetooth.impl.rcsp.av.AudioVideoCtrlImpl
import com.jieli.bluetooth.interfaces.rcsp.av.OnAudioVideoEventCallback
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspCallback
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.filebrowse.bean.RegFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * AI录音 ViewModel
 *
 * @author zhanghuanming
 * @create 2026/8/7
 * @note 负责本地录音列表的分页读取、分类过滤，以及设备端录音文件的查询/下载转发。界面只观察
 *       [pageMLD] / [loadingMLD] 去渲染，不自己判「第一页还是追加」，也不再自己串回调。
 *
 *       **分页是内存里的**：录音条数远小于相册，一次读库拿到全量快照，再按 [PAGE_SIZE] 切页即可，
 *       不需要相册那种逐目录惰性读盘的 Pager。
 */
enum class FileCategory { ALL, LIVE_RECORD, CALL_RECORD }

private const val TAG = "AIRecordViewModel"

class AIRecordViewModel : BaseViewModel() {

    companion object {
        /** 每页加载数量 */
        const val PAGE_SIZE = 20
    }

    private val recordFileManager: RecordFileManager = RecordFileManager.getInstance()

    /**
     * 音视频控制实现体
     *
     * 它是**全局单例**（眼镜页也在用），所以本 VM 只增删自己的回调、**不调 destroy()**。
     */
    private var avCtrlImpl: AudioVideoCtrlImpl? = null

    /**
     * 新到的一页
     *
     * @param items       本页条目（已按当前分类过滤）
     * @param isFirstPage 是否是第一页（界面据此决定整体替换还是追加）
     * @param isEnd       是否已读到底
     */
    private val _pageMLD = MutableLiveData<AIRecordPage>()
    val pageMLD: LiveData<AIRecordPage> = _pageMLD

    /**
     * 是否正在读页
     *
     * 首屏由界面用全屏 loading 呈现，翻页则由页脚转圈——具体怎么画是界面的事，这里只报事实。
     */
    private val _loadingMLD = MutableLiveData(false)
    val loadingMLD: LiveData<Boolean> = _loadingMLD

    /**
     * 设备端录音目录的查询结果
     *
     * 进界面、下拉、设备上报资源变化都汇到这里，界面只观察它去画导入栏与提示。
     */
    private val _deviceFilesMLD = MutableLiveData<AIRecordQueryResult>()
    val deviceFilesMLD: LiveData<AIRecordQueryResult> = _deviceFilesMLD

    /**
     * 导入进度
     */
    private val _importProgressMLD = MutableLiveData<ImportProgress>()
    val importProgressMLD: LiveData<ImportProgress> = _importProgressMLD

    /**
     * 导入收尾（成功 / 中途失败）
     */
    private val _importResultMLD = MutableLiveData<ImportResult>()
    val importResultMLD: LiveData<ImportResult> = _importResultMLD

    /**
     * 是否正在导入
     *
     * 界面据此画进度栏，并在传输期间拦掉编辑 / 切分类 / 下拉等操作。
     */
    private val _importingMLD = MutableLiveData(false)
    val importingMLD: LiveData<Boolean> = _importingMLD

    /**
     * 转写收尾（成功 / 失败）
     */
    private val _transcribeResultMLD = MutableLiveData<TranscribeResult>()
    val transcribeResultMLD: LiveData<TranscribeResult> = _transcribeResultMLD

    /**
     * 删除收尾
     */
    private val _deleteResultMLD = MutableLiveData<DeleteResult>()
    val deleteResultMLD: LiveData<DeleteResult> = _deleteResultMLD

    /**
     * 外部存储不可用（一次性事件）
     *
     * 存储不可用时本地录音一条也读不出来、导入也落不了盘。没有这条提示，用户只看到空列表，
     * 会以为录音被弄丢了。界面消费后要调 [consumeStorageUnavailable] 清掉，避免页面重建重复弹。
     */
    private val _storageUnavailableMLD = MutableLiveData<Boolean>()
    val storageUnavailableMLD: LiveData<Boolean> = _storageUnavailableMLD

    /**
     * 已扫描到的全部记录（按录音时间倒序的内存快照，分页只读不删）
     */
    private val fileInfoList = mutableListOf<RecordInfo>()

    /**
     * 当前分类，null = 全部
     */
    private var currentFilter: FileCategory? = null

    /**
     * 分页游标：已读页数
     */
    private var currentPage = 0

    /**
     * 是否有一页正在读
     *
     * 页脚自动加载与切分类都会触发 [loadNextPage]，靠它去重。主线程独占。
     */
    private var isPageLoading = false

    /**
     * 存储不可用是否已经提示过
     *
     * [refresh] 会被列表变化反复触发，没有这层去重会每刷新一次弹一次。
     */
    private var storageUnavailableNotified = false

    /**
     * 代次号，每次重扫 / 游标归零自增
     *
     * 读页虽然只碰内存，但仍可能刚好在 [refresh] / [resetPaging] 归零游标之后才走到提交那一步。
     * 提交前比对代次号就能把这类结果丢掉，避免它把刚归零的游标又写回去。
     */
    private var generation = 0

    /**
     * 保护 [fileInfoList] / [currentPage] / [generation]
     */
    private val lock = Any()

    /**
     * 本次导入体积超限被跳过的条数，导入收尾时统一回报
     */
    private var skippedCount = 0

    /**
     * 本次导入因设备端读取失败被跳过的条数
     *
     * 与 [skippedCount] 分开统计：「文件太长」和「设备端文件读不出来」对用户是两回事，
     * 合一个数就只能共用一条「文件过大」的提示，等于把真实原因说错。
     */
    private var failedCount = 0

    /**
     * 本次导入因链路瞬时问题（超时 / 断连）失败、可重试的条数
     *
     * 和设备端「文件读不出来」分开：这类文件没坏，提示语要引导用户稍后重新导入，
     * 而不是让用户以为录音丢了。
     */
    private var transientFailedCount = 0

    /**
     * 本次导入因落库失败丢掉的条数
     *
     * 下载/解码/转封装都成功、只有本地库没写进去，提示语跟「设备端读不出来」不是一回事
     * （后者要用户换设备/重录，前者要查存储或重启 App）。
     */
    private var writeFailedCount = 0

    /**
     * 录音列表变化监听
     *
     * 新增/删除/重命名/转写收尾都会触发。**传输期间一律跳过**：导入 N 条录音会通知 N 次，每次都
     * 重载列表会让界面反复闪；收尾时由 [onImportFinished] 统一刷一次。
     *
     * 放在 [init] 之前：构造时就要注册它（见类成员排列规范 4.1-a）。
     */
    private val recordFileListener = object : RecordFileManager.RecordFileManagerListener {
        override fun onRecordInfoListChange() {
            if (isDownloading()) {
                JL_Log.d(TAG, "onRecordInfoListChange", "transferring, skip reload")
                return
            }
            JL_Log.d(TAG, "onRecordInfoListChange", "reload record list")
            invokeOnMain { refresh() }
        }
    }

    init {
        //用户目录随登录用户变化，读库前先定位；未登录或根不可用时是空目录，
        //[RecordFileManager.getAllRecords] 返回空列表（且不会做「无效记录清理」）
        recordFileManager.refreshUserDirectory(FileUtil.getBusinessRoot(getContext()))
        //列表变化（新增/删除/重命名/转写收尾）统一在这里收，界面只观察 [pageMLD] 重画
        recordFileManager.addRecordFileManagerListener(recordFileListener)
    }

    /**
     * 重载：重新扫描本地记录，游标归零，然后读第一页
     *
     * 进入页面、列表变化（新增/删除/重命名）、导入收尾时调用。
     *
     * **刻意不像 [loadNextPage] 那样被 [isPageLoading] 挡住**：重载是列表内容真的变了才触发的，必须能
     * 压过在跑的那一轮。[scanRecords] 会自增代次号，旧轮次的结果自然作废。
     */
    fun refresh() {
        //根和用户目录可能在 VM 构造后才就绪（登录完成/卷挂载/内部兜底落定），每次重扫前重新定位。
        //拿不到根时必须清空 userDir：沿用旧根会让 getAllRecords 把所有记录判成「文件不存在」并删库
        recordFileManager.refreshUserDirectory(FileUtil.getBusinessRoot(getContext()))
        checkStorageState()
        JL_Log.i(
            TAG, "refresh",
            "filter=$currentFilter, loaded=${getLoadedCount()}, loading=$isPageLoading"
        )
        isPageLoading = true
        _loadingMLD.value = true
        val requestFilter = currentFilter
        viewModelScope.launch {
            //重扫要读库，放 IO
            scanRecords()
            publishPage(requestFilter)
        }
    }

    /**
     * 读下一页
     *
     * 页脚滚到可见、上一页没填满屏幕、切分类之后都调它。触发点很多，靠 [isPageLoading] 去重。
     */
    fun loadNextPage() {
        if (isPageLoading) {
            //加载态卡死时列表会一直空着，这条日志是区分「没被触发」与「被挡掉」的唯一线索
            JL_Log.d(TAG, "loadNextPage", "previous round still running, ignore")
            return
        }
        isPageLoading = true
        _loadingMLD.value = true
        val requestFilter = currentFilter
        viewModelScope.launch { publishPage(requestFilter) }
    }

    /**
     * 切分类：更新分类并从头重读
     *
     * 分类只影响过滤，内存快照不动（见 [resetPaging]）。
     */
    fun setCategory(category: FileCategory) {
        if (currentFilter == category) return
        JL_Log.i(TAG, "setCategory", "category=$category")
        currentFilter = category
        resetPaging()
        loadNextPage()
    }

    /**
     * 游标归零
     *
     * **刻意不清 [fileInfoList]**（与相册不同）：录音的分类是纯过滤，快照本身与分类无关；真的换了
     * 存储走 [refresh]。
     *
     * 代次号要自增：可能正好有一个旧轮次读完、正要提交，不自增的话它会把刚归零的游标又写回去。
     * 还要**把加载态一并清掉**：被作废的那一轮读到结果就直接返回了，不会回来收尾。不在这里清的话，
     * [isPageLoading] 会永远是 true，后续 [loadNextPage] 全被挡住。
     */
    fun resetPaging() {
        synchronized(lock) {
            generation++
            currentPage = 0
        }
        isPageLoading = false
        _loadingMLD.value = false
    }

    /**
     * 获取已扫描的原始列表
     *
     * 返回副本：主线程的跳转（详情页）与 IO 的重扫会并发访问。
     */
    fun getFileInfoList(): List<RecordInfo> = synchronized(lock) { fileInfoList.toList() }

    /**
     * 删除指定录音记录
     *
     * @param deviceFileNames 要删除的记录标识（设备文件名，与列表 item.id 一致）
     */
    fun deleteRecords(deviceFileNames: List<String>) {
        if (deviceFileNames.isEmpty()) return
        viewModelScope.launch {
            val allSuccess = withContext(Dispatchers.IO) {
                var success = true
                val targets = synchronized(lock) {
                    fileInfoList.filter { it.deviceFileName in deviceFileNames }
                }
                for (record in targets) {
                    if (!recordFileManager.deleteRecord(record)) success = false
                }
                success
            }
            JL_Log.i(
                TAG, "deleteRecords",
                "删除完成: 请求 ${deviceFileNames.size} 条, 全部成功=$allSuccess"
            )
            _deleteResultMLD.value = DeleteResult(allSuccess, deviceFileNames.size)
        }
    }

    /**
     * 是否正在下载设备端录音文件
     */
    fun isDownloading(): Boolean = AIRecordManager.getInstance().isDownloading

    /**
     * 页面可见性变化（由页面在 onResume / onPause 调用）
     *
     * 可见时挂上设备资源通知与连接状态监听，并同步一次设备录音目录（此刻拿到的就是最新记录）；
     * 不可见时都摘掉，免得在别的页面上收到通知、把设备查询拉起来。
     */
    fun setPageVisible(visible: Boolean) {
        if (!visible) {
            unregisterAVEventCallback()
            unregisterConnectionCallback()
            return
        }
        registerAVEventCallback()
        registerConnectionCallback()
        syncDeviceRecordFiles()
    }

    /**
     * 挂上设备资源通知
     *
     * 只增删自己的回调，**不调 destroy()**：[AudioVideoCtrlImpl] 是全局单例，眼镜页也在用。
     */
    private fun registerAVEventCallback() {
        if (!RCSPController.isInit()) {
            JL_Log.w(TAG, "registerAVEventCallback", "rcsp is not initialized, skip.")
            return
        }
        val controller = RCSPController.getInstance() ?: return
        val device = controller.usingDevice
        if (device == null) {
            JL_Log.w(TAG, "registerAVEventCallback", "device is not connected, skip.")
            return
        }
        AudioVideoCtrlImpl.getInstance(controller.rcspOp, device).let {
            it.addOnAudioVideoEventCallback(avEventCallback)
            avCtrlImpl = it
        }
        JL_Log.i(TAG, "registerAVEventCallback", "device=${device.address}")
    }

    /**
     * 摘掉设备资源通知
     */
    private fun unregisterAVEventCallback() {
        if (avCtrlImpl == null) return
        avCtrlImpl?.removeOnAudioVideoEventCallback(avEventCallback)
        avCtrlImpl = null
        JL_Log.i(TAG, "unregisterAVEventCallback", "done.")
    }

    /**
     * 挂上设备连接状态监听
     */
    private fun registerConnectionCallback() {
        if (connectionCallbackRegistered) return
        if (!RCSPController.isInit()) {
            JL_Log.w(TAG, "registerConnectionCallback", "rcsp is not initialized, skip.")
            return
        }
        val controller = RCSPController.getInstance() ?: return
        controller.registerOnRcspCallback(connectionCallback)
        connectionCallbackRegistered = true
        JL_Log.i(TAG, "registerConnectionCallback", "done.")
    }

    /**
     * 摘掉设备连接状态监听
     */
    private fun unregisterConnectionCallback() {
        if (!connectionCallbackRegistered) return
        RCSPController.getInstance()?.unregisterOnRcspCallback(connectionCallback)
        connectionCallbackRegistered = false
        JL_Log.i(TAG, "unregisterConnectionCallback", "done.")
    }

    override fun destroy() {
        //VM 随页面销毁：把挂在单例上的监听都摘掉
        unregisterAVEventCallback()
        unregisterConnectionCallback()
        recordFileManager.removeRecordFileManagerListener(recordFileListener)
    }

    /**
     * 同步设备端录音目录
     *
     * 进页面、下拉、设备上报资源变化都走它，结果经 [deviceFilesMLD] 回给界面。
     */
    fun syncDeviceRecordFiles() {
        if (isDownloading()) {
            //设备端在传文件时不允许再触发别的设备流程
            JL_Log.i(TAG, "syncDeviceRecordFiles", "transferring, skip sync.")
            return
        }
        AIRecordManager.getInstance()
            .queryRecordFile(object : AIRecordManager.QueryRecordFileListener {
                override fun onFoundNewFiles(fileList: List<RegFile>?) {
                    val files = fileList.orEmpty()
                    JL_Log.i(TAG, "onFoundNewFiles", "发现新录音文件: ${files.size} 个")
                    invokeOnMain {
                        _deviceFilesMLD.value = AIRecordQueryResult(isSuccess = true, files = files)
                    }
                }

                override fun onError(code: Int, message: String?) {
                    //查询失败与「没有新文件」必须分开报：设备端录音目录不存在、存储器掉线、超时都会走
                    //这里，混成空列表的话界面只能提示「没有新的录音文件需要导入」，把真实原因吞掉
                    JL_Log.w(TAG, "onError", "查询新录音文件失败: code=$code, $message")
                    invokeOnMain {
                        _deviceFilesMLD.value =
                            AIRecordQueryResult(isSuccess = false, errorMessage = message)
                    }
                }
            })
    }

    /**
     * 开始导入用户勾选的设备录音文件
     */
    fun startImport(files: List<RegFile>) {
        if (files.isEmpty()) return
        JL_Log.i(TAG, "startImport", "开始导入 ${files.size} 个录音文件")
        skippedCount = 0
        failedCount = 0
        transientFailedCount = 0
        writeFailedCount = 0
        setImporting(true)
        // 先补一次 0 进度：导入栏的「1/N」与进度条只在收到进度回调时才画，而 ReadFileTask 的进度
        // 按整百分比去重（第一包 256 字节对几万字节的文件是 0%，与初始值相同会被跳过）。不下发的话
        // 首个文件卡在 0% 时界面只有「传输中」，用户看不到正在传第几个、也不知道有没有在动。
        _importProgressMLD.value = ImportProgress(0, 0, files.size)
        downloadRecordFile(files)
    }

    /**
     * 恢复导入监听（页面重建时下载仍在进行）
     */
    fun resumeImport() {
        if (!isDownloading()) return
        JL_Log.i(TAG, "resumeImport", "恢复导入中状态")
        setImporting(true)
        downloadRecordFile(null)
    }

    /**
     * 对单条录音发起转写
     *
     * 收尾经 [transcribeResultMLD] 回报；转写产物落了盘，列表里的「已转写」状态也跟着刷新。
     */
    fun transcribeAudio(param: TranscribeAudioParam, recordInfo: RecordInfo) {
        AIRecordManager.getInstance()
            .transcribeAudio(param, recordInfo, object : AIRecordManager.TranscribeListener {
                override fun onCompleted(record: RecordInfo?, subtitleFile: File?) {
                    recordFileManager.notifyRecordInfoListChange()
                    // 回读一次库再下发：入参 record 是**发起转写时**的快照，那时字幕还没生成，
                    // subtitleFile 是 null、transcribeResultCode 也没写回，而界面正是拿这两个字段决定
                    // 「有没有字幕、要不要跳详情页」，用快照会跳进一个空字幕的详情页。
                    // **回读必须留在本回调线程**：回读是阻塞查库，塞进 invokeOnMain 就是让主线程
                    // 等查库（数据层会兜底到 DB 线程，但等的是主线程）；而回调本身就在转写线程上，
                    // 直接读既拿得到最新值，也不卡 UI。
                    val latest = readLatest(record)
                    invokeOnMain {
                        _transcribeResultMLD.value =
                            TranscribeResult(latest, TranscribeResult.Outcome.SUCCESS)
                    }
                }

                override fun onNoSpeech(record: RecordInfo?) {
                    // 收尾已把字幕文件删掉、记录还原成未转写，列表的「已转写」角标要跟着退回
                    recordFileManager.notifyRecordInfoListChange()
                    JL_Log.i(TAG, "onNoSpeech", "未识别到说话人: ${record?.displayName}")
                    // 同 onCompleted：回读留在本回调线程，别让它阻塞主线程
                    val latest = readLatest(record)
                    invokeOnMain {
                        _transcribeResultMLD.value =
                            TranscribeResult(latest, TranscribeResult.Outcome.NO_SPEECH)
                    }
                }

                override fun onError(record: RecordInfo?, code: Int, message: String?) {
                    JL_Log.d(TAG, "onError", "转写失败: code=$code, message=$message")
                    invokeOnMain {
                        _transcribeResultMLD.value =
                            TranscribeResult(record, TranscribeResult.Outcome.FAILED)
                    }
                }
            })
    }

    /**
     * 取消转写（队列里排队的与正在跑的都会被取消）
     */
    fun cancelTranscription() {
        AIRecordManager.getInstance().cancelAll()
    }

    /**
     * 消费「存储不可用」提示
     *
     * 一次性事件：界面弹过之后就清掉，页面重建时不会重复弹。
     */
    fun consumeStorageUnavailable() {
        if (_storageUnavailableMLD.value != true) return
        _storageUnavailableMLD.value = false
    }

    /**
     * 检查外部存储并发出提示
     *
     * 存储不可用时本地录音目录解析不出来，列表必然是空的——不提示的话用户会以为录音丢了。
     * 用去重标志避免 [refresh] 被列表变化反复触发时每次都弹。
     */
    private fun checkStorageState() {
        //口径是「业务根可用」：内部兜底后录音功能正常，不该再报存储不可用
        val available = FileUtil.isBusinessStorageAvailable(getContext())
        if (available) {
            storageUnavailableNotified = false
            return
        }
        JL_Log.w(
            TAG, "checkStorageState",
            "business root unavailable, local record list will be empty"
        )
        if (storageUnavailableNotified) return
        storageUnavailableNotified = true
        _storageUnavailableMLD.value = true
    }

    /**
     * 下载设备端录音文件
     *
     * 若当前已有下载任务执行中，[downloadFileList] 会被忽略，监听挂到当前任务继续听。
     *
     * @param downloadFileList 待下载的文件列表（null = 只挂监听，用于"恢复"场景）
     */
    private fun downloadRecordFile(downloadFileList: List<RegFile>?) {
        // 业务根不可用时不能把空路径交给下载任务：那边只会报「输出目录为空」，用户既看不懂，
        // 也定位不到问题在手机存储上（见 TransferRecordFileTask 的参数校验）
        val outputPath = FileUtil.getBusinessRoot(getContext())?.path
        if (outputPath.isNullOrEmpty()) {
            JL_Log.w(TAG, "downloadRecordFile", "business root unavailable, abort import")
            setImporting(false)
            _importResultMLD.value = ImportResult(
                success = false,
                message = getContext().getString(R.string.storage_unavailable_tips)
            )
            return
        }
        AIRecordManager.getInstance().downloadRecordFile(downloadFileList, outputPath, importListener)
    }

    /**
     * 按身份回读一次当前记录
     *
     * 转写回调带的是**发起时**的快照，字幕路径与转写状态都是旧的；界面靠这两个字段决定「有没有字幕、
     * 要不要跳详情页」。回读不到（记录被删）时回落快照，让界面至少还能收尾。
     *
     * **阻塞读库，调用方应在非主线程**（数据层会兜底到 DB 线程，但调用方要阻塞等结果；
     * 主线程调用就是一次 UI 卡顿，见 [transcribeAudio] 的注释）。
     */
    private fun readLatest(record: RecordInfo?): RecordInfo? = record?.let {
        recordFileManager.getRecord(it.deviceAddress, it.deviceFileName)
    } ?: record

    private fun setImporting(importing: Boolean) {
        _importingMLD.value = importing
    }

    /**
     * 导入进度
     *
     * @param index 文件索引（从 0 开始）
     * @param progress 当前文件进度（0-100）
     */
    private fun onImportProgress(index: Int, progress: Int, total: Int) {
        _importProgressMLD.value = ImportProgress(index, progress, total)
    }

    /**
     * 导入收尾
     *
     * 列表刷新刻意放在这里而不是每条 `createRecord` 的回调里：导入 N 条会通知 N 次，逐条重载会让
     * 列表反复闪（见 [recordFileListener]）。
     */
    private fun onImportFinished(successCount: Int) {
        setImporting(false)
        val result = ImportResult(
            success = true,
            successCount = successCount,
            skippedCount = skippedCount,
            failedCount = failedCount,
            transientFailedCount = transientFailedCount,
            writeFailedCount = writeFailedCount,
        )
        skippedCount = 0
        failedCount = 0
        transientFailedCount = 0
        writeFailedCount = 0
        _importResultMLD.value = result
    }

    /**
     * 导入失败
     */
    private fun onImportFailed(message: String?) {
        setImporting(false)
        skippedCount = 0
        failedCount = 0
        transientFailedCount = 0
        writeFailedCount = 0
        _importResultMLD.value = ImportResult(success = false, message = message)
    }

    /**
     * 读一页并投递出去
     *
     * 必须在调用前把 [isPageLoading] 置位（由 [refresh] / [loadNextPage] 负责）。
     *
     * 作废分支**刻意不动加载态**：能走到作废，说明必然有一次更新的轮次（[resetPaging] 或 [refresh]）
     * 已经接手，由那一轮负责收尾；在这里写会把它的状态踩掉。
     */
    private suspend fun publishPage(requestFilter: FileCategory?) {
        val startGeneration = synchronized(lock) { generation }
        //第一页的判定要在读之前取，读完 currentPage 已经变了
        val isFirstPage = synchronized(lock) { currentPage == 0 }
        val items = withContext(Dispatchers.IO) { readPage(requestFilter, startGeneration) }
        if (items == null) {
            JL_Log.w(
                TAG, "publishPage",
                "page discarded for $requestFilter, isPageLoading=$isPageLoading"
            )
            return
        }
        isPageLoading = false
        // 顺序要紧：先把 loading 关掉再投页面。反过来的话全屏 loading 会盖在刚渲染的列表上
        _loadingMLD.value = false
        _pageMLD.value = AIRecordPage(
            items = items,
            isFirstPage = isFirstPage,
            isEnd = items.isEmpty(),
        )
        //「读到几条」是判断列表为空的第一个分水岭：这里没打出条目数，就说明卡在读页之前
        JL_Log.i(
            TAG, "publishPage",
            "publish ${items.size} items, isFirstPage=$isFirstPage, loaded=${getLoadedCount()}"
        )
    }

    /**
     * 读当前游标处的一页并推进游标
     *
     * @return 本页条目；已读到头时为空列表；**本次结果因中途被重置而作废时返回 null**
     */
    private fun readPage(filter: FileCategory?, startGeneration: Int): List<AIRecordItem>? =
        synchronized(lock) {
            if (generation != startGeneration) {
                JL_Log.w(TAG, "readPage", "discard stale page, generation changed")
                return null
            }
            val filtered = filteredList(filter)
            val start = currentPage * PAGE_SIZE
            if (start >= filtered.size) return emptyList()
            val end = minOf(start + PAGE_SIZE, filtered.size)
            currentPage++
            filtered.subList(start, end).map { it.toAIRecordItem() }
        }

    /**
     * 重新扫描本地记录并归零游标
     */
    private suspend fun scanRecords() {
        val records = withContext(Dispatchers.IO) { recordFileManager.getAllRecords() }
        synchronized(lock) {
            generation++
            currentPage = 0
            fileInfoList.clear()
            fileInfoList.addAll(records)
        }
        JL_Log.i(TAG, "scanRecords", "扫描完成: ${records.size} 条记录")
    }

    /**
     * 按当前分类过滤快照
     *
     * 返回新列表：调用方在持锁期间只做切片，给出去的是副本。
     */
    private fun filteredList(filter: FileCategory?): List<RecordInfo> = when (filter) {
        FileCategory.LIVE_RECORD -> fileInfoList.filter { it.type == RecordType.LIVE_RECORDING }
        FileCategory.CALL_RECORD -> fileInfoList.filter { it.type == RecordType.CALL_RECORDING }
        else -> fileInfoList.toList()
    }

    /**
     * 已读条数（日志用）
     */
    private fun getLoadedCount(): Int = synchronized(lock) { currentPage * PAGE_SIZE }

    /**
     * 在主线程执行回调
     */
    private fun invokeOnMain(block: () -> Unit) {
        viewModelScope.launch(Dispatchers.Main) { block() }
    }

    /**
     * 下载设备录音文件监听
     *
     * 回调在导入任务的 IO 线程触发（参数校验失败的提前退出分支可能在调用线程），
     * 统一切回主线程再写 LiveData。
     */
    private val importListener = object : AIRecordManager.DownloadRecordFileListener {
        override fun onProgress(index: Int, progress: Int, total: Int) {
            invokeOnMain { onImportProgress(index, progress, total) }
        }

        override fun onSkip(index: Int, fileName: String, reason: SkipReason) {
            JL_Log.w(TAG, "onSkip", "跳过录音文件: index=$index, fileName=$fileName, reason=$reason")
            invokeOnMain {
                when (reason) {
                    SkipReason.READ_FAILED -> failedCount++
                    SkipReason.TRANSIENT_FAILED -> transientFailedCount++
                    SkipReason.WRITE_FAILED -> writeFailedCount++
                    SkipReason.TOO_LONG -> skippedCount++
                }
            }
        }

        override fun onFinish(successCount: Int) {
            invokeOnMain { onImportFinished(successCount) }
        }

        override fun onError(code: Int, message: String?) {
            JL_Log.w(TAG, "onError", "下载录音文件失败: code=$code, $message")
            invokeOnMain { onImportFailed(message) }
        }
    }

    /**
     * 设备端音视频事件回调
     *
     * 只关心资源上报：设备每录完一段会经 0x2C `OP_NOTIFY_RESOURCE_MSG` 通知，`resource.op` 用的是
     * [AudioVideoCtrlCmd] 的操作码（录音 = [AudioVideoCtrlCmd.OP_START_AUDIO_RECORDING]，与
     * `fileType` 无关）。收到就自动同步一次设备录音目录，不等用户下拉。
     */
    private val avEventCallback = object : OnAudioVideoEventCallback {

        override fun onResourceMessageChange(device: BluetoothDevice, resource: ResourceMessage) {
            JL_Log.d(
                TAG, "onResourceMessageChange",
                "op=${resource.op}, fileType=${resource.fileType}"
            )
            if (resource.op != AudioVideoCtrlCmd.OP_START_AUDIO_RECORDING) return
            syncDeviceRecordFiles()
        }

        override fun onRecordVideoSettingsChange(
            device: BluetoothDevice,
            settings: RecordVideoSettings
        ) = Unit

        override fun onRecordingVideoStateChange(
            device: BluetoothDevice,
            state: RecordingVideoState
        ) = Unit

        override fun onRecordAudioSettingsChange(
            device: BluetoothDevice,
            settings: RecordAudioSettings
        ) = Unit

        override fun onRecordingAudioStateChange(
            device: BluetoothDevice,
            state: RecordingAudioState
        ) = Unit
    }

    /**
     * 设备连接状态回调
     *
     * 断开时把导入入口收掉：导入栏的显示依据是 [deviceFilesMLD] 的结果，而断开本身不产生新结果 ——
     * 不主动推一次的话，界面上会一直挂着「有 N 个新录音」的入口，点进去只能失败。
     */
    private val connectionCallback = object : OnRcspCallback() {

        override fun onConnectStateChange(device: BluetoothDevice?, status: Int) {
            if (null == device || status == StateCode.CONNECTION_OK) return
            JL_Log.w(TAG, "onConnectStateChange", "设备已断开，收起导入入口. status=$status")
            // 导入失败名单是「本次连接」的：断开就作废，重连后设备端可能已经变了
            // （固件修了、用户把坏文件删了），得给它一次重新尝试的机会
            AIRecordManager.getInstance().clearFailedFileNames()
            invokeOnMain {
                _deviceFilesMLD.value =
                    AIRecordQueryResult(isSuccess = false, errorMessage = "device disconnected")
            }
        }
    }

    /**
     * 连接回调是否已挂上
     *
     * [setPageVisible] 每次 onResume 都会调，不记状态会重复注册、断开事件收到多遍
     */
    private var connectionCallbackRegistered = false

    /**
     * 一次导入的进度
     *
     * @param index    文件索引（从 0 开始）
     * @param progress 当前文件进度（0-100）
     * @param total    本次导入的文件总数
     */
    data class ImportProgress(val index: Int, val progress: Int, val total: Int)

    /**
     * 一次导入的结果
     *
     * @param success         是否成功收尾；false 表示中途失败/掉线
     * @param successCount    成功落库的条数（不是提交下载的条数）
     * @param skippedCount    因体积超限被跳过的条数
     * @param failedCount     因设备端读取失败被跳过的条数（文件本身的问题，已进失败名单）
     * @param transientFailedCount 因超时/断连被跳过、可重试的条数
     * @param writeFailedCount 因本地落库失败丢掉的条数
     * @param message         失败原因（SDK 给的是英文，界面自行决定要不要展示）
     */
    data class ImportResult(
        val success: Boolean,
        val successCount: Int = 0,
        val skippedCount: Int = 0,
        val failedCount: Int = 0,
        val transientFailedCount: Int = 0,
        val writeFailedCount: Int = 0,
        val message: String? = null,
    )

    /**
     * 一次转写的结果
     */
    data class TranscribeResult(val record: RecordInfo?, val outcome: Outcome) {

        /**
         * 转写的三种结局
         *
         * 把「没识别到说话人」单列，是因为它既不是成功也不是失败：字幕没产出、记录被还原成未转写
         * （见 `TranscribeAudioTask.clearTranscription`），重试多少次都是同一结果 —— 界面该说的是
         * 「未识别到说话人」，而不是「转写成功」（那样会切到一片空白的字幕）或「转写失败」（会让
         * 用户以为网络/鉴权出了问题，一直重试）。
         */
        enum class Outcome {
            /** 转写成功 */
            SUCCESS,

            /** 静音 / 没识别到说话人 */
            NO_SPEECH,

            /** 转写失败（鉴权、网络、文件等） */
            FAILED
        }
    }

    /**
     * 一次删除的结果
     *
     * @param success 是否全部删成功；false 表示有记录没删掉
     * @param count   本次提交删除的条数
     */
    data class DeleteResult(val success: Boolean, val count: Int)

    /**
     * 一次分页的结果
     *
     * @param items       本页条目（已按当前分类过滤）
     * @param isFirstPage 是否是第一页（界面据此决定整体替换还是追加）
     * @param isEnd       是否已读到底
     */
    data class AIRecordPage(
        val items: List<AIRecordItem>,
        val isFirstPage: Boolean,
        val isEnd: Boolean,
    )

    /**
     * 一次「查询设备端录音文件」的结果
     *
     * @param isSuccess    查询是否成功；false 时 [files] 恒为空，[errorMessage] 给出原因
     * @param files        查到的新文件（成功但为空 = 设备端确实没有新录音）
     * @param errorMessage 失败原因（SDK 给的是英文，界面自行决定要不要展示）
     */
    data class AIRecordQueryResult(
        val isSuccess: Boolean,
        val files: List<RegFile> = emptyList(),
        val errorMessage: String? = null,
    )
}

/**
 * RecordInfo → AIRecordItem 转换
 */
private fun RecordInfo.toAIRecordItem() = AIRecordItem(
    id = deviceFileName,
    type = type,
    name = displayName,
    date = dateFormatted,
    duration = durationFormatted,
    hasTranscription = hasTranscription
)
