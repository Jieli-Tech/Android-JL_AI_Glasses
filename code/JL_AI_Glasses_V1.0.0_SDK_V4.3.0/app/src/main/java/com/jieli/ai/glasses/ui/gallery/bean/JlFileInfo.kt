/**
 * Des:
 * author: Bob
 * date: 2026/05/18
 * Copyright: Jieli Technology
 * Modify date:
 * Modified by:
 */

package com.jieli.ai.glasses.ui.gallery.bean

import android.os.Parcelable
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.ai.glasses.util.VideoUtil
import kotlinx.parcelize.Parcelize
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Parcelize
enum class Source: Parcelable {
    NETWORK,
    LOCAL,
}
@Parcelize
data class JlFileInfo(
    var name: String? = null,
    var path: String? = null,
    var createTime: String? = null,
    var timeFormated: String? = null,
    var dateFormated: String? = null,
    /**
     * 相册日期头的文案，同时也是分组键：同年只给 `MM-dd`，跨年才带上年份
     *
     * 与 [dateFormated]（恒为 `yyyy-MM-dd`，预览页标题等地方用）分开：日期头每天重复出现，
     * 年份只在跨年时才值得占位置，而标题那边没有上下文补年份。
     */
    var dateGroup: String? = null,
    var isVideo: Boolean = false,
    var duration: Int? = null,
    var durationFormated: String? = null,
    var source: Source = Source.LOCAL,
): Parcelable {

    companion object {

        private const val PATTERN_CREATE_TIME = "yyyyMMddHHmmss"
        private const val PATTERN_DATE = "yyyy-MM-dd"

        /**
         * 日期头的同年格式
         */
        private const val PATTERN_DATE_GROUP = "MM-dd"
        private const val PATTERN_HMS = "HH:mm:ss"

        /**
         * 格式化器按线程隔离
         *
         * SimpleDateFormat 不是线程安全的，而扫描相册与同步设备文件跑在各自的 IO 线程上，
         * 共用实例会格式化出错误结果（偶发的时间串位）。
         */
        private fun formatter(pattern: String) = object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue(): SimpleDateFormat =
                SimpleDateFormat(pattern, Locale.getDefault())
        }

        private val createTimeFormat = formatter(PATTERN_CREATE_TIME)
        private val dateFormat = formatter(PATTERN_DATE)
        private val dateGroupFormat = formatter(PATTERN_DATE_GROUP)
        private val hmsFormat = formatter(PATTERN_HMS)

        /**
         * 由本地媒体文件构造条目
         *
         * 扫描相册与同步设备文件都要把 `File` 转成条目，字段口径必须完全一致，统一收在这里。
         *
         * **刻意不解析视频时长**：解析要开一次 `MediaMetadataRetriever`，是逐文件开销的大头，交给
         * 调用方决定是查缓存还是现场解析（见 [applyDuration]）。
         *
         * @param file 本地媒体文件
         * @return 媒体文件条目
         */
        fun fromFile(file: File): JlFileInfo {
            val dateTime = Date(file.lastModified())
            val info = JlFileInfo()
            info.name = file.name
            info.path = file.path
            info.isVideo = FileUtil.isVideoType(file.extension)
            info.createTime = createTimeFormat.get()!!.format(dateTime)
            info.timeFormated = hmsFormat.get()!!.format(dateTime)
            info.dateFormated = dateFormat.get()!!.format(dateTime)
            info.dateGroup = dateGroupText(dateTime)
            return info
        }

        /**
         * 日期头文案
         *
         * 与当前年份相同时只给 `MM-dd`——相册里绝大多数是今年的照片，每年份重复出现只是噪音。
         */
        private fun dateGroupText(date: Date): String {
            val calendar = Calendar.getInstance()
            val currentYear = calendar.get(Calendar.YEAR)
            calendar.time = date
            return if (calendar.get(Calendar.YEAR) == currentYear) {
                dateGroupFormat.get()!!.format(date)
            } else {
                dateFormat.get()!!.format(date)
            }
        }
    }

    /**
     * 补上视频时长
     *
     * @param duration 毫秒；负数按 0 处理（解析失败/元数据缺失时的口径与改造前一致）
     */
    fun applyDuration(duration: Int) {
        val safe = if (duration < 0) 0 else duration
        this.duration = safe
        durationFormated = VideoUtil.formatDuration(safe)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true // 引用相同，直接返回 true
        if (javaClass != other?.javaClass) return false // 类型不同，返回 false

        other as JlFileInfo

        return path == other.path && createTime == other.createTime
    }

    override fun hashCode(): Int {
        var result = isVideo.hashCode()
        result = 31 * result + (path?.hashCode() ?: 0)
        result = 31 * result + (createTime?.hashCode() ?: 0)
        return result
    }
}
