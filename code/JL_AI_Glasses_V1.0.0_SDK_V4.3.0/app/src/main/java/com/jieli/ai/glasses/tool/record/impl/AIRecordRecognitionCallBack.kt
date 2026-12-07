package com.jieli.ai.glasses.tool.record.impl

import com.jieli.ai.glasses.tool.record.bean.SubtitleInfoList

/**
 * AI录音识别事件回调
 *
 * @author zhanghuanming
 * @create 2026/8/12 15:24
 */
interface AIRecordRecognitionCallBack {

    /**
     * 识别开始
     *
     * @param taskId 任务id
     */
    fun onStart(taskId: Int)

    /**
     * 识别结果，可以多次回调
     *
     * @param taskId 任务id
     * @param result 识别文本
     */
    fun onRecognitionResult(taskId: Int, result: String)

    /**
     * 识别失败
     *
     * @param taskId  任务id
     * @param code    错误码
     * @param message 错误描述
     */
    fun onRecognitionError(taskId: Int, code: Int, message: String?)

    /**
     * 透传原始识别 JSON（用于解析分句 utterances 等详细信息）
     *
     * @param taskId  任务id
     * @param rawJson 原始 JSON 响应
     * @param isFinal 是否为最终结果
     */
    fun onRawResult(taskId: Int, rawJson: String, isFinal: Boolean) {
    }

    /**
     * 识别结果字幕列表（由识别层解析好的统一格式）
     *
     * 识别层（[AIRecordRecognitionImpl]）负责把各自平台的原始数据（豆包流式 utterances /
     * 豆包录音文件 result 等）解析成统一的字幕列表，上层无需关心具体数据格式。
     *
     * @param taskId       任务id
     * @param subtitleList 解析好的字幕列表
     */
    fun onRecognitionSubtitleList(taskId: Int, subtitleList: SubtitleInfoList) {
    }

    /**
     * 识别结束（成功或失败都会回调）
     *
     * @param taskId  任务id
     * @param code    结束码（0 为成功）
     * @param message 结束信息
     */
    fun onRecognitionCompleted(taskId: Int, code: Int, message: String?) {
    }
}
