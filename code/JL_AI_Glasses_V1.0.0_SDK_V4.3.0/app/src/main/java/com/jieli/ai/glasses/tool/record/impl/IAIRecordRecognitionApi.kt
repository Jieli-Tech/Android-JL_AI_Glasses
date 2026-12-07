package com.jieli.ai.glasses.tool.record.impl

/**
 * AI录音识别接口
 *
 * @author zhanghuanming
 * @create 2026/8/12 15:23
 * @note 多种识别方式的统一入口，具体走哪条由 [AIRecordRecognitionImpl.RecognitionMode] 决定
 */
interface IAIRecordRecognitionApi {

    /** 是否正在识别 */
    val isWorking: Boolean

    /**
     * 开始识别
     *
     * @param filePath       音频文件路径
     * @param sourceLanguage 源语言代码；null 表示自动检测
     * @param callback       识别事件回调
     */
    fun startRecognition(
        filePath: String,
        sourceLanguage: String?,
        callback: AIRecordRecognitionCallBack
    )

    /**
     * 取消识别
     *
     * @param taskId 任务id
     */
    fun cancelRecognition(taskId: Int)
}
