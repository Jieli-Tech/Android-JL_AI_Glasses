package com.jieli.ai.glasses.util

import com.jieli.ai.glasses.data.model.schedule.ScheduleInfo
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * ScheduleUtil
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 日程提醒工具类
 * @since 2026/9/16
 */
object ScheduleUtil {

    /**
     * 是否中文环境
     *
     * 本 App 只出中英两套文案(values / values-zh-rCN), 其余语言按英文走, 与资源回落的实际结果一致。
     */
    private val isChinese: Boolean
        get() = Locale.getDefault().language.startsWith("zh")

    /**
     * 日程时间的展示文案
     *
     * 中文 `MM月dd日 HH:mm`、英文 `MM-dd HH:mm`; **跨年**的日程补上年份(`yyyy年MM月dd日 HH:mm` /
     * `yyyy-MM-dd HH:mm`)—— 不补的话, 次年看到「1月3日」会以为是刚过去的那个 1 月 3 日。
     *
     * @param timeMillis 日程时间
     * @param withWeekday 是否带星期几(列表项带, 详情页的时间行不带)
     * @param now 当前时间(判断跨年用), 便于单测注入固定的「今天」
     */
    fun formatScheduleTime(
        timeMillis: Long,
        withWeekday: Boolean = false,
        now: Long = System.currentTimeMillis()
    ): String {
        val chinese = isChinese
        val pattern = buildString {
            if (isCrossYear(timeMillis, now)) append(if (chinese) "yyyy年" else "yyyy-")
            append(if (chinese) "MM月dd日" else "MM-dd")
            if (withWeekday) append(" EEE")
            append(" HH:mm")
        }
        // 每次新建: 列表逐项绑定, 缓存一份 SimpleDateFormat 就得自己管线程安全, 不值当
        return SimpleDateFormat(pattern, if (chinese) Locale.CHINA else Locale.US)
            .format(Date(timeMillis))
    }

    /**
     * 两个时间是否不在同一年
     */
    private fun isCrossYear(timeMillis: Long, now: Long): Boolean {
        val calendar = Calendar.getInstance()
        val currentYear = calendar.get(Calendar.YEAR)
        calendar.timeInMillis = timeMillis
        return calendar.get(Calendar.YEAR) != currentYear
    }
}

/**
 * 日程是否已过期 —— 日程时间已经过去
 *
 * 计划中的 [ScheduleInfo.dateTime] 是**下一次**触发时刻(在未来), 已过期的是原定时间, 所以这一比就是
 * 答案(见 [ScheduleInfo] 的说明)。列表的「计划中/已过期」分页与「变灰」都用它, 口径只有这一处。
 *
 * @param now 当前时间, 便于同一批数据显示一致
 */
fun ScheduleInfo.isExpired(now: Long = System.currentTimeMillis()): Boolean = dateTime <= now
