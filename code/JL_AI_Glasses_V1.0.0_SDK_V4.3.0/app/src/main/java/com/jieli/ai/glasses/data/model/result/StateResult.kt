package com.jieli.ai.glasses.data.model.result

import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.CommonUtil

/**
 * StateResult
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/18
 * note: 状态结果
 */
class StateResult<T>(
    op: Int = 0,
    /**
     * 状态
     */
    @Volatile
    var state: Int = 0,
    code: Int = -1,
    message: String? = if (code >= 0) ErrorCode.code2Msg(code) else null,
    data: T? = null
) : OpResult<T>(op, code, message, data) {

    companion object {
        /**
         * 空闲状态
         */
        const val STATE_IDLE = 0

        /**
         * 工作状态
         */
        const val STATE_WORKING = 1

        /**
         * 停止状态
         */
        const val STATE_STOP = 2

        fun printState(state: Int): String {
            return when (state) {
                STATE_IDLE -> "STATE_IDLE(0)"
                STATE_WORKING -> "STATE_WORKING(1)"
                STATE_STOP -> "STATE_STOP(2)"
                else -> "UNKNOWN_STATE($state)"
            }
        }
    }

    /**
     * 进度
     */
    var progress: Float = 0f


    override fun toString(): String {
        return "StateResult(op=${CommonUtil.formatInt(op)}," +
                " state=${printState(state)}, progress=$progress, " +
                " code=${CommonUtil.formatInt(code)}, message=$message," +
                " data=$data)"
    }


}
