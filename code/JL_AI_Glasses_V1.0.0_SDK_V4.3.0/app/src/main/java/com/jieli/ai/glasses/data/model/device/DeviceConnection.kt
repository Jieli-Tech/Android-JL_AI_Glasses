package com.jieli.ai.glasses.data.model.device

import android.bluetooth.BluetoothDevice
import com.jieli.bluetooth.annotation.ConnectionState
import com.jieli.bluetooth.constant.StateCode

/**
 * ConnectionState
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/18
 * note: 连接状态
 */
data class DeviceConnection(
    val device: BluetoothDevice?,
    @property:ConnectionState val state: Int = StateCode.CONNECTION_DISCONNECT
) {

    fun isConnected(): Boolean = state == StateCode.CONNECTION_OK
}
