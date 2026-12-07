package com.jieli.ai.glasses.tool.record.impl

/**
 * AI录音机器翻译事件回调
 *
 * @author zhanghuanming
 * @create 2026/8/12 15:24
 */
interface AIRecordTranslateCallBack {

    /**
     * 翻译开始
     *
     * @param taskId 任务id
     */
    fun onStart(taskId: Int)

    /**
     * 翻译结果，可以多次回调
     *
     * @param taskId  任务id
     * @param results 译文列表，与请求时的原文顺序一一对应
     */
    fun onTranslateResult(taskId: Int, results: List<String>)

    /**
     * 翻译失败
     *
     * @param taskId  任务id
     * @param code    错误码
     * @param message 错误描述
     */
    fun onTranslateError(taskId: Int, code: Int, message: String?)

    /**
     * 翻译结束（成功或失败都会回调）
     *
     * @param taskId  任务id
     * @param code    结束码（0 为成功）
     * @param message 结束信息
     */
    fun onTranslateCompleted(taskId: Int, code: Int, message: String?) {
    }
}
