package com.jieli.ai.glasses.ui.function.schedule

import android.bluetooth.BluetoothDevice
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.data.model.schedule.ScheduleInfo
import com.jieli.ai.glasses.tool.schedule.ScheduleManager
import com.jieli.ai.glasses.tool.schedule.ScheduleManagerFactory
import com.jieli.ai.glasses.tool.schedule.ScheduleOpResult
import com.jieli.ai.glasses.tool.schedule.ScheduleQueryResult
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.bluetooth.constant.ErrorCode
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * ScheduleRemindersViewModel
 *
 * @author zqjasonZhong
 * @email zhongzhuocheng@zh-jieli.com
 * @desc 日程提醒逻辑实现
 * @since 2026/8/21
 */
class ScheduleRemindersViewModel(val device: BluetoothDevice) : BluetoothViewModel() {

    companion object {

        /** 查询日程列表 */
        const val OP_QUERY_SCHEDULE = 0x9101

        /** 删除日程 */
        const val OP_DELETE_SCHEDULE = 0x9102

        /** 保存日程 (新增/修改) */
        const val OP_SAVE_SCHEDULE = 0x9103
    }

    /**
     * 日程提醒的存取入口
     *
     * 具体存在手机系统日历还是设备侧, 由工厂按设备能力选(见 [ScheduleManagerFactory]); 本类只认
     * 接口 —— 换实现时这里一行都不用改。与 AI 对话的日程工具共用同一份数据。
     */
    private val scheduleManager: ScheduleManager = ScheduleManagerFactory.create()

    /** 查询/删除都是 provider 的进程间调用, 放后台线程: 它可能耗时几十毫秒, 别卡住界面 */
    private val workService: ExecutorService = Executors.newSingleThreadExecutor()

    /** 日程列表回调 */
    private val _scheduleMLD = MutableLiveData<StateResult<List<ScheduleInfo>>>()
    val scheduleMLD: LiveData<StateResult<List<ScheduleInfo>>> = _scheduleMLD

    /** 删除日程结果回调 */
    private val _deleteScheduleMLD = MutableLiveData<StateResult<ScheduleInfo>>()
    val deleteScheduleMLD: LiveData<StateResult<ScheduleInfo>> = _deleteScheduleMLD

    /** 保存日程结果回调 */
    private val _saveScheduleMLD = MutableLiveData<StateResult<ScheduleInfo>>()
    val saveScheduleMLD: LiveData<StateResult<ScheduleInfo>> = _saveScheduleMLD

    /**
     * 查询本 App 创建的全部日程提醒(计划中 + 已过期)
     */
    fun querySchedules() {
        if (_scheduleMLD.value?.state == StateResult.STATE_WORKING) {
            //查询中
            return
        }
        _scheduleMLD.value = StateResult(
            OP_QUERY_SCHEDULE,
            StateResult.STATE_WORKING,
            ErrorCode.ERR_NONE
        )
        workService.execute {
            val result = when (val queryResult = scheduleManager.querySchedules()) {
                is ScheduleQueryResult.Success -> StateResult(
                    OP_QUERY_SCHEDULE,
                    StateResult.STATE_STOP,
                    ErrorCode.ERR_NONE,
                    data = queryResult.schedules
                )

                ScheduleQueryResult.NoPermission -> StateResult(
                    OP_QUERY_SCHEDULE,
                    StateResult.STATE_STOP,
                    ErrorCode.SUB_ERR_NO_PERMISSION
                )

                ScheduleQueryResult.Failed -> StateResult(
                    OP_QUERY_SCHEDULE,
                    StateResult.STATE_STOP,
                    ErrorCode.SUB_ERR_OP_FAILED
                )
            }
            _scheduleMLD.postValue(result)
        }
    }

    /**
     * 删除一条日程提醒
     *
     * 与查询不同, 这里**不挡并发**: 删除是用户点一下就该有一次结果的操作, 挡下来只会让第二次点击
     * 石沉大海(列表里那条还在, 也没有任何提示), 用户唯一的感受就是「点了没反应」。连点两次删的也
     * 是两条不同的日程, 由 [workService] 单线程串行执行即可。
     *
     * @param schedule 列表里选中的那一条
     */
    fun deleteSchedule(schedule: ScheduleInfo) {
        _deleteScheduleMLD.value = StateResult(
            OP_DELETE_SCHEDULE,
            StateResult.STATE_WORKING,
            ErrorCode.ERR_NONE
        )
        workService.execute {
            val code = when (scheduleManager.deleteSchedule(schedule)) {
                is ScheduleOpResult.Deleted -> ErrorCode.ERR_NONE
                ScheduleOpResult.NoPermission -> ErrorCode.SUB_ERR_NO_PERMISSION
                else -> ErrorCode.SUB_ERR_OP_FAILED
            }
            _deleteScheduleMLD.postValue(
                StateResult(OP_DELETE_SCHEDULE, StateResult.STATE_STOP, code, data = schedule)
            )
        }
    }

    /**
     * 保存一条日程提醒 (详情页)
     *
     * 新增还是修改由 [ScheduleInfo.id] 区分: 占位值([ScheduleManager.NO_ID])是新增, 否则是改一条已有的
     * —— 见 [ScheduleManager] 里两个方法分开的理由。
     *
     * @param schedule 详情页上填好的日程
     */
    fun saveSchedule(schedule: ScheduleInfo) {
        _saveScheduleMLD.value = StateResult(
            OP_SAVE_SCHEDULE,
            StateResult.STATE_WORKING,
            ErrorCode.ERR_NONE
        )
        workService.execute {
            val result = if (schedule.id == ScheduleManager.NO_ID) {
                scheduleManager.addSchedule(schedule)
            } else {
                scheduleManager.updateSchedule(schedule)
            }
            val code = when (result) {
                is ScheduleOpResult.Added, is ScheduleOpResult.Updated -> ErrorCode.ERR_NONE
                ScheduleOpResult.NoPermission -> ErrorCode.SUB_ERR_NO_PERMISSION
                else -> ErrorCode.SUB_ERR_OP_FAILED
            }
            _saveScheduleMLD.postValue(
                StateResult(OP_SAVE_SCHEDULE, StateResult.STATE_STOP, code, data = schedule)
            )
        }
    }

    override fun destroy() {
        workService.shutdownNow()
    }

    @Suppress("UNCHECKED_CAST")
    class Factory(private val device: BluetoothDevice) : ViewModelProvider.Factory {

        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ScheduleRemindersViewModel(device) as T
        }
    }
}
