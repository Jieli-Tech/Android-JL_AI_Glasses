package com.jieli.ai.glasses.data.model.translation

/**
 * TabData
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/21 16:03
 * note: 标签页
 */
data class TabData(
    /** 唯一标识 */
    val id: Int,
    /** 名称 */
    var name: String,
    /** 数据 */
    var data: Any? = null){

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as TabData

        return id == other.id
    }

    override fun hashCode(): Int {
        return id
    }
}
