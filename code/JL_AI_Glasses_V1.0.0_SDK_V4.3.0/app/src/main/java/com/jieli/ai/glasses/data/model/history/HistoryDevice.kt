package com.jieli.ai.glasses.data.model.history

import com.jieli.bluetooth.annotation.ConnectionState
import com.jieli.bluetooth.bean.history.HistoryBluetoothDevice
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.utils.BluetoothUtil

/**
 * HistoryDevice
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/21
 * note: 历史设备
 */
data class HistoryDevice(
    /**
     * 历史记录
     */
    val history: HistoryBluetoothDevice,
    /**
     * 当前连接状态
     */
    @property:ConnectionState var state: Int = StateCode.CONNECTION_DISCONNECT,
    /**
     * 是否正在使用设备
     */
    var isUsing: Boolean = false
) {

    override fun toString(): String {
        return "HistoryDevice(history=$history, state=${BluetoothUtil.printConnectionState(state)})"
    }
}
