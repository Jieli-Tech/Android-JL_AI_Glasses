package com.jieli.ai.glasses.data.model.result

import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.utils.CommonUtil

/**
 * OpResult
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/18
 * note: 操作结果
 */
open class OpResult<T>(
    /**
     * 操作码
     */
    val op: Int = 0,
    /**
     * 结果码
     */
    var code: Int = -1,
    /**
     * 描述信息
     */
    var message: String? = if (code >= 0) ErrorCode.code2Msg(code) else null,
    /**
     * 拓展数据
     */
    var data: T? = null
) {


    fun isSuccess(): Boolean {
        return code == ErrorCode.ERR_NONE
    }

    override fun toString(): String {
        return "OpResult(op=${CommonUtil.formatInt(op)}, code=${CommonUtil.formatInt(code)}, message=$message, data=$data)"
    }


}
