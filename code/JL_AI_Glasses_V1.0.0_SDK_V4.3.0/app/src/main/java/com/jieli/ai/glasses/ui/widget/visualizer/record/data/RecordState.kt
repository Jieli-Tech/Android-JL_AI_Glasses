@file:Suppress("unused")

package com.jieli.ai.glasses.ui.widget.visualizer.record.data

/**
 * 录音状态基类
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/11
 * note: ported from PiHome State.java
 */
sealed class RecordState(val state: Int) {

    /** 空闲状态 */
    companion object {
        const val STATE_IDLE = 0
        /** 开始状态 */
        const val STATE_START = 1
        /** 工作状态 */
        const val STATE_WORKING = 2
    }

    override fun toString(): String = "RecordState{state=$state}"
}
