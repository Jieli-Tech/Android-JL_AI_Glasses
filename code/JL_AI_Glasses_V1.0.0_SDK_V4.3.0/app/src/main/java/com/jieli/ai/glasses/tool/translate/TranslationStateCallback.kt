package com.jieli.ai.glasses.tool.translate

import com.jieli.ai.glasses.data.model.translation.TranslateState
import com.jieli.ai.glasses.tool.ai.doubao.translate.OnTranslateResultCallback

/**
 * TranslationStateCallback
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 翻译事件回调 — 扩展 OnTranslateResultCallback 增加状态回调
 */
interface TranslationStateCallback : OnTranslateResultCallback {
    /**
     * 回调翻译状态
     *
     * @param state TranslateState 翻译状态
     */
    fun onTranslateState(state: TranslateState)
}
