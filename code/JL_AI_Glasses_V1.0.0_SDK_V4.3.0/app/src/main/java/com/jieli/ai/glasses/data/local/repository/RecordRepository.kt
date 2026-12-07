package com.jieli.ai.glasses.data.local.repository

import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.data.local.AppDatabase
import com.jieli.ai.glasses.data.local.dao.RecordInfoDao
import com.jieli.ai.glasses.data.model.record.RecordInfoEntity
import com.jieli.bluetooth.utils.JL_Log
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * RecordRepository
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/10/14
 * note: 录音记录的仓库。
 *
 * **读写都是阻塞的**：录音的写操作（新建 / 删除 / 重命名）紧接着就要通知界面刷新，异步写会让界面
 * 读到还没落库的旧状态（删掉的记录又冒出来）。所以 API 保持同步、返回值即结果。
 *
 * **但线程不交给调用方赌**：所有 DAO 访问统一经 [runOnDb] 投到 [dbExecutor]（与
 * [TranslationRepository] 的单线程 service 同一个思路：库访问只认自己的线程），调用方阻塞等结果。
 * 绝不能像以前那样让 Room 在主线程抛 `Cannot access database on the main thread`、被降级成
 * 空表/false 后静默丢数据。反例：`jl_audio_decode` V2.2.0 把文件解码的完成回调从 native 线程搬到了
 * 主线程，录音导入每条都「下载成功、落库失败、列表 0 条」（2026-11-19 日志）。
 *
 * 查库失败一律降级（空列表 / false）而不是抛出去：录音列表宁可少几条，也不该让整个页面崩掉。
 */
class RecordRepository private constructor(database: AppDatabase) {

    companion object {

        private const val TAG = "RecordRepository"

        @Volatile
        private var instance: RecordRepository? = null

        fun getInstance(): RecordRepository {
            return instance ?: synchronized(this) {
                instance ?: RecordRepository(
                    AppDatabase.getInstance(GlassesApplication.application)
                ).also { instance = it }
            }
        }
    }

    private val dao: RecordInfoDao = database.recordInfoDao()

    /**
     * [dbExecutor] 的工作线程，用于识别嵌套调用（见 [runOnDb]）
     *
     * 线程工厂在第一次投递时才执行，这里先声明的目的是让阅读顺序与使用顺序一致。
     */
    @Volatile
    private var dbThread: Thread? = null

    /**
     * 数据库单线程
     *
     * 每一次 DAO 访问都投到这里执行（见 [runOnDb]）。单线程而非线程池：访问必须按提交顺序串行，
     * 多线程会让「先删后读」这类编排出现乱序。
     */
    private val dbExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "RecordRepository-DB").also { dbThread = it }
    }

    /**
     * 全部记录，按录音时间倒序
     */
    fun getAll(): List<RecordInfoEntity> = try {
        runOnDb { dao.getAll() }
    } catch (e: IllegalStateException) {
        // 主线程访问已被 [runOnDb] 挡在数据层之外，走到这里说明是别的状态异常；仍**不能**降级成
        // 空表：「本地 0 条」和「真的没有记录」在调用方看来完全一样。QueryRecordFileTask 正是拿它
        // 跟设备端列表比对来找新文件的，空表会让设备端每一条都被反复判成新文件。
        JL_Log.e(TAG, "getAll", "访问数据库异常: $e")
        throw e
    } catch (e: Exception) {
        JL_Log.e(TAG, "getAll", "failed: $e")
        emptyList()
    }

    /**
     * 某台设备的全部记录
     */
    fun getByDevice(deviceAddress: String): List<RecordInfoEntity> = try {
        runOnDb { dao.getByDevice(deviceAddress) }
    } catch (e: Exception) {
        JL_Log.e(TAG, "getByDevice", "failed: $e")
        emptyList()
    }

    /**
     * 按身份取单条记录
     */
    fun get(deviceAddress: String, deviceFileName: String): RecordInfoEntity? = try {
        runOnDb { dao.get(deviceAddress, deviceFileName) }
    } catch (e: Exception) {
        JL_Log.e(TAG, "get", "failed: $e")
        null
    }

    /**
     * 新建记录（同主键覆盖）
     */
    fun insert(record: RecordInfoEntity): Boolean = try {
        runOnDb { dao.upsert(record) }
        true
    } catch (e: Exception) {
        JL_Log.e(TAG, "insert", "failed: $e")
        false
    }

    /**
     * 只改本地显示名（重命名）
     */
    fun updateDisplayName(deviceAddress: String, deviceFileName: String, displayName: String): Boolean =
        try {
            runOnDb {
                dao.updateDisplayName(deviceAddress, deviceFileName, displayName)
            } > 0
        } catch (e: Exception) {
            JL_Log.e(TAG, "updateDisplayName", "failed: $e")
            false
        }

    /**
     * 只改识别状态与语言配置（转写收尾）
     */
    fun updateTranscribeResult(
        deviceAddress: String,
        deviceFileName: String,
        transcribeResultCode: Int,
        sourceLanguageCode: Int,
        targetLanguageCode: Int,
        translateEnable: Int,
        translateResultCode: Int
    ): Boolean = try {
        runOnDb {
            dao.updateTranscribeResult(
                deviceAddress, deviceFileName,
                transcribeResultCode, sourceLanguageCode, targetLanguageCode,
                translateEnable, translateResultCode
            )
        } > 0
    } catch (e: Exception) {
        JL_Log.e(TAG, "updateTranscribeResult", "failed: $e")
        false
    }

    fun delete(deviceAddress: String, deviceFileName: String): Boolean = try {
        runOnDb { dao.delete(deviceAddress, deviceFileName) } > 0
    } catch (e: Exception) {
        JL_Log.e(TAG, "delete", "failed: $e")
        false
    }

    fun deleteByDevice(deviceAddress: String): Boolean = try {
        runOnDb { dao.deleteByDevice(deviceAddress) }
        true
    } catch (e: Exception) {
        JL_Log.e(TAG, "deleteByDevice", "failed: $e")
        false
    }

    /**
     * 在数据库线程上执行一次 DAO 访问
     *
     * **为什么要有这一层**：线程约束只写在注释里守不住。`jl_audio_decode` V2.2.0 把文件编解码的
     * 完成回调从 native 线程搬到了主线程，任何挂在 `onComplete` 上的落库都会变成主线程访问 ——
     * 当时 Room 直接抛 `Cannot access database on the main thread`，异常被上面的 catch 降级成
     * false，现场表现是「每条录音都下载成功、列表一条都没有」。
     *
     * 一律投递到 [dbExecutor] 执行（不看调用方是谁），调用方阻塞等结果 —— API 是同步的，返回值要
     * 直接可用。单线程保证与其它写操作的先后顺序。
     */
    private fun <T> runOnDb(block: () -> T): T {
        // 已经在库线程上 = 嵌套调用，直接执行，否则会自己等自己
        if (Thread.currentThread() === dbThread) return block()
        return try {
            dbExecutor.submit(Callable { block() }).get()
        } catch (e: ExecutionException) {
            // 还原 DAO 抛出的原始异常，让上面的 catch（含 getAll 的 IllegalStateException 分支）口径不变
            throw e.cause ?: e
        }
    }
}

