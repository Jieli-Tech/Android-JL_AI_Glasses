package com.jieli.ai.glasses.ui.widget.dialog.select

/**
 * SelectParam
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/5 14:59
 * note: 选择参数
 */
data class SelectParam(
    /**
     * 参数标识
     */
    val id: Int,
    /**
     * 参数名字
     */
    val name: String,
    /**
     * 参数
     */
    val data: Any? = null
) {

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as SelectParam

        return id == other.id
    }

    override fun hashCode(): Int {
        return id
    }
}