package com.jieli.ai.glasses.data.local.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.jieli.ai.glasses.data.model.translation.TranslationRecord
import com.jieli.ai.glasses.data.model.translation.TranslationSession
import com.jieli.ai.glasses.data.model.translation.TranslationSessionRecord

/**
 * TranslationDao
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 翻译记录数据库操作
 */
@Dao
interface TranslationDao {

    // ============================================================
    // TranslationSession 操作
    // ============================================================

    /**
     * 插入翻译会议信息
     *
     * @param session 翻译会议信息
     * @return 插入记录ID
     */
    @Insert(entity = TranslationSession::class, onConflict = OnConflictStrategy.REPLACE)
    fun insertTranslationSession(session: TranslationSession): Long

    /**
     * 删除翻译会议信息
     *
     * @param session 翻译会议信息
     * @return 记录行数
     */
    @Delete(entity = TranslationSession::class)
    fun deleteTranslationSession(session: TranslationSession): Int

    /**
     * 根据会议ID删除翻译会议信息
     *
     * @param id 翻译会议ID
     * @return 记录行数
     */
    @Query("DELETE FROM TranslationSession WHERE id = :id")
    fun deleteTranslationSessionById(id: Int): Int

    /**
     * 删除指定设备的全部翻译会议信息
     *
     * @param macs 设备的全部地址 (见 `DeviceUtil.getHistoryDeviceAddresses`)
     * @return 记录行数
     */
    @Query("DELETE FROM TranslationSession WHERE mac COLLATE NOCASE IN (:macs)")
    fun deleteTranslationSessionsByMac(macs: List<String>): Int

    /**
     * 更新翻译会议信息
     *
     * @param session 翻译会议信息
     * @return 记录行数
     */
    @Update(entity = TranslationSession::class)
    fun updateTranslationSession(session: TranslationSession): Int

    /**
     * 根据会议ID删除翻译会议信息
     *
     * @param id 翻译会议ID
     * @return 记录行数
     */
    @Query("SELECT * FROM TranslationSession WHERE id = :id LIMIT 1")
    fun queryTranslationSessionById(id: Int): TranslationSession?

    /**
     * 查询指定时间段内所有翻译模式的会议信息
     *
     * @param startTime 开始时间戳
     * @param endTime 结束时间戳
     * @return 翻译会议信息列表
     */
    @Transaction
    @Query("SELECT * FROM TranslationSession WHERE startTime >= :startTime AND endTime <= :endTime ORDER BY startTime DESC")
    fun queryTranslationSessionsByTime(startTime: Long, endTime: Long): List<TranslationSession>

    /**
     * 查询指定时间段内指定翻译模式的会议信息
     *
     * @param mode 翻译模式
     * @param startTime 开始时间戳
     * @param endTime  结束时间戳
     * @return List\<TranslationSession\> 翻译会议信息列表
     */
    @Transaction
    @Query("SELECT * FROM TranslationSession WHERE translationMode = :mode AND startTime >= :startTime AND endTime <= :endTime ORDER BY startTime DESC")
    fun queryTranslationSessionsByTime(
        mode: Int,
        startTime: Long,
        endTime: Long
    ): List<TranslationSession>

    // ============================================================
    // TranslationRecord 操作
    // ============================================================

    /**
     * 插入翻译记录
     *
     * @param record 翻译记录
     * @return 插入记录ID
     */
    @Insert(entity = TranslationRecord::class, onConflict = OnConflictStrategy.REPLACE)
    fun insertTranslationRecord(record: TranslationRecord): Long

    /**
     * 删除翻译记录
     *
     * @param record 翻译记录
     * @return 记录行数
     */
    @Delete(entity = TranslationRecord::class)
    fun deleteTranslationRecord(record: TranslationRecord): Int

    /**
     * 删除指定会议ID的所有翻译记录
     *
     * @param sessionId 会议ID
     * @return 记录行数
     */
    @Query("DELETE FROM TranslationRecord WHERE sessionId = :sessionId")
    fun deleteRecordListBySessionId(sessionId: Int): Int

    /**
     * 删除指定设备的全部翻译记录
     *
     * @param macs 设备的全部地址 (见 `DeviceUtil.getHistoryDeviceAddresses`)
     * @return 记录行数
     */
    @Query("DELETE FROM TranslationRecord WHERE mac COLLATE NOCASE IN (:macs)")
    fun deleteTranslationRecordsByMac(macs: List<String>): Int

    /**
     * 更新翻译记录
     *
     * @param record 翻译记录
     * @return 记录行数
     */
    @Update(entity = TranslationRecord::class)
    fun updateTranslationRecord(record: TranslationRecord): Int

    /**
     * 根据翻译记录ID查询翻译记录
     *
     * @param recordId 翻译记录ID
     * @return 翻译记录
     */
    @Query("SELECT * FROM translationrecord WHERE id = :recordId LIMIT 1")
    fun queryTranslationRecordById(recordId: Int): TranslationRecord?

    /**
     * 根据会议ID查询翻译记录
     *
     * @param sessionId 会议ID
     * @return 翻译记录列表
     */
    @Transaction
    @Query("SELECT * FROM translationrecord WHERE sessionId = :sessionId ORDER BY updateTime ASC")
    fun queryTranslationRecordBySessionId(sessionId: Int): List<TranslationRecord>

    /**
     * 根据会议ID查询翻译记录(取N项)
     *
     * @param sessionId 会议ID
     * @param limit 数量限制
     * @return 翻译记录列表
     */
    @Transaction
    @Query("SELECT * FROM translationrecord WHERE sessionId = :sessionId ORDER BY updateTime ASC LIMIT :limit")
    fun queryTranslationRecordBySessionId(sessionId: Int, limit: Int): List<TranslationRecord>

    /**
     * 查询所有翻译记录(用于清理未被引用的临时音频文件)
     *
     * @return 翻译记录列表
     */
    @Query("SELECT * FROM translationrecord")
    fun queryAllTranslationRecords(): List<TranslationRecord>

    // ============================================================
    // 组合操作
    // ============================================================

    /**
     * 删除指定设备的全部翻译数据 (会议 + 记录)
     *
     * 设备从配对历史中被移除 (解除配对 / 恢复出厂设置) 时调用, 见 `DeviceUtil.getHistoryDeviceAddresses`。
     * 匹配用 `COLLATE NOCASE`: 库里的 mac 是 SDK 下发的原样值, 全工程没有大小写归一化,
     * 精确匹配会因大小写差异静默漏删。
     *
     * @param macs 设备的全部地址
     * @return 删除的翻译记录行数
     */
    @Transaction
    fun deleteAllByMac(macs: List<String>): Int {
        if (macs.isEmpty()) return 0
        val count = deleteTranslationRecordsByMac(macs)
        deleteTranslationSessionsByMac(macs)
        return count
    }

    /**
     * 根据会议ID删除翻译记录和会议信息
     *
     * @param sessionId 会议ID
     * @return 结果
     */
    @Transaction
    fun deleteSessionAndRecordBySessionId(sessionId: Int): Boolean {
        deleteRecordListBySessionId(sessionId)
        val count = deleteTranslationSessionById(sessionId)
        return count > 0
    }

    /**
     * 根据会议ID查询完整的翻译会议记录
     *
     * @param sessionId 会议ID
     * @return 翻译会议记录
     */
    @Transaction
    fun querySessionRecordBySessionId(sessionId: Int): TranslationSessionRecord? {
        val session = queryTranslationSessionById(sessionId) ?: return null
        val records = queryTranslationRecordBySessionId(sessionId)
        return TranslationSessionRecord(session, records)
    }

    /**
     * 查询指定翻译模式在特定时间段的会议记录
     *
     * @param mode 翻译模式 <p> -1 表示所有翻译模式</p>
     * @param startTime 开始时间戳
     * @param endTime  结束时间戳
     * @param limitRecordCount  翻译记录个数限制 <p>大于0为限制个数，否则为不限制</p>
     * @return 会议记录列表
     */
    @Transaction
    fun querySessionRecordListByTime(
        mode: Int,
        startTime: Long,
        endTime: Long,
        limitRecordCount: Int
    ): List<TranslationSessionRecord> {
        if (startTime > endTime) return emptyList()
        val sessions = if (mode == -1) {
            queryTranslationSessionsByTime(startTime, endTime)
        } else {
            queryTranslationSessionsByTime(mode, startTime, endTime)
        }
        if (sessions.isEmpty()) return emptyList()
        val list = mutableListOf<TranslationSessionRecord>()
        for (session in sessions) {
            val records = if (limitRecordCount > 0) {
                queryTranslationRecordBySessionId(session.id, limitRecordCount)
            } else {
                queryTranslationRecordBySessionId(session.id)
            }
            if (records.isEmpty()) continue
            list.add(TranslationSessionRecord(session, records))
        }
        return list
    }
}
