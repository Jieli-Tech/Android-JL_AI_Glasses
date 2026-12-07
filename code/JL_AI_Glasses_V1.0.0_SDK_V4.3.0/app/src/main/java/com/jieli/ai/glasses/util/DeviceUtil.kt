package com.jieli.ai.glasses.util

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.jieli.bluetooth.bean.history.HistoryBluetoothDevice
import com.jieli.bluetooth.impl.rcsp.RCSPController
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.JL_Log

/**
 * DeviceUtil
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/20
 * note: 是否工具类
 */
object DeviceUtil {

    private val TAG = DeviceUtil::class.simpleName

    /**
     * 判断经典蓝牙是否已连接
     *
     * @param edrAddress 经典蓝牙地址
     * @return 结果
     */
    fun isClassicBluetoothConnected(context: Context, edrAddress: String?): Boolean {
        return isClassicBluetoothConnected(context, BluetoothUtil.getRemoteDevice(edrAddress))
    }

    /**
     * 判断经典蓝牙是否已连接
     *
     * @param context 上下文
     * @param device 设备
     * @return 结果
     */
    fun isClassicBluetoothConnected(context: Context, device: BluetoothDevice?): Boolean {
        if (null == device) return false
        val connectedList = BluetoothUtil.getSystemConnectedBtDeviceList(context)
        if (connectedList.isNullOrEmpty()) return false
        return connectedList.contains(device)
    }

    /**
     * 获取设备名称
     *
     * @param context 上下文
     * @param device 设备
     * @return 设备名称
     */
    fun getDeviceName(context: Context, device: BluetoothDevice): String {
        if (!hasBtNamePermission(context)) return "N/A"
        return try {
            device.name ?: "N/A"
        } catch (e: SecurityException) {
            //个别 ROM 即便权限检查组通过，底层 adapter 仍可能拒绝
            JL_Log.w(TAG, "getDeviceName", "SecurityException : " + e.message)
            "N/A"
        }
    }

    /**
     * 读设备名所需的权限
     *
     * `BLUETOOTH_CONNECT` 是 API 31 才引入的权限，在 Android 9 等低版本上查它**恒为 DENIED**
     * （PackageManager 里根本没有这条权限），曾导致 [getDeviceName] 在所有低版本机型上一直返回 N/A。
     * API 30 及以下读蓝牙名只需要 `BLUETOOTH`（normal 权限，manifest 声明即授予）。
     */
    private fun hasBtNamePermission(context: Context): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Manifest.permission.BLUETOOTH_CONNECT
        } else {
            Manifest.permission.BLUETOOTH
        }
        return ContextCompat.checkSelfPermission(context, permission) ==
                PackageManager.PERMISSION_GRANTED
    }

    /**
     * 格式化设备地址
     *
     * @param address 设备地址
     */
    fun formatDeviceAddress(address: String): String = address.replace(":", "")

    /**
     * 获取设备的稳定标识 MAC
     *
     * @param device 目标设备；不传 = 当前设备
     * @return 设备 MAC；完全拿不到设备信息时返回 null
     */
    fun getDeviceMac(device: BluetoothDevice? = null): String? {
        if (!RCSPController.isInit()) return null
        val rcspController = RCSPController.getInstance()
        val target = device ?: rcspController.usingDevice
        //Android 12+ 未授予 BLUETOOTH_CONNECT 时读 address 会抛 SecurityException；
        //这里捕获后继续走历史记录回落，避免整条链路直接崩掉
        val targetAddress = readBtAddress(target)
        if (target != null) {
            rcspController.getDeviceInfo(target)?.edrAddr?.takeIf { it.isNotEmpty() }?.let { return it }
            targetAddress.takeIf { it.isNotEmpty() }?.let { return it }
        }
        val list = rcspController.historyBluetoothDeviceList
        if (list.isNullOrEmpty()) return null
        val record = list.firstOrNull { history ->
            targetAddress.isNotEmpty() && (
                    history.address.equals(targetAddress, true) ||
                            history.mappedAddress.equals(targetAddress, true) ||
                            history.bleAddress.equals(targetAddress, true) ||
                            history.classicAddress.equals(targetAddress, true)
                    )
        } ?: list.first()
        return record.classicAddress.ifEmpty { record.address }
    }

    private fun readBtAddress(device: BluetoothDevice?): String {
        if (device == null) return ""
        return try {
            device.address.orEmpty()
        } catch (e: SecurityException) {
            JL_Log.w(TAG, "readBtAddress", "SecurityException : " + e.message)
            ""
        }
    }

    /**
     * 获取历史记录对应的全部设备地址 (经典蓝牙 / 设备 / 映射 / BLE)
     *
     * 库里的 `mac` 列是 [getDeviceMac] 的落库值(优先 EDR 地址), 而同一台设备在历史记录里可能
     * 以多个地址出现 —— 清理设备数据时必须都算上, 否则会漏删(例如只连过 BLE、还没拿到 EDR
     * 地址时落库的就是 BLE 地址)。
     *
     * @param history 历史记录
     * @return 去重后的地址列表; 地址全为空时返回空列表
     */
    fun getHistoryDeviceAddresses(history: HistoryBluetoothDevice): List<String> {
        return listOfNotNull(
            history.classicAddress, history.address,
            history.mappedAddress, history.bleAddress
        ).filter { it.isNotEmpty() }.distinct()
    }

}

