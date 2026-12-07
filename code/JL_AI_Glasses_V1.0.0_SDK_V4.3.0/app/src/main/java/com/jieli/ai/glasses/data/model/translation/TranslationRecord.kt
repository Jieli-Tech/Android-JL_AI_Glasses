package com.jieli.ai.glasses.data.model.translation

import android.os.Parcelable
import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.parcelize.Parcelize

/**
 * TranslationRecord
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 翻译记录
 */
@Parcelize
@Entity
data class TranslationRecord(
    @PrimaryKey(autoGenerate = true)
    var id: Int = 0,
    var mac: String = "",
    var sessionId: Int = 0,
    var role: Int = 0,
    var nikeName: String = "",
    var srcText: String = "",
    var srcLanguage: String = "",
    var srcFilePath: String = "",
    var srcFileDuration: Int = 0,
    var destText: String = "",
    var destLanguage: String = "",
    var destFilePath: String = "",
    var destFileDuration: Int = 0,
    var updateTime: Long = 0L
) : Parcelable {

    fun isValidRecord(): Boolean {
        return id >= 0 && mac.isNotEmpty()
                && sessionId >= 0 && role >= 0
                && srcText.isNotEmpty() && destText.isNotEmpty() && updateTime > 0
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as TranslationRecord

        if (id != other.id) return false
        if (sessionId != other.sessionId) return false
        if (mac != other.mac) return false

        return true
    }

    override fun hashCode(): Int {
        var result = id
        result = 31 * result + sessionId
        result = 31 * result + mac.hashCode()
        return result
    }


}
