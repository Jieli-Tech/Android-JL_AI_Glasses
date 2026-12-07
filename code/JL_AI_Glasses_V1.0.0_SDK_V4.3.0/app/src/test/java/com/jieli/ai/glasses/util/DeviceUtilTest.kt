package com.jieli.ai.glasses.util

import com.jieli.bluetooth.bean.history.HistoryBluetoothDevice
import com.jieli.bluetooth.constant.BluetoothConstant
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * DeviceUtil 的单元测试
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * @since 2026/9/24
 * note: 守的是**解除配对时清数据的地址口径**这条: 库里的 `mac` 列存的是 `getDeviceMac` 的落库值
 *       (优先 EDR 地址), 而历史记录里同一台设备可能以经典蓝牙 / BLE / 映射多个地址出现。
 *       漏掉任何一个都会让那部分记录清不掉, 而这类漏删只在真机上"某些记录莫名还在"时才看得出来。
 *
 * 用例都用 SPP/GATT 方式构造: 这两种方式下 [HistoryBluetoothDevice.getClassicAddress] /
 * [HistoryBluetoothDevice.getBleAddress] 直接读字段, 不碰 `DeviceAddrManager`(它要 SharedPreferences),
 * 所以能跑在纯 JVM 上。
 */
class DeviceUtilTest {

    companion object {

        private const val CLASSIC_ADDRESS = "AA:BB:CC:DD:EE:01"
        private const val MAPPED_ADDRESS = "AA:BB:CC:DD:EE:02"
    }

    @Test
    fun getHistoryDeviceAddresses_classicAndMappedAddress() {
        val history = HistoryBluetoothDevice()
            .setType(BluetoothConstant.PROTOCOL_TYPE_SPP)
            .setAddress(CLASSIC_ADDRESS)
            .setMappedAddress(MAPPED_ADDRESS)

        assertEquals(
            listOf(CLASSIC_ADDRESS, MAPPED_ADDRESS),
            DeviceUtil.getHistoryDeviceAddresses(history)
        )
    }

    @Test
    fun getHistoryDeviceAddresses_sameAddressInAllFields() {
        // 同一个地址在多个字段里重复出现时只保留一份, 免得对同一个 mac 反复删库删目录
        val history = HistoryBluetoothDevice()
            .setType(BluetoothConstant.PROTOCOL_TYPE_SPP)
            .setAddress(CLASSIC_ADDRESS)
            .setMappedAddress(CLASSIC_ADDRESS)

        assertEquals(listOf(CLASSIC_ADDRESS), DeviceUtil.getHistoryDeviceAddresses(history))
    }

    @Test
    fun getHistoryDeviceAddresses_emptyAddress() {
        // 地址全空时返回空列表, 调用方据此跳过清理 —— 不能退化成"删掉 mac 为空的那批记录"
        val history = HistoryBluetoothDevice()
            .setType(BluetoothConstant.PROTOCOL_TYPE_SPP)
            .setAddress("")
            .setMappedAddress("")

        assertEquals(emptyList<String>(), DeviceUtil.getHistoryDeviceAddresses(history))
    }
}
