package com.jieli.ai.glasses.ui.widget.visualizer.record.data

/**
 * 空闲状态
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/8/11
 * note: ported from PiHome IdleState.java
 */
data class IdleState(
    /** 结果码 */
    val code: Int,
    /** 描述 */
    val message: String
) : RecordState(STATE_IDLE) {

    override fun toString(): String = "IdleState{code=$code, message='$message'}"
}
