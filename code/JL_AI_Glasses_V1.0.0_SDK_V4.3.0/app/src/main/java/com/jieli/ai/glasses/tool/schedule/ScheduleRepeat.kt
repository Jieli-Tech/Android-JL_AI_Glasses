package com.jieli.ai.glasses.tool.schedule

/**
 * ScheduleRepeat - 日程重复方式的取值
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 日程重复方式的编码
 * @since 2026/9/16
 * note: 它是 [com.jieli.ai.glasses.data.model.schedule.ScheduleInfo.repeat] 的**编码**(该字段是 Int):
 *       手机系统日历把它译成 RRULE, 设备侧将来译成自己的重复模式。工具 schema 里的字符串取值
 *       (none/daily/weekly/...)由调用方翻译成这里的取值, 两端不共用一套字面量(一个是模型协议, 一个
 *       是数据编码), 免得改了 schema 的字面量把落地实现一起带偏。
 *
 *       取值是**本 App 自己定的**(设备侧协议还没定): 改这里一处即可, 不要在别处写魔法数字。
 */
object ScheduleRepeat {

    /** 不重复 */
    const val NONE = 0

    /** 每小时 (重复粒度是**分钟**: 例如「每小时32分」= 每个小时的第 32 分钟响) */
    const val HOURLY = 1

    /** 每天 */
    const val DAILY = 2

    /** 每周 */
    const val WEEKLY = 3

    /** 每月 */
    const val MONTHLY = 4

    /** 工作日 (周一到周五) */
    const val WEEKDAY = 5
}
