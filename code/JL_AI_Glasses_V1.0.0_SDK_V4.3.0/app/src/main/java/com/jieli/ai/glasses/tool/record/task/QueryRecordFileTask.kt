package com.jieli.ai.glasses.tool.record.task

import android.bluetooth.BluetoothDevice
import android.os.Handler
import android.os.Looper
import com.jieli.ai.glasses.tool.record.bean.RecordInfo
import com.jieli.ai.glasses.tool.record.manager.RecordFileManager
import com.jieli.ai.glasses.tool.record.uitl.RecordFileNameUtil
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.impl.rcsp.RCSPController
import com.jieli.bluetooth.impl.rcsp.record.RecordFileOpImpl
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.filebrowse.bean.RegFile
import com.jieli.filebrowse.bean.SDCardBean
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 查询录音文件有没有更新
 *
 * @author zhanghuanming
 * @create 2026/8/24 11:19
 */
class QueryRecordFileTask(private val rcspController: RCSPController) : Runnable {

    companion object {

        private const val TAG = "QueryRecordFileTask"

        /** 默认录音文件夹路径 */
        private val RECORD_PATHS = arrayOf("JL_REC")
    }

    private val device: BluetoothDevice? = rcspController.usingDevice

    private val recordFileOp: RecordFileOpImpl = RecordFileOpImpl.instance(rcspController.rcspOp)

    /**
     * 本地库比对用的 IO 线程
     *
     * [RecordFileManager.getAllRecords] 是阻塞读库（见其 KDoc），而设备端查询的回调跑在主线程。
     * 数据层现在会把 DAO 访问投到自己的 DB 线程，但把整段比对放在这里，回调线程就不必阻塞等查库。
     */
    private val ioExecutor: ExecutorService =
        Executors.newSingleThreadExecutor { r -> Thread(r, "QueryRecordFileTask-IO") }

    /**
     * 结果回投用的主线程 Handler（回调链终点是 LiveData）
     */
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * 查询任务回调列表（支持多个监听者，任务执行期间可动态追加）
     */
    private val callbacks = mutableListOf<QueryRecordFileTaskCallback>()

    /**
     * 回调列表锁：保证 addCallback 与任务结束时的快照/清空互斥，避免监听者挂起或丢失
     */
    private val callbackLock = Any()

    /**
     * 任务是否已结束（完成或出错）
     */
    @Volatile
    private var finished = false

    /**
     * 上次查询结果（任务结束后 addCallback 时回放）
     */
    private var lastNewFiles: List<RegFile>? = null

    /**
     * 上次错误信息（任务出错后 addCallback 时回放）
     */
    private var lastErrorCode = 0

    private var lastErrorMessage: String? = null

    /**
     * 任务是否已结束（完成或出错）
     */
    val isFinished: Boolean
        get() = finished

    override fun run() {
        execute()
    }

    /**
     * 追加一个查询任务回调（任务执行期间可动态添加，用于"继续监听当前查询任务"）。
     *
     * 若任务已结束，则立即回放结果/错误回调，保证监听者不会挂起。
     *
     * @param callback 查询任务回调
     */
    fun addCallback(callback: QueryRecordFileTaskCallback?) {
        if (callback == null) return
        var replayFound = false
        var replayError = false
        var files: List<RegFile>? = null
        var errCode = 0
        var errMsg: String? = null
        synchronized(callbackLock) {
            val errorMessage = lastErrorMessage
            if (finished && errorMessage != null) {
                replayError = true
                errCode = lastErrorCode
                errMsg = errorMessage
            } else if (finished) {
                replayFound = true
                files = lastNewFiles
            } else {
                callbacks.add(callback)
            }
        }
        if (replayFound) {
            callback.onFoundNewFiles(files ?: emptyList())
        } else if (replayError) {
            callback.onError(errCode, errMsg ?: "")
        }
    }

    /**
     * 异步执行任务
     */
    fun execute() {
        // 先查询设备端文件列表
        queryDeviceRecordFileList(object : OnRcspActionCallback<List<RegFile>> {

            override fun onSuccess(device: BluetoothDevice?, deviceFiles: List<RegFile>?) {
                // 比对要读本地库（阻塞），整段挪到 IO 线程；再回主线程投递，与 addCallback
                // 的回放路径保持同线程，免得 finished 标记和回调顺序错位
                ioExecutor.execute {
                    val localRecords = queryLocalRecordFileList()
                    val newFiles = findNewFiles(deviceFiles, localRecords)
                    mainHandler.post {
                        if (newFiles.isNotEmpty()) {
                            JL_Log.i(TAG, "execute", "发现 ${newFiles.size} 个新录音文件")
                            notifyFoundNewFile(newFiles)
                        } else {
                            JL_Log.i(TAG, "execute", "没有发现新录音文件")
                            notifyFoundNewFile(emptyList())
                        }
                    }
                }
            }

            override fun onError(device: BluetoothDevice?, error: BaseError?) {
                val code = error?.code ?: ErrorCode.ERR_OTHER
                val msg = error?.message ?: "查询设备录音文件列表失败"
                JL_Log.e(TAG, "execute", "queryDeviceRecordFileList error: $code, $msg")
                notifyError(code, msg)
            }
        })
    }

    /* ---------------------------------------- *
     * 查询方法
     * ---------------------------------------- */

    private fun queryDeviceRecordFileList(callback: OnRcspActionCallback<List<RegFile>>?) {
        val targetStorage = getTargetStorage(device)
        if (null == targetStorage) {
            JL_Log.d(TAG, "queryDeviceRecordFileList", "Not found valid storage.")
            callback?.onSuccess(device, emptyList())
            return
        }
        JL_Log.d(TAG, "queryDeviceRecordFileList", "targetStorage: ${targetStorage.name}")
        recordFileOp.setRecordFolder(targetStorage.devHandler, RECORD_PATHS)
        recordFileOp.queryRecordFileList(
            device,
            true,
            RecordFileNameUtil.RECORD_PREFIXES,
            object : OnRcspActionCallback<List<RegFile>> {

                override fun onSuccess(device: BluetoothDevice?, message: List<RegFile>?) {
                    JL_Log.i(TAG, "queryDeviceRecordFileList", "设备端录音文件数量: ${message?.size ?: 0}")
                    callback?.onSuccess(device, message)
                }

                override fun onError(device: BluetoothDevice?, error: BaseError?) {
                    JL_Log.e(TAG, "queryDeviceRecordFileList", "查询设备录音文件列表失败: $error")
                    callback?.onError(device, error)
                }
            }
        )
    }

    private fun queryLocalRecordFileList(): List<RecordInfo> {
        val localList = RecordFileManager.getInstance().getAllRecords()
        JL_Log.i(TAG, "queryLocalRecordFileList", "本地录音文件数量: ${localList.size}")
        return localList
    }

    private fun getOnlineStorages(device: BluetoothDevice?): List<SDCardBean> {
        if (device == null) return emptyList()
        return recordFileOp.getOnlineStorages(device)
    }

    private fun getTargetStorage(device: BluetoothDevice?): SDCardBean? {
        val storages = getOnlineStorages(device)
        if (storages.isEmpty()) return null
        var target = storages[0]
        if (storages.size > 1) {
            for (storage in storages) {
                if (storage.index == SDCardBean.INDEX_SD0 || storage.index == SDCardBean.INDEX_SD1) {
                    target = storage
                    break
                }
            }
        }
        return target
    }

    /* ---------------------------------------- *
     * 对比逻辑
     * ---------------------------------------- */

    /**
     * 对比设备端和本地录音文件列表，找出新增的文件
     *
     * **必须按设备文件名去重**：设备端分页会重复返回页边界的条目（上一页的最后一条就是下一页的
     * 第一条，见 SDK `RecordFileOpImpl.loadFiles` 的 offset 计算），同一条录音会连着出现两次，
     * 而 SDK 那层对列录音文件的路径**不做查重**。不去重的话，同一条会被下载两遍、在同一个录音
     * 目录里落下两个 WAV（库里只留后一条，前一条成孤儿），还白等一遍解码转码。
     */
    private fun findNewFiles(
        deviceFiles: List<RegFile>?,
        localRecords: List<RecordInfo>?
    ): List<RegFile> {
        if (deviceFiles.isNullOrEmpty()) return emptyList()

        val seenFileNames = HashSet<String>()
        //本地一条记录都没有时不用比名字，但重复条目照样要丢掉
        if (localRecords.isNullOrEmpty()) {
            return deviceFiles.filter { seenFileNames.add(it.name) }
        }

        // 构建本地记录索引：**设备文件名就是设备侧的唯一标识**，直接按名字比对
        // （早先用 type_timestamp_cluster 拼代理键，是元数据只在磁盘、拿不到文件名时的将就）
        val localFileNames = localRecords.mapTo(HashSet()) { it.deviceFileName }

        // 筛选新增文件
        val newFiles = mutableListOf<RegFile>()
        for (file in deviceFiles) {
            val fileName = file.name
            if (!RecordFileNameUtil.isRecordFile(fileName)) continue
            if (localFileNames.contains(fileName)) continue
            if (!seenFileNames.add(fileName)) {
                JL_Log.w(TAG, "findNewFiles", "设备端重复返回同一条录音，已跳过: $fileName")
                continue
            }

            newFiles.add(file)
            JL_Log.d(
                TAG, "findNewFiles",
                "发现新文件: $fileName, cluster=${file.cluster}"
            )
        }

        return newFiles
    }

    /* ---------------------------------------- *
     * 回调通知
     * ---------------------------------------- */

    private fun notifyFoundNewFile(newFiles: List<RegFile>) {
        val snapshot = synchronized(callbackLock) {
            finished = true
            lastNewFiles = newFiles
            val copy = callbacks.toList()
            callbacks.clear()
            copy
        }
        for (callback in snapshot) {
            callback.onFoundNewFiles(newFiles)
        }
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
    }

    /* ---------------------------------------- *
     * 回调接口
     * ---------------------------------------- */

    interface QueryRecordFileTaskCallback {

        fun onFoundNewFiles(newFiles: List<RegFile>)

        fun onError(code: Int, message: String)
    }
}
