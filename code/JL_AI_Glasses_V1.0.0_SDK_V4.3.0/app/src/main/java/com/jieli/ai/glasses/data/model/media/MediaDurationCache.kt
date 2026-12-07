package com.jieli.ai.glasses.data.model.media

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * MediaDurationCache - 本地媒体文件时长缓存
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/28
 * note: 缓存视频时长，避免每次进相册都重新解析
 *
 * 时长本身是**可推导数据**（解析一遍就有），之所以落库，是因为解析要开一次
 * `MediaMetadataRetriever`（`setDataSource` + `extractMetadata` + `release`），是相册逐文件开销的
 * 大头。惰性分页已经把每页的解析量压到 20 个，缓存再让「回看已看过的页」完全不解析。
 *
 * 主键用本地**绝对路径**：它已经含 `userUUID/mac/日期目录`，天然唯一；且文件删掉后重新同步回来
 * 路径不变，缓存还能命中。`mac` 单独存一列是为了走 [com.jieli.ai.glasses.tool.device.DeviceDataCleaner]
 * 现有的按设备清理链路——存的是**原始 mac**（带冒号，与 [com.jieli.ai.glasses.util.DeviceUtil.getDeviceMac]
 * 一致），不是目录名里那个去掉冒号的形态，否则解除配对时清不掉。
 */
@Entity
data class MediaDurationCache(
    /**
     * 本地文件绝对路径
     */
    @PrimaryKey
    var path: String = "",
    /**
     * 设备地址（原始 mac，用于解除配对时清理）
     */
    var mac: String = "",
    /**
     * 时长（毫秒）
     */
    var duration: Int = 0,
)
