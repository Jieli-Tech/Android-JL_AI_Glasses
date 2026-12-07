package com.jieli.ai.glasses.data.model.ai

/**
 * 转写条目数据类
 *
 * @author zhanghuanming
 * @create 2026/8/7
 */
data class TranscriptItem(
    /** 说话人名称 */
    val speakerName: String,
    /** 说话人标识色（如 "#28CE41" 或 "#3D9AFF"） */
    val speakerColor: String,
    /** 原文 */
    val originalText: String,
    /** 翻译文本 */
    val translatedText: String
)
