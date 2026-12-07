package com.jieli.ai.glasses.data.model.eq

/**
 * EqGain
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/6/3 17:42
 * note: 音效调节增益
 */
data class EqGain(
    /**
     * 音效模式
     */
    val mode: Int,
    /**
     * 频率
     */
    val frequency: Int = 0,
    /**
     * 最大增益
     */
    val maxGain: Int = 12,
    /**
     * 最小增益
     */
    val minGain: Int = -12,
    /**
     * 是否动态EQ
     */
    val isDynamicEq: Boolean = false,
    /**
     * 增益
     */
    var gain: Int
)
