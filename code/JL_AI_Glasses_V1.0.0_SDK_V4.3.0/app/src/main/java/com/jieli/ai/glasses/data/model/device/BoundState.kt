package com.jieli.ai.glasses.data.model.device

import android.bluetooth.BluetoothDevice
import com.jieli.bluetooth.utils.BluetoothUtil

/**
 * BoundState
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/22
 * note: 配对状态
 */
data class BoundState(val device: BluetoothDevice, var state: Int = BluetoothDevice.BOND_NONE) {

    override fun toString(): String {
        return "BoundState(device=${BluetoothUtil.printBtDeviceInfo(device)}, state=${
            BluetoothUtil.printBoundState(
                state
            )
        })"
    }
}
