package com.jieli.ai.glasses.tool.schedule

/**
 * ScheduleManagerFactory - 按设备能力选日程提醒的实现
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 日程提醒实现的工厂
 * @since 2026/9/16
 *
 * note: **设备侧优先**。眼镜自己支持日程提醒时就用设备侧实现(提醒存在眼镜里, 不依赖手机在不在身边、
 *       也不需要日历权限), 否则回落手机系统日历。调用方(界面、AI 对话的日程工具)只依赖
 *       [ScheduleManager], 换实现不用改一行。
 *
 *       现在只有手机日历一种实现: SDK 里的 RTC 只是**闹钟**(见 `IRTCOp`/`AlarmBean`, 只有时/分 +
 *       重复模式, 没有绝对日期), 拿它当日程会连「已过期」都判不出来。等设备侧给出日程接口后, 改动只
 *       落在本类: 按 `RCSPController` 当前设备的 `DeviceInfo.isRTCEnable` 判定(与
 *       `GlassesViewModel.isSupportScheduleReminders` 同源), 命中就走设备侧实现。
 */
object ScheduleManagerFactory {

    /**
     * 取当前生效的日程提醒实现
     */
    fun create(): ScheduleManager = PhoneCalendarScheduleManager()
}
