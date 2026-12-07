package com.jieli.ai.glasses.tool.schedule

import com.jieli.ai.glasses.data.model.schedule.ScheduleInfo

/**
 * ScheduleManager - 日程提醒的读写出入口
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 日程提醒的增/删/查抽象
 * @since 2026/9/16
 *
 * note: **为什么要有这层抽象**: 日程提醒的「家」可能在两端 —— 眼镜自己就能存(设备侧日程: 提醒不依赖
 *       手机在不在身边、也不需要日历权限), 也可以借手机的系统日历来放(当前实现)。两端的协议、能力、
 *       失败原因完全不同, 调用方(界面, 以及 AI 对话的日程工具)不该关心用的是哪一种, 只认这个接口。
 *
 *       实现由 [ScheduleManagerFactory] 按设备能力选, **设备侧优先**; 新增一种实现只需要写一个实现类 +
 *       在工厂里加一条分流, 调用方一行都不用改。
 *
 *       参数与返回值统一走 [ScheduleInfo](日程的数据模型), 不另设 DTO: 查询查出来的、新增要写进去的、
 *       要删掉的是**同一种东西**, 中间再转一层只会多一处字段漏搬。
 *
 *       另外: 实现**不抛异常**, 一律折算成结果类型(见 [ScheduleOpResult] / [ScheduleQueryResult]) ——
 *       调用方要靠失败分型给用户不同的说法(「没给日历权限」和「没加上」是两件事), 抛异常就会丢掉这个
 *       区分, 还会顺着 AI 对话的工具线程把异常变成一句用户听不懂的报错。
 */
interface ScheduleManager {

    companion object {

        /**
         * 新增日程时的占位序号
         *
         * 新增时还没有实现侧 ID(手机系统日历的事件 ID 由 provider 分配), 用它占位; 查询结果里不会出现。
         */
        const val NO_ID = 0L

        /**
         * 默认的日程类型 ([ScheduleInfo.type])
         *
         * 手机系统日历里只有一种日程, 一律用它; 设备侧将来可能返回真实分型(如 日程/纪念日)。
         */
        const val TYPE_NORMAL = 0
    }

    /**
     * 查询本 App 创建的全部日程提醒(计划中 + 已过期)
     *
     * 一次取全量, 不分页: 「计划中在前 + 已过期在后」这个顺序是**算出来的**(要先把重复日程展开成下一次
     * 触发时刻才能排), 存储层的 LIMIT 给不出这个顺序; 而数据源只有本 App 建的日程, 量级是几十条, 全量
     * 查询比翻页机制便宜。真涨到影响加载时, 再在实现内部做「全量取 + 内存分页」, 接口这层加 offset/limit
     * 即可, 调用方无感。
     *
     * @return 成功时按「计划中(近→远) + 已过期(新→旧)」排序
     */
    fun querySchedules(): ScheduleQueryResult

    /**
     * 新增日程提醒
     *
     * @param schedule 要新增的日程; 序号用 [NO_ID], 类型用 [TYPE_NORMAL], 重复方式见 [ScheduleRepeat]
     * @return [ScheduleOpResult.Added] / 失败分型
     */
    fun addSchedule(schedule: ScheduleInfo): ScheduleOpResult

    /**
     * 修改日程提醒 (详情页保存一条已有的日程)
     *
     * 与 [addSchedule] 分开而不是合成一个「有 ID 就改、没 ID 就加」的方法: 两者的失败面不一样(新增会
     * 碰到「没有可写日历」, 修改会碰到「这条日程已经不在了」), 调用方也要靠返回值判断自己该说什么。
     *
     * @param schedule 要保存的日程, 用它的序号([ScheduleInfo.id])定位
     * @return [ScheduleOpResult.Updated] / 失败分型
     */
    fun updateSchedule(schedule: ScheduleInfo): ScheduleOpResult

    /**
     * 删除**单条**日程提醒
     *
     * @param schedule 列表里选中的那一条
     * @return [ScheduleOpResult.Deleted] / 失败分型
     */
    fun deleteSchedule(schedule: ScheduleInfo): ScheduleOpResult

    /**
     * 在时间窗内删除日程 (标题模糊匹配, 命中多条**全部删除**)
     *
     * 面向「用户说了一句话」的入口(AI 对话的日程工具): 说话的人不会报序号, 只能按时间窗 + 内容去猜;
     * 界面上那条左滑删除用 [deleteSchedule], 认的是序号, 不会误伤同名的其它日程。
     *
     * 实现**只能删本 App 创建的事件**: 用户自己的日历事件不归 AI 管, 窗口 + 模糊标题的匹配
     * 一旦落到别人的事件上就是不可逆的数据破坏。
     *
     * @param startTime 窗口起点(含)
     * @param endTime 窗口终点(含)
     * @param titleQuery 标题关键词; 空串 = 只看时间窗
     * @return [ScheduleOpResult.Deleted] (count 可能为 0 = 窗口内没有匹配, 这不是失败) / 失败分型
     */
    fun deleteSchedules(startTime: Long, endTime: Long, titleQuery: String): ScheduleOpResult
}
