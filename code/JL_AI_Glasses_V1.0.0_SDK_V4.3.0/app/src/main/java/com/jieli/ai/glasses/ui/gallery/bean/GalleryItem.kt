/**
 * Des:
 * author: Bob
 * date: 2026/05/16
 * Copyright: Jieli Technology
 * Modify date:
 * Modified by:
 */

package com.jieli.ai.glasses.ui.gallery.bean

/**
 * 相册列表项
 *
 * 只有「日期头」与「媒体」两类：加载中/已到底的页脚不在这里，它由
 * [com.jieli.ai.glasses.ui.widget.adapter.LoadMoreStateAdapter] 作为独立的尾适配器承担。
 */
sealed class GalleryItem {
    data class DateHeader(val date: String) : GalleryItem()

    /**
     * @param dateGroup 日期头文案，同时也是分组键（同年 `MM-dd`，跨年 `yyyy-MM-dd`）
     */
    data class Media(
        val url: String,
        val time: String,
        val dateGroup: String,
        val isVideo: Boolean,
        val duration: String? = null,
        val version: Long = 0L,
        val isFavorite: Boolean = false,
    ) : GalleryItem()
}
