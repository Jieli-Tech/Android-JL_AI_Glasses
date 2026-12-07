package com.jieli.ai.glasses.ui.mine.log

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.data.model.result.OpResult
import com.jieli.ai.glasses.util.CrashLogUtil
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.bluetooth.utils.JL_Log
import java.io.File

/**
 * @author zqjasonZhong
 * @since 2024/11/6
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 打印文件逻辑实现
 */
class LogFileViewModel : ViewModel() {

    companion object {

        const val OP_DELETE_FILE = 1

        const val OP_DELETE_FOLDER = 2

        /**
         * 日志文件的最小展示体积
         *
         * 太小的文件多半是创建后没写进内容的空壳，列出来只会干扰现场排查。
         */
        private const val MIN_LOG_FILE_SIZE = 1024L
    }

    val tag = LogFileViewModel::class.simpleName

    private val context = GlassesApplication.application

    val logFilesMLD = MutableLiveData<MutableList<File>>()
    val opResMLD = MutableLiveData<OpResult<Boolean>>()

    /**
     * 本次读取时外部存储是否可用
     *
     * 不可用时 SDK 会把日志写进内部 `files/logcat`（见 JL_Log.createFilePath 的兜底），界面上要说明一句，
     * 否则用户看到「日志存储位置」与列表对不上会以为是 App 把日志弄丢了。
     */
    private val _storageAvailableMLD = MutableLiveData<Boolean>()
    val storageAvailableMLD: LiveData<Boolean> = _storageAvailableMLD


    fun readLogFiles() {
        // 目录一次算清：每次 getSaveLogPath 都会尝试 mkdir，重复调用没有意义
        val dirs = resolveLogDirs()
        val storageAvailable = FileUtil.isExternalStorageAvailable(context)
        // 只在状态真的变化时更新：删除/清空日志后会重读，同值反复 set 会让界面重复弹提示
        if (_storageAvailableMLD.value != storageAvailable) {
            _storageAvailableMLD.value = storageAvailable
        }
        val files = dirs
            .filter { it.exists() }
            .flatMap { dir -> dir.listFiles()?.toList().orEmpty() }
            .filter {
                it.isFile && it.length() >= MIN_LOG_FILE_SIZE &&
                        it.name.endsWith(".txt", true)
            }
            .distinctBy { it.absolutePath }
            .sortedByDescending { it.lastModified() }
            .toMutableList()
        JL_Log.i(
            tag, "readLogFiles",
            "dirs=${dirs.map { it.absolutePath }}, files=${files.size}"
        )
        logFilesMLD.postValue(files)
    }

    fun deleteFile(filePath: String) {
        if (FileUtil.deleteFile(File(filePath))) {
            readLogFiles()
            return
        }
        opResMLD.postValue(
            OpResult(
                OP_DELETE_FILE,
                message = "Failed to delete File.\n filePath : $filePath",
                data = false
            )
        )
    }

    fun clearLog() {
        val dirs = resolveLogDirs()
        var failedPath: String? = null
        dirs.filter { it.exists() }.forEach { dir ->
            dir.listFiles()?.forEach { file ->
                // 只删 .txt：日志目录里不该有别的文件，但保留目录本身，避免误删 filesDir 下的其他内容
                if (file.isFile && file.name.endsWith(".txt", true) && !file.delete()) {
                    failedPath = file.path
                }
            }
        }
        JL_Log.i(tag, "clearLog", "dirs=${dirs.map { it.absolutePath }}, failed=$failedPath")
        if (failedPath == null) {
            logFilesMLD.postValue(mutableListOf())
            return
        }
        opResMLD.postValue(
            OpResult(
                OP_DELETE_FOLDER,
                message = "Failed to delete Folder.\n filePath : $failedPath",
                data = false
            )
        )
    }

    /**
     * 所有可能存放日志的目录
     *
     * 外部存储正常时日志与崩溃栈都在 [JL_Log.getSaveLogPath]；外部存储不可用时 SDK 已把日志目录
     * 兜底到内部 `files/logcat`、崩溃栈在 [CrashLogUtil.DIR_CRASH]，两个都要列，
     * 否则现场最关键的兜底日志会「明明写了却看不见」。
     */
    private fun resolveLogDirs(): List<File> {
        val dirs = mutableListOf<File>()
        JL_Log.getSaveLogPath(context)?.let { dirs.add(File(it)) }
        dirs.add(File(context.filesDir, CrashLogUtil.DIR_CRASH))
        return dirs.distinctBy { it.absolutePath }
    }
}
