package com.jieli.ai.glasses.data.model.translation

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/**
 * TranslationSessionRecord
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 翻译会议记录，包含会话信息和记录列表
 */
@Parcelize
data class TranslationSessionRecord(
    val session: TranslationSession,
    val records: List<TranslationRecord> = emptyList()
) : Parcelable {

    companion object {
        const val TYPE_SRC_TEXT = 0
        const val TYPE_DEST_TEXT = 1
    }

    val recordSize: Int
        get() = records.size

    fun getDuration(type: Int): Int {
        if (records.isEmpty()) return 0
        var duration = 0
        for (record in records) {
            duration += if (type == TYPE_DEST_TEXT) record.destFileDuration else record.srcFileDuration
        }
        return duration
    }

    fun getText(type: Int): String {
        if (records.isEmpty()) return ""
        val text = StringBuilder()
        for (record in records) {
            text.append(if (type == TYPE_DEST_TEXT) record.destText else record.srcText)
        }
        return text.toString()
    }

    fun getItem(index: Int): TranslationRecord? {
        if (records.isEmpty()) return null
        if (index < 0 || index >= records.size) return null
        return records[index]
    }

    fun findPosition(record: TranslationRecord): Int {
        if (records.isEmpty()) return -1
        return records.indexOfFirst { it == record }
    }

    fun findRecordByDuration(type: Int, duration: Int): TranslationRecord? {
        if (records.isEmpty()) return null
        var progress = 0
        for (record in records) {
            progress += if (type == TYPE_DEST_TEXT) record.destFileDuration else record.srcFileDuration
            if (progress >= duration) return record
        }
        return null
    }

    fun getStartTimeByRecord(type: Int, record: TranslationRecord): Int {
        var startTime = 0
        for (item in records) {
            if (item == record) break
            startTime += if (type == TYPE_DEST_TEXT) item.destFileDuration else item.srcFileDuration
        }
        return startTime
    }



    override fun toString(): String {
        return "SessionRecord{session=$session,\n records=$records}"
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as TranslationSessionRecord

        return session == other.session
    }

    override fun hashCode(): Int {
        return session.hashCode()
    }
}
