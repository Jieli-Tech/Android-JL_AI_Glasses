package com.jieli.ai.glasses.data.model.schedule

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/**
 * ScheduleInfo
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/24 17:19
 * note: 日程信息
 *
 *       计划中/已过期**不占字段**: 由 [dateTime] 与当前时间比较得出(见 ui/function/schedule 的列表)。
 *       计划中的 [dateTime] 是**下一次**触发时刻(重复日程是它下一次重复的时间点, 不是系列起点),
 *       已过期的是原定时间 —— 所以「[dateTime] 已过去」就等于「已过期」。
 */
@Parcelize
data class ScheduleInfo(
    /** 序号 —— 实现侧的标识(手机系统日历 = 事件 ID; 新增时用 [com.jieli.ai.glasses.tool.schedule.ScheduleManager.NO_ID]) */
    val id: Long,
    /** 类型 (手机系统日历只有一种, 见 [com.jieli.ai.glasses.tool.schedule.ScheduleManager.TYPE_NORMAL]) */
    val type: Int,
    /** 名称 */
    var name: String,
    /** 日程时间 */
    var dateTime: Long,
    /** 重复方式 (见 com.jieli.ai.glasses.tool.schedule.ScheduleRepeat) */
    var repeat: Int = 0,
    /** 是否开启 —— 关闭后日程记录还在, 但到点不会提醒 */
    var isEnable: Boolean = false
) : Parcelable {

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as ScheduleInfo

        if (id != other.id) return false
        if (type != other.type) return false

        return true
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + type
        return result
    }
}
