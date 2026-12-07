package com.jieli.ai.glasses.data.model.translation

/**
 * TranslateState
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/7
 * note: 翻译状态
 */
enum class TranslateState(val value: Int) {
    STATE_IDLE(0),
    STATE_WORKING(1),
    STATE_PAUSE(2)
}
