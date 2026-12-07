package com.jieli.ai.glasses.data.model.chat

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * AIChatRecordItem - AI对话记录列表项
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 由 [ChatSessionRecord] 扁平化得到的列表项
 * @since 2026/9/2
 *
 * 一个会话包含多条对话记录, 无法直接作为一个列表项展示, 因此按「会话信息 + 对话记录」
 * 扁平化: 会话信息(时间戳) -> 用户记录 -> 用户图片 -> 助手应答文本。
 *
 * 会话时间戳按 [SESSION_TIME_GROUP_MILLIS] 分组: 与上一条已显示时间戳的会话相隔不足该时长的会话
 * **不再重复显示时间戳**, 共用上一条 —— 详见该常量的说明。
 */
sealed class AIChatRecordItem {

    companion object {

        /** 布局1: 会话信息(时间戳) */
        const val TYPE_SESSION = 1

        /** 布局2: 用户记录 */
        const val TYPE_USER = 2

        /** 布局3: 用户图片 */
        const val TYPE_IMAGE = 3

        /** 布局4: 助手应答文本 */
        const val TYPE_ASSISTANT = 4

        /** 会话时间戳格式 (与设计稿一致: 10/05 17:16) */
        private val SESSION_TIME_FORMAT = SimpleDateFormat("MM/dd HH:mm", Locale.ENGLISH)

        /**
         * 会话时间戳的分组间隔 (毫秒)
         *
         * 与「上一条**已显示**时间戳的会话」相隔不足该时长时, 本会话不再重复显示时间戳 —— 否则半个
         * 小时内连着聊的几次会话会在列表里刷出一排几乎一样的时间, 既占高度又难扫读。被分组掉的会话
         * 与上一条共用时间戳, 语义仍是「这一段的会话」。
         *
         * 注意比较对象是**上一条已显示的**而不是上一条会话: 连续多次短会话会被归到最早那一条的
         * 时间戳下, 归组边界不会因为中间隔着被分组的会话而漂移。
         */
        private const val SESSION_TIME_GROUP_MILLIS = 30 * 60 * 1000L

        /**
         * 将会话记录列表扁平化为列表项
         *
         * @param sessionRecords 会话记录列表 (按「旧 -> 新」排序, 会话内记录按轮次/时间正序)
         */
        fun build(sessionRecords: List<ChatSessionRecord>): List<AIChatRecordItem> {
            if (sessionRecords.isEmpty()) return emptyList()
            val items = ArrayList<AIChatRecordItem>()
            // 上一条已显示时间戳的会话起始时间; null = 还没显示过 (首条一定会显示)
            var lastShownTime: Long? = null
            for (sessionRecord in sessionRecords) {
                val records = sessionRecord.records
                if (records.isEmpty()) continue
                val startTime = sessionRecord.session.startTime
                if (lastShownTime == null || startTime - lastShownTime >= SESSION_TIME_GROUP_MILLIS) {
                    items.add(SessionInfo(sessionRecord))
                    lastShownTime = startTime
                }
                for (record in records) {
                    when (record.role) {
                        ChatRecord.ROLE_USER -> items.add(UserText(record))
                        ChatRecord.ROLE_ASSISTANT -> {
                            // 图片理解的图片单独成项, 展示在应答文本之前
                            val imagePath = getImagePath(record.fcResult)
                            if (imagePath.isNotEmpty()) items.add(UserImage(record, imagePath))
                            items.add(AssistantText(record))
                        }
                    }
                }
            }
            return items
        }

        /**
         * 从对话记录的 [ChatRecord.fcResult] 中取出图片本地路径
         */
        private fun getImagePath(fcResult: String): String = ChatFcResult.extractImagePath(fcResult)
    }

    /**
     * 列表项类型 (对应 [com.jieli.ai.glasses.ui.ai.adapter.AIChatRecordAdapter] 中的布局)
     */
    abstract val itemType: Int

    /**
     * 列表项唯一标识 (数据刷新后用于恢复列表滚动位置)
     */
    abstract val key: String

    /**
     * 列表项对应的对话记录 (会话信息项没有对应记录, 为null)
     *
     * 编辑模式下可勾选的项即 [record] 不为空的项; 图片项与应答文本项对应同一条
     * [ChatRecord] (图片路径保存在应答记录的 fcResult 中), 两者的勾选状态一致。
     */
    abstract val record: ChatRecord?

    /**
     * 布局1: 会话信息 (时间戳)
     */
    data class SessionInfo(val sessionRecord: ChatSessionRecord) : AIChatRecordItem() {

        override val itemType: Int
            get() = TYPE_SESSION

        override val record: ChatRecord?
            get() = null

        override val key: String
            get() = "session_${sessionRecord.session.id}"

        /**
         * 会话时间戳文本
         */
        val timeText: String
            get() = SESSION_TIME_FORMAT.format(Date(sessionRecord.session.startTime))
    }

    /**
     * 布局2: 用户记录 (提问)
     */
    data class UserText(override val record: ChatRecord) : AIChatRecordItem() {

        override val itemType: Int
            get() = TYPE_USER

        override val key: String
            get() = "user_${record.id}"
    }

    /**
     * 布局3: 用户图片 (拍照识图的图片)
     */
    data class UserImage(override val record: ChatRecord, val imagePath: String) : AIChatRecordItem() {

        override val itemType: Int
            get() = TYPE_IMAGE

        override val key: String
            get() = "image_${record.id}"
    }

    /**
     * 布局4: 助手应答文本
     */
    data class AssistantText(override val record: ChatRecord) : AIChatRecordItem() {

        override val itemType: Int
            get() = TYPE_ASSISTANT

        override val key: String
            get() = "assistant_${record.id}"
    }
}
