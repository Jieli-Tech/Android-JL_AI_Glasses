package com.jieli.ai.glasses.tool.ai.doubao.translate

import com.jieli.ai.glasses.data.model.translation.TranslationRecord
import com.jieli.bluetooth.interfaces.rcsp.translation.AITranslationCallback

/**
 * OnTranslateResultCallback
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 翻译结果回调，扩展AITranslationCallback，增加翻译记录回调
 */
interface OnTranslateResultCallback : AITranslationCallback {
    /**
     * 回调翻译记录
     *
     * @param record TranslationRecord 翻译记录
     */
    fun onTranslateRecord(record: TranslationRecord)
}