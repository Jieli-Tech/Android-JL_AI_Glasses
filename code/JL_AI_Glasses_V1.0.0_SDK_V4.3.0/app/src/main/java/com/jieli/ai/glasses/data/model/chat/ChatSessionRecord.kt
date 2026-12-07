package com.jieli.ai.glasses.data.model.chat

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/**
 * ChatSessionRecord - AI 对话会话记录
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/1
 * note: 包含会话信息和对话记录列表
 *
 * 会话的单轮/多轮属性由对话记录派生: [roundCount] 为记录中出现的轮次个数 (>1 即多轮对话),
 * 不再落库到 [ChatSession]。
 */
@Parcelize
data class ChatSessionRecord(
    val session: ChatSession,
    val records: List<ChatRecord> = emptyList()
) : Parcelable {

    val recordSize: Int
        get() = records.size

    /**
     * 轮次个数 (按记录中的轮次ID去重统计)
     */
    val roundCount: Int
        get() = records.asSequence().map { it.roundID }.distinct().count()

    /**
     * 是否多轮对话 (轮次个数大于1)
     */
    val isMultiTurn: Boolean
        get() = roundCount > 1

    /**
     * 获取指定轮次的对话记录 (按时间升序)
     *
     * @param roundID 轮次ID
     */
    fun getRecordsByRound(roundID: Int): List<ChatRecord> {
        if (roundID <= ChatRecord.INVALID_ROUND_ID || records.isEmpty()) return emptyList()
        return records.filter { it.roundID == roundID }
    }

    override fun toString(): String {
        return "ChatSessionRecord{session=$session,\n records=$records}"
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as ChatSessionRecord

        return session == other.session
    }

    override fun hashCode(): Int {
        return session.hashCode()
    }
}
