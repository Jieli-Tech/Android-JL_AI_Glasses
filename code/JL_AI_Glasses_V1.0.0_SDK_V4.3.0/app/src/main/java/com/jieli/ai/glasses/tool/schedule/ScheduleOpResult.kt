package com.jieli.ai.glasses.tool.schedule

/**
 * ScheduleOpResult - 日程写操作(增/删)的结果
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 日程增删结果
 * @since 2026/9/16
 *
 * note: 用结果类型而不是抛异常 —— 调用方(AI 对话的日程工具)要把每种失败翻译成不同的**口语话术**,
 *       「还没给我日历权限」与「提醒没加上」对用户是两件完全不同的事, 合并成一句他就不知道该做什么。
 *
 *       字段口径是**实现无关**的: 这里不出现「日历」「事件」这类手机侧的说法, 设备侧实现拿同一套结果
 *       回话(它的 store 就是「眼镜」)。
 */
sealed class ScheduleOpResult {

    /**
     * 新增成功
     *
     * @param id 新增日程在实现侧的标识(手机系统日历 = 事件 ID)
     * @param store 落到哪儿了(手机系统日历 = 日历名; 设备侧 = 设备名), 只用于日志复盘
     */
    data class Added(val id: Long, val store: String) : ScheduleOpResult()

    /**
     * 修改成功
     *
     * 没有 [Added.store]: 修改不动存储位置, 也就没有「落到哪儿了」可报。
     *
     * @param id 被改的那条日程在实现侧的标识
     */
    data class Updated(val id: Long) : ScheduleOpResult()

    /**
     * 删除完成
     *
     * @param count 实际删掉的日程数 (0 = 范围内没有匹配, **不是**失败)
     * @param recurringCount 其中重复日程的条数
     * @param titles 被删日程的名称(复盘用)
     * @param stores 被删日程所在位置的名称(复盘用, 见 [Added.store])
     */
    data class Deleted(
        val count: Int,
        val recurringCount: Int,
        val titles: List<String>,
        val stores: List<String>
    ) : ScheduleOpResult()

    /**
     * 本实现没有可写的存储
     *
     * 手机系统日历: 一本可写日历都没有, 且自建本地日历也失败; 设备侧: 日程槽位已满/该机型不支持。
     */
    object NoStore : ScheduleOpResult()

    /**
     * 权限缺失(手机系统日历: 包含「被系统自动撤销」—— Android 11+ 对长期未用的权限会自行回收)
     */
    object NoPermission : ScheduleOpResult()

    /**
     * 其它失败(存储侧拒收、异常等)
     */
    object Failed : ScheduleOpResult()
}
