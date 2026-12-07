package com.jieli.ai.glasses.data.model.ai

/**
 * AI功能卡片数据类
 *
 * @author zhanghuanming
 * @create 2026/8/5
 * @note AI功能列表项的数据模型，包含标题、描述、背景色、文字色和插图资源
 */
data class AIFunctionItem(
    /**
     * 功能ID（用于区分不同功能）
     */
    val id: Int,
    /**
     * 功能标题
     */
    val title: String,
    /**
     * 功能描述/副标题
     */
    val desc: String,
    /**
     * 卡片背景颜色（如 "#E1DFF9"）
     */
    val bgColor: String,
    /**
     * 卡片文字颜色（如 "#7B70DA"）
     */
    val textColor: String,
    /**
     * 右侧插图资源ID
     */
    val illustrationRes: Int
)
