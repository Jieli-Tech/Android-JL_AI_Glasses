package com.jieli.ai.glasses.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.jieli.ai.glasses.data.model.record.RecordInfoEntity

/**
 * RecordInfoDao
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/10/14
 * note: 录音记录的读写。
 *
 *       两个刻意的取舍：
 *       1. 更新用**定点 UPDATE** 而不是整行 REPLACE —— 重命名（主线程）与转写收尾（worker 线程）
 *          会先后改同一条记录，整行写会把对方刚改的字段一起写回旧值；
 *       2. 读方法都是**阻塞**的；线程由仓库兜底 —— `RecordRepository.runOnDb` /
 *          `MediaCacheRepository.runOnDb` 会把访问投到各自的 DB 线程，DAO 自身不保证线程。
 */
@Dao
interface RecordInfoDao {

    /**
     * 全部记录，按录音时间倒序（列表页口径）
     */
    @Query("SELECT * FROM RecordInfo ORDER BY timestamp DESC")
    fun getAll(): List<RecordInfoEntity>

    /**
     * 某台设备的全部记录
     */
    @Query("SELECT * FROM RecordInfo WHERE deviceAddress = :deviceAddress ORDER BY timestamp DESC")
    fun getByDevice(deviceAddress: String): List<RecordInfoEntity>

    /**
     * 按身份取单条记录
     */
    @Query(
        "SELECT * FROM RecordInfo WHERE deviceAddress = :deviceAddress AND deviceFileName = :deviceFileName"
    )
    fun get(deviceAddress: String, deviceFileName: String): RecordInfoEntity?

    /**
     * 整行写入（新建记录用，同主键覆盖）
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(record: RecordInfoEntity)

    /**
     * 只改本地显示名（重命名）
     */
    @Query(
        "UPDATE RecordInfo SET displayName = :displayName " +
                "WHERE deviceAddress = :deviceAddress AND deviceFileName = :deviceFileName"
    )
    fun updateDisplayName(deviceAddress: String, deviceFileName: String, displayName: String): Int

    /**
     * 只改识别状态与语言配置（转写收尾）
     */
    @Query(
        "UPDATE RecordInfo SET transcribeResultCode = :transcribeResultCode, sourceLanguageCode = :sourceLanguageCode, " +
                "targetLanguageCode = :targetLanguageCode, translateEnable = :translateEnable, " +
                "translateResultCode = :translateResultCode " +
                "WHERE deviceAddress = :deviceAddress AND deviceFileName = :deviceFileName"
    )
    fun updateTranscribeResult(
        deviceAddress: String,
        deviceFileName: String,
        transcribeResultCode: Int,
        sourceLanguageCode: Int,
        targetLanguageCode: Int,
        translateEnable: Int,
        translateResultCode: Int
    ): Int

    @Query("DELETE FROM RecordInfo WHERE deviceAddress = :deviceAddress AND deviceFileName = :deviceFileName")
    fun delete(deviceAddress: String, deviceFileName: String): Int

    @Query("DELETE FROM RecordInfo WHERE deviceAddress = :deviceAddress")
    fun deleteByDevice(deviceAddress: String): Int
}
