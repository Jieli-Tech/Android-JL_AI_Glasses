package com.jieli.ai.glasses.ui.widget.visualizer.record

import com.jieli.ai.glasses.ui.widget.visualizer.record.data.RecordState

/**
 * 录音状态回调接口
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/11
 * note: ported from PiHome OnRecordStateCallback.java
 */
fun interface OnRecordStateCallback {

    /**
     * 状态改变回调
     *
     * @param state 录音状态
     */
    fun onChange(state: RecordState)
}
