package com.jieli.ai.glasses.data.model.device

/**
 * FunctionItem
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/5 9:48
 * note: 功能Item
 */
enum class FunctionID {
    /**
     * 相机设置
     */
    FUNC_CAMERA_SETTINGS,

    /**
     * AI翻译
     */
    FUNC_AI_TRANSLATION,

    /**
     * 手势设置
     */
    FUNC_GESTURE_SETTINGS,

    /**
     * 日程提醒
     */
    FUNC_SCHEDULE_REMINDERS
}

data class FunctionItem(
    /**
     * 功能码
     */
    val func: FunctionID,
    /**
     * 功能名称
     */
    var name: String,
    /**
     * 图标
     */
    var iconRes: Int? = null,
    /**
     * 描述信息
     */
    var desc: String? = null
)
