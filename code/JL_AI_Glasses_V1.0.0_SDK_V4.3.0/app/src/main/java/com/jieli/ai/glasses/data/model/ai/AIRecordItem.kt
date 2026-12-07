package com.jieli.ai.glasses.data.model.ai

import com.jieli.ai.glasses.data.model.record.RecordType

/**
 * AI录音列表项数据类
 *
 * @author zhanghuanming
 * @create 2026/8/5
 * @note 录音记录列表项的数据模型
 */
data class AIRecordItem(
    /** 录音唯一标识 */
    val id: String,
    /** 录音类型 */
    val type: RecordType,
    /** 录音名称 */
    val name: String,
    /** 录音日期（如 "2025-07-10"） */
    val date: String,
    /** 录音时长（如 "16:23"） */
    val duration: String,
    /** 是否已转文字 */
    val hasTranscription: Boolean = false
)
