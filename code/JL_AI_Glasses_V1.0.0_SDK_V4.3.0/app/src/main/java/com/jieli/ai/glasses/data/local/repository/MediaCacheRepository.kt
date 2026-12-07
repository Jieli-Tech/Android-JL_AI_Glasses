package com.jieli.ai.glasses.data.local.repository

import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.data.local.AppDatabase
import com.jieli.ai.glasses.data.local.dao.MediaCacheDao
import com.jieli.ai.glasses.data.model.media.MediaDurationCache
import com.jieli.bluetooth.utils.JL_Log
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * MediaCacheRepository
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/28
 * note: 本地媒体时长缓存的仓库
 *
 * 读是**阻塞**的（调用方在 IO 线程上按页批量查），写走单线程 executor 异步落库——写在分页热路径
 * 上，没必要为了缓存把浏览卡住。
 *
 * 读同样经 [runOnDb] 兜住线程（与 [RecordRepository] 同一口径）：一律投到 [service] 执行、调用方
 * 阻塞等结果，而不是让 Room 在主线程抛异常、被降级成「没有缓存」——那会退化成一页视频反复解析时长。
 */
class MediaCacheRepository private constructor(database: AppDatabase) {

    companion object {

        private const val TAG = "MediaCacheRepository"

        @Volatile
        private var instance: MediaCacheRepository? = null

        fun getInstance(): MediaCacheRepository {
            return instance ?: synchronized(this) {
                instance ?: MediaCacheRepository(
                    AppDatabase.getInstance(GlassesApplication.application)
                ).also { instance = it }
            }
        }
    }

    private val dao: MediaCacheDao = database.mediaCacheDao()

    /**
     * [service] 的工作线程，用于识别嵌套调用（见 [runOnDb]）
     *
     * 线程工厂在第一次投递时才执行，这里先声明的目的是让阅读顺序与使用顺序一致。
     */
    @Volatile
    private var dbThread: Thread? = null

    private val service: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "MediaCacheRepository-DB").also { dbThread = it }
    }

    /**
     * 批量查时长
     *
     * **阻塞调用，应在 IO 线程用**：分页器在 IO 协程里一次查一页（20 条）。
     * 查库失败按「没有缓存」处理，让调用方退回解析——缓存坏了不该影响浏览。
     *
     * @param paths 本地文件绝对路径
     * @return 路径 -> 时长（毫秒），没有缓存的路径不在返回值里
     */
    fun queryDurations(paths: List<String>): Map<String, Int> {
        if (paths.isEmpty()) return emptyMap()
        return try {
            runOnDb {
                dao.queryDurationsByPaths(paths).associate { it.path to it.duration }
            }
        } catch (e: Exception) {
            JL_Log.e(TAG, "queryDurations", "failed: $e")
            emptyMap()
        }
    }

    /**
     * 批量写入时长（异步）
     *
     * @param mac 设备地址（原始 mac），用于解除配对时清理
     */
    fun saveDurations(mac: String, durations: Map<String, Int>) {
        if (durations.isEmpty()) return
        executeTask {
            try {
                dao.insertDurations(
                    durations.map { (path, duration) ->
                        MediaDurationCache(path = path, mac = mac, duration = duration)
                    }
                )
            } catch (e: Exception) {
                JL_Log.e(TAG, "saveDurations", "failed: $e")
            }
        }
    }

    /**
     * 文件被删时清掉对应缓存
     */
    fun removeByPaths(paths: Collection<String>) {
        if (paths.isEmpty()) return
        val list = paths.toList()
        executeTask {
            try {
                dao.deleteByPaths(list)
            } catch (e: Exception) {
                JL_Log.e(TAG, "removeByPaths", "failed: $e")
            }
        }
    }

    /**
     * 解除配对/恢复出厂时按设备清理
     */
    fun removeDeviceData(macs: List<String>) {
        if (macs.isEmpty()) return
        executeTask {
            try {
                val count = dao.deleteAllByMac(macs)
                JL_Log.d(TAG, "removeDeviceData", "deleted $count rows, macs=$macs")
            } catch (e: Exception) {
                JL_Log.e(TAG, "removeDeviceData", "failed: $e")
            }
        }
    }

    /**
     * 在数据库线程上执行一次 DAO 访问
     *
     * 与 [RecordRepository] 的同名方法同一口径：一律投递到 [service] 执行、调用方阻塞等结果。
     * 这样即使调用方写错线程，也不会让 Room 抛异常后降级成「没有缓存」——那会让同一页视频
     * 反复解析时长，且完全看不出是线程写错了。
     */
    private fun <T> runOnDb(block: () -> T): T {
        // 已经在库线程上 = 嵌套调用，直接执行，否则会自己等自己
        if (Thread.currentThread() === dbThread) return block()
        return try {
            service.submit(Callable { block() }).get()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    private fun executeTask(task: Runnable) {
        if (service.isShutdown) {
            JL_Log.i(TAG, "executeTask", "service is shutdown.")
            return
        }
        service.execute(task)
    }
}
