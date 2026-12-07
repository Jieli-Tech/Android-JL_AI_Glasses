package com.jieli.ai.glasses.tool.schedule

import com.jieli.ai.glasses.data.model.schedule.ScheduleInfo

/**
 * ScheduleQueryResult - 日程查询的结果
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 日程查询结果
 * @since 2026/9/16
 *
 * note: 与 [ScheduleOpResult] 同一种口径(不抛异常、失败分型): 「没给日历权限」和「查不出来」对界面是
 *       两种提示 —— 前者要引导用户去授权, 后者只能等他重进页面再试。
 */
sealed class ScheduleQueryResult {

    /**
     * 查询成功
     *
     * @param schedules 全部的日程(排序口径见 [ScheduleManager.querySchedules])
     */
    data class Success(val schedules: List<ScheduleInfo>) : ScheduleQueryResult()

    /**
     * 权限缺失(手机系统日历: 包含「被系统自动撤销」—— Android 11+ 对长期未用的权限会自行回收)
     */
    object NoPermission : ScheduleQueryResult()

    /**
     * 其它失败(存储侧不可用、异常等)
     */
    object Failed : ScheduleQueryResult()
}
