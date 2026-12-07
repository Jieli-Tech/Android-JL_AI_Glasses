package com.jieli.ai.glasses.data.local.repository

import android.text.TextUtils
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.data.constant.Constants as GlassesConstants
import com.jieli.ai.glasses.data.local.AppDatabase
import com.jieli.ai.glasses.data.local.dao.TranslationDao
import com.jieli.ai.glasses.data.model.translation.TranslationRecord
import com.jieli.ai.glasses.data.model.translation.TranslationSession
import com.jieli.ai.glasses.data.model.translation.TranslationSessionRecord
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.ai.glasses.util.TranslateUtil
import com.jieli.bluetooth.utils.JL_Log
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * TranslationRepository
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 翻译功能存储器
 */
class TranslationRepository private constructor(database: AppDatabase) {

    companion object {
        private const val TAG = "TranslationRepository"

        @Volatile
        private var instance: TranslationRepository? = null

        fun getInstance(): TranslationRepository {
            return instance ?: synchronized(this) {
                instance ?: TranslationRepository(
                    AppDatabase.getInstance(GlassesApplication.application)
                ).also { instance = it }
            }
        }
    }

    private val dao: TranslationDao = database.translationDao()
    private val service: ExecutorService = Executors.newSingleThreadExecutor()

    fun getDao(): TranslationDao = dao

    private fun executeTask(task: Runnable) {
        if (service.isShutdown) {
            JL_Log.i(TAG, "executeTask", "service is shutdown.")
            return
        }
        service.execute(task)
    }

    // ============================================================
    // TranslationSession
    // ============================================================

    fun addTranslationSession(session: TranslationSession, callback: ((Int) -> Unit)? = null) {
        executeTask {
            val id = dao.insertTranslationSession(session)
            val sessionId = id.toInt()
            callback?.invoke(sessionId)
        }
    }

    fun removeTranslationSession(sessionId: Int, callback: ((Boolean) -> Unit)? = null) {
        executeTask {
            callback?.invoke(removeSessionRecord(sessionId))
        }
    }

    fun removeTranslationSession(sessionIds: List<Int>, callback: ((Map<Int, Boolean>) -> Unit)? = null) {
        if (sessionIds.isEmpty()) {
            callback?.invoke(emptyMap())
            return
        }
        executeTask {
            val map = mutableMapOf<Int, Boolean>()
            for (id in sessionIds) {
                val ret = removeSessionRecord(id)
                map[id] = ret
            }
            callback?.invoke(map)
        }
    }

    fun updateTranslationSession(session: TranslationSession, callback: ((Boolean) -> Unit)? = null) {
        executeTask {
            val count = dao.updateTranslationSession(session)
            callback?.invoke(count > 0)
        }
    }

    fun updateSessionEndTime(sessionId: Int, endTime: Long, callback: ((Boolean) -> Unit)? = null) {
        executeTask {
            val session = dao.queryTranslationSessionById(sessionId)
            if (session == null) {
                callback?.invoke(false)
                return@executeTask
            }
            val updatedSession = session.copy(endTime = endTime)
            val count = dao.updateTranslationSession(updatedSession)
            callback?.invoke(count > 0)
        }
    }

    fun queryTranslationSession(sessionId: Int, callback: ((TranslationSession?) -> Unit)? = null) {
        executeTask {
            val session = dao.queryTranslationSessionById(sessionId)
            callback?.invoke(session)
        }
    }

    fun queryTranslationSessions(
        mode: Int,
        startTime: Long,
        endTime: Long,
        callback: ((List<TranslationSession>) -> Unit)? = null
    ) {
        executeTask {
            val list = if (mode == 0xFF) {
                dao.queryTranslationSessionsByTime(startTime, endTime)
            } else {
                dao.queryTranslationSessionsByTime(mode, startTime, endTime)
            }
            callback?.invoke(list)
        }
    }

    // ============================================================
    // TranslationRecord
    // ============================================================

    fun addTranslationRecord(record: TranslationRecord, callback: ((Int) -> Unit)? = null) {
        executeTask {
            // 插入失败也必须回调 (-1): 上层用「insert 在途」状态串行化保存,
            // 回调丢了会让这条记录链永远停在提交中, 后续合并结果再也不会落库
            val recordId = try {
                dao.insertTranslationRecord(record).toInt()
            } catch (e: Exception) {
                JL_Log.w(TAG, "addTranslationRecord", "insert record failed. ${e.message}")
                -1
            }
            callback?.invoke(recordId)
        }
    }

    fun removeTranslationRecord(record: TranslationRecord, callback: ((Boolean) -> Unit)? = null) {
        executeTask {
            val count = dao.deleteTranslationRecord(record)
            callback?.invoke(count > 0)
        }
    }

    fun updateTranslationRecord(record: TranslationRecord, callback: ((Boolean) -> Unit)? = null) {
        executeTask {
            val count = dao.updateTranslationRecord(record)
            callback?.invoke(count > 0)
        }
    }

    /**
     * 删除指定设备的全部翻译数据 (会议 + 记录)
     *
     * 设备从配对历史中被移除 (解除配对 / 恢复出厂设置) 时调用, 见 `GlassesViewModel.onHistoryBluetoothDeviceChange`。
     * 记录引用的音频文件由 `DeviceDataCleaner` 随设备目录一并删除, 这里只负责库。
     *
     * @param macs 设备的全部地址 (见 `DeviceUtil.getHistoryDeviceAddresses`)
     * @param callback 删除的翻译记录行数回调
     */
    fun removeDeviceData(macs: List<String>, callback: ((Int) -> Unit)? = null) {
        if (macs.isEmpty()) {
            callback?.invoke(0)
            return
        }
        executeTask {
            callback?.invoke(dao.deleteAllByMac(macs))
        }
    }

    fun queryTranslationRecords(
        sessionId: Int,
        limit: Int = 0,
        callback: ((List<TranslationRecord>) -> Unit)? = null
    ) {
        executeTask {
            val list = if (limit > 0) {
                dao.queryTranslationRecordBySessionId(sessionId, limit)
            } else {
                dao.queryTranslationRecordBySessionId(sessionId)
            }
            callback?.invoke(list)
        }
    }

    // ============================================================
    // 组合查询
    // ============================================================

    fun querySessionRecord(
        sessionId: Int,
        callback: ((TranslationSessionRecord?) -> Unit)? = null
    ) {
        executeTask {
            val sessionRecord = dao.querySessionRecordBySessionId(sessionId)
            callback?.invoke(sessionRecord)
        }
    }

    fun querySessionRecordByTime(
        mode: Int,
        startTime: Long,
        endTime: Long,
        limit: Int = 0,
        callback: ((List<TranslationSessionRecord>) -> Unit)? = null
    ) {
        executeTask {
            val list = dao.querySessionRecordListByTime(mode, startTime, endTime, limit)
            callback?.invoke(list)
        }
    }

    /**
     * 从结束时间开始，按一个月为区间往前分页查询会议记录，直到达到pageLimit或查询到minStartTime为止。
     *
     * @param mode 翻译模式 <p> -1 表示所有翻译模式</p>
     * @param endTime 查询的结束时间戳
     * @param minStartTime 查询的最早开始时间戳
     * @param pageLimit 会议记录数量限制 <p>0表示不限制；大于0时累计达到该数量即停止查询，且最终结果不超过该数量</p>
     * @param callback 查询结果回调
     */
    fun querySessionRecords(
        mode: Int,
        endTime: Long,
        minStartTime: Long,
        pageLimit: Int,
        callback: ((List<TranslationSessionRecord>) -> Unit)? = null
    ) {
        executeTask {
            val list = mutableListOf<TranslationSessionRecord>()
            var queryEnd = endTime
            while (true) {
                var startTime = TranslateUtil.getBeforeMonthTime(queryEnd)
                val isLast = startTime <= minStartTime
                if (isLast) {
                    startTime = minStartTime
                }
                val records = dao.querySessionRecordListByTime(mode, startTime, queryEnd, pageLimit)
                list.addAll(records)
                if (isLast) break
                if (pageLimit > 0 && list.size >= pageLimit) break
                queryEnd = startTime
            }
            val result = if (pageLimit > 0 && list.size > pageLimit) list.take(pageLimit) else list
            callback?.invoke(result)
        }
    }

    // ============================================================
    // 内部操作
    // ============================================================

    /**
     * 清理指定设备翻译目录下、未被任何记录引用的临时音频文件。
     *
     * 合并相邻翻译音频后, 被合并的 wav 文件不再被记录引用, 在会话结束时统一删除。
     *
     * @param mac 设备地址
     * @param callback 删除文件数量回调
     */
    fun removeUnusedTranslationFiles(mac: String, callback: ((Int) -> Unit)? = null) {
        executeTask {
            val referencedPaths = mutableSetOf<String>()
            for (record in dao.queryAllTranslationRecords()) {
                if (!TextUtils.isEmpty(record.srcFilePath)) referencedPaths.add(record.srcFilePath)
                if (!TextUtils.isEmpty(record.destFilePath)) referencedPaths.add(record.destFilePath)
            }
            val dirPath = FileUtil.createFunctionFolder(
                GlassesApplication.application, mac, GlassesConstants.DIR_TRANSLATION
            )
            if (dirPath.isEmpty()) {
                callback?.invoke(0)
                return@executeTask
            }
            var deletedCount = 0
            File(dirPath).listFiles()?.forEach { file ->
                if (file.isFile && !referencedPaths.contains(file.absolutePath)) {
                    if (file.delete()) deletedCount++
                }
            }
            JL_Log.d(TAG, "removeUnusedTranslationFiles", "deleted : $deletedCount")
            callback?.invoke(deletedCount)
        }
    }

    private fun removeSessionRecord(sessionId: Int): Boolean {
        val records = dao.queryTranslationRecordBySessionId(sessionId)
        for (record in records) {
            val srcFilePath = record.srcFilePath
            if (!TextUtils.isEmpty(srcFilePath)) {
                File(srcFilePath).delete()
            }
            val destFilePath = record.destFilePath
            if (!TextUtils.isEmpty(destFilePath)) {
                File(destFilePath).delete()
            }
        }
        val ret = dao.deleteSessionAndRecordBySessionId(sessionId)
        JL_Log.d(TAG, "removeSessionRecord", "sessionId : $sessionId ---> $ret")
        return ret
    }
}
