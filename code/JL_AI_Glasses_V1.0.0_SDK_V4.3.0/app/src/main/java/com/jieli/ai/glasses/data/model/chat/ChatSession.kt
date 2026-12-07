package com.jieli.ai.glasses.data.model.chat

import android.os.Parcelable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.parcelize.Parcelize

/**
 * ChatSession - AI 对话会话记录
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: 一次 AI 对话会话 (含开始/结束时间戳与库内会话键)
 *
 * 不再记录对话类型: 单轮/多轮由对话记录派生, 见 [ChatSessionRecord.roundCount] /
 * [ChatSessionRecord.isMultiTurn]。
 */
@Parcelize
@Entity
data class ChatSession(
    /**
     * 记录ID (数据库自增主键)
     */
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    /**
     * 设备地址
     */
    val mac: String = "",
    /**
     * 库内会话键 (非数据库主键; [ChatRecord.sessionID] 绑定该字段)
     *
     * 由 `AIChatManager.buildSessionKey` 按 `mac + 设备会话号 + 开始时间` 生成 —— 设备会话号每次连接
     * 从 1 重新开始(1~255), 不能直接当归属键, 否则重连后的新会话会与上一次连接的同号会话共用记录。
     */
    val sessionID: Int = INVALID_SESSION_ID,
    /**
     * 设备会话号 (1~255, 每次连接从 1 重新开始)
     *
     * 只用于排查: 拿它和设备端日志/`asr_dump` 文件名对照, 确认这次会话对应设备侧的哪一次。
     * **不参与归属** —— 归属用 [sessionID](库内键), 原因见那里的说明。
     *
     * `@ColumnInfo(defaultValue = "-1")` 与 [INVALID_SESSION_ID] 必须一致: 老库是靠
     * `ALTER TABLE ... ADD COLUMN ... NOT NULL DEFAULT -1` 升上来的, Room 会拿建表语句里的默认值
     * 和实体声明比对, 声明里不写就会校验失败(启动即崩)。
     */
    @ColumnInfo(defaultValue = "-1")
    val deviceSessionID: Int = INVALID_SESSION_ID,
    /**
     * 标题
     */
    val title: String = "",
    /**
     * 开始时间戳 (毫秒)
     */
    val startTime: Long = 0L,
    /**
     * 结束时间戳 (毫秒)
     */
    val endTime: Long = 0L
) : Parcelable {

    companion object {
        /**
         * 无效会话键 (未生成库内会话键时使用)
         */
        const val INVALID_SESSION_ID = -1
    }

    /**
     * 是否为有效的会话信息
     */
    fun isValidSession(): Boolean {
        return id >= 0 && mac.isNotEmpty() && sessionID > INVALID_SESSION_ID && startTime > 0
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as ChatSession

        if (id != other.id) return false
        if (sessionID != other.sessionID) return false
        if (mac != other.mac) return false

        return true
    }

    override fun hashCode(): Int {
        var result = id
        result = 31 * result + sessionID
        result = 31 * result + mac.hashCode()
        return result
    }
}
