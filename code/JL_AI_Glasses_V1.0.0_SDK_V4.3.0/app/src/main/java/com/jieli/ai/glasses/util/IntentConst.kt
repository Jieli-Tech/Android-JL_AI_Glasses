/**
 * Des:
 * author: Bob
 * date: 2026/05/20
 * Copyright: Jieli Technology
 * Modify date:
 * Modified by:
 */

package com.jieli.ai.glasses.util

object IntentConst {
    const val BUNDLE_DATA = "bundle_data"
    const val MEDIA_TYPE = "media_type"
    const val FILE_INFO = "file_info"
    const val FILE_LIST = "file_list"
    const val FILE_INDEX = "file_index"
    const val EDITED_FILE_PATH = "edited_file_path"

    /**
     * 媒体预览续读用的分页游标（目录下标 / 目录内下标）与分类
     *
     * 相册是惰性分页的，传给预览的只有「已加载前缀」；预览据此从网格读到的位置继续往下读。
     * [PAGER_CATEGORY] 是 `GalleryVM.TYPE_*` 那个分类常量（Int）。
     */
    const val PAGER_FOLDER_INDEX = "pager_folder_index"
    const val PAGER_FILE_INDEX = "pager_file_index"
    const val PAGER_CATEGORY = "pager_category"
}