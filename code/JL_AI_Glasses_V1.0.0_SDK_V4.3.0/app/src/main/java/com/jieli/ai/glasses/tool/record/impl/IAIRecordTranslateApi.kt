package com.jieli.ai.glasses.tool.record.impl

/**
 * AI录音翻译接口
 *
 * @author zhanghuanming
 * @create 2026/8/12 15:23
 * @note 多种翻译方式的统一入口，具体走哪条由 [AIRecordTranslateImpl.TranslateMode] 决定
 */
interface IAIRecordTranslateApi {

    /** 是否正在翻译 */
    val isWorking: Boolean

    /**
     * 开始翻译
     *
     * @param texts          待翻译文本（按原文顺序）
     * @param sourceLanguage 源语言代码；null 表示自动检测
     * @param destLanguage   目标语言代码
     * @param callback       翻译事件回调
     */
    fun startTranslate(
        texts: List<String>,
        sourceLanguage: String?,
        destLanguage: String,
        callback: AIRecordTranslateCallBack
    )

    /**
     * 取消翻译
     *
     * @param taskId 任务id
     */
    fun cancelTranslate(taskId: Int)
}
