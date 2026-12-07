package com.jieli.ai.glasses.data.model.translation

import android.os.Parcelable
import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.parcelize.Parcelize

/**
 * TranslationSession
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 翻译会话
 */
@Parcelize
@Entity
data class TranslationSession(
    /**
     * 会话ID
     */
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    /**
     * 设备地址
     */
    val mac: String = "",
    /**
     * 翻译模式
     */
    val translationMode: Int = 0,
    /**
     * 标题
     */
    val title: String = "",
    /**
     * 开始时间戳
     */
    val startTime: Long = 0L,
    /**
     * 结束时间戳
     */
    val endTime: Long = 0L
) : Parcelable {

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as TranslationSession

        if (id != other.id) return false
        if (translationMode != other.translationMode) return false
        if (mac != other.mac) return false

        return true
    }

    override fun hashCode(): Int {
        var result = id
        result = 31 * result + translationMode
        result = 31 * result + mac.hashCode()
        return result
    }
}
