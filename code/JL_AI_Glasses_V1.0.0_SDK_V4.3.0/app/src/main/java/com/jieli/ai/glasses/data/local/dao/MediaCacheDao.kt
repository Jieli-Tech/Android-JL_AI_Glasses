package com.jieli.ai.glasses.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.jieli.ai.glasses.data.model.media.MediaDurationCache

/**
 * MediaCacheDao
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/28
 * note: 本地媒体时长缓存的读写
 */
@Dao
interface MediaCacheDao {

    /**
     * 批量写入时长（同路径覆盖）
     */
    @Insert(entity = MediaDurationCache::class, onConflict = OnConflictStrategy.REPLACE)
    fun insertDurations(entries: List<MediaDurationCache>): List<Long>

    /**
     * 按路径批量查时长
     *
     * 分页器一次查一页（20 条），避免逐条查库。
     */
    @Query("SELECT * FROM MediaDurationCache WHERE path IN (:paths)")
    fun queryDurationsByPaths(paths: List<String>): List<MediaDurationCache>

    /**
     * 按路径批量删除（文件被删时清理）
     */
    @Query("DELETE FROM MediaDurationCache WHERE path IN (:paths)")
    fun deleteByPaths(paths: List<String>): Int

    /**
     * 按设备地址批量删除（解除配对时清理）
     */
    @Query("DELETE FROM MediaDurationCache WHERE mac COLLATE NOCASE IN (:macs)")
    fun deleteAllByMac(macs: List<String>): Int
}
