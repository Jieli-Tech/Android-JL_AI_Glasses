package com.jieli.ai.glasses.data.model.device

import android.bluetooth.BluetoothDevice

/**
 * FunctionData
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/22
 * note: 功能数据
 */
data class FunctionData(val device: BluetoothDevice, var op: Int, var data: Any? = null){


    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as FunctionData

        if (op != other.op) return false
        if (device != other.device) return false

        return true
    }

    override fun hashCode(): Int {
        var result = op
        result = 31 * result + device.hashCode()
        return result
    }
}
