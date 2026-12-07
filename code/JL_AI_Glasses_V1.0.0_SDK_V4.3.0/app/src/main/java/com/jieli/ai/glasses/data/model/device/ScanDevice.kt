package com.jieli.ai.glasses.data.model.device

import android.bluetooth.BluetoothDevice
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.bluetooth.bean.BleScanMessage
import com.jieli.bluetooth.constant.BluetoothConstant
import com.jieli.bluetooth.utils.BluetoothUtil

/**
 * ScanDevice
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/18
 * note: 搜索设备信息
 */
data class ScanDevice(val device: BluetoothDevice, val bleScanMessage: BleScanMessage?) {

    /**
     * 连接设备
     */
    var connectingDevice: BluetoothDevice? = null

    /**
     * 已连接设备
     */
    var connectedDevice: BluetoothDevice? = null

    /**
     * 连接方式
     */
    var connectWay: Int = BluetoothConstant.PROTOCOL_TYPE_BLE
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as ScanDevice

        return device == other.device
    }

    override fun hashCode(): Int {
        return device.hashCode()
    }

    override fun toString(): String {
        return "ScanDevice(device=${BluetoothUtil.printBtDeviceInfo(GlassesApplication.application, device)}," +
                "\nbleScanMessage=$bleScanMessage, " +
                "\nconnectingDevice=${BluetoothUtil.printBtDeviceInfo(GlassesApplication.application, connectingDevice)}, " +
                "\nconnectedDevice=${{BluetoothUtil.printBtDeviceInfo(GlassesApplication.application, connectedDevice)}}, " +
                "\nconnectWay=${BluetoothUtil.printfConnectWay(connectWay)})"
    }


}
