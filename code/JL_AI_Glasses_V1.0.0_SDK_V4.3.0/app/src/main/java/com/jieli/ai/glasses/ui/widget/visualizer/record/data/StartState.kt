package com.jieli.ai.glasses.ui.widget.visualizer.record.data

/**
 * 开始状态
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/11
 * note: ported from PiHome StartState.java
 */
data class StartState(
    /** 采样率 */
    val sampleRate: Int,
    /** 声道数 */
    val channelNum: Int,
    /** 编码格式 */
    val encoding: Int
) : RecordState(STATE_START) {

    override fun toString(): String =
        "StartState{sampleRate=$sampleRate, channelNum=$channelNum, encoding=$encoding}"
}
