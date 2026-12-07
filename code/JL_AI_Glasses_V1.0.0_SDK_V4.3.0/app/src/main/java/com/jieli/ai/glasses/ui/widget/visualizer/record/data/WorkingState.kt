package com.jieli.ai.glasses.ui.widget.visualizer.record.data

import com.jieli.bluetooth.utils.CHexConver

/**
 * 工作状态
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/11
 * note: ported from PiHome WorkingState.java
 */
data class WorkingState(
    /** 音频数据 */
    val data: ByteArray
) : RecordState(STATE_WORKING) {

    override fun toString(): String = "WorkingState{data=${CHexConver.byte2HexStr(data)}}"

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        if (!super.equals(other)) return false
        other as WorkingState
        return data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + data.contentHashCode()
        return result
    }
}
