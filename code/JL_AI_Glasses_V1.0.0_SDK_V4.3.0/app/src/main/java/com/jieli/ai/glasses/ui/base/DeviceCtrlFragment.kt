package com.jieli.ai.glasses.ui.base

import android.bluetooth.BluetoothDevice
import android.os.Bundle
import android.view.View
import androidx.lifecycle.Observer
import com.jieli.ai.glasses.data.model.device.DeviceConnection
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.utils.BluetoothUtil

/**
 * DeviceCtrlFragment
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/6/3 14:51
 * note: 设备控制界面基类
 */
abstract class DeviceCtrlFragment : BaseFragment() {

    /**
     * 操作设备
     */
    protected var targetDevice: BluetoothDevice? = null

    private val connectionObserver = Observer<DeviceConnection> {
        if (null == targetDevice || BluetoothUtil.deviceEquals(it.device, targetDevice)) {
            if (it.state != StateCode.CONNECTION_OK) {
                finish()
            }
        }
    }

    /**
     * 蓝牙操作逻辑实现
     */
    abstract fun getBluetoothViewModel(): BluetoothViewModel?

    override fun onDestroy() {
        super.onDestroy()
        removeObservers()
    }

    open fun addObservers() {
        getBluetoothViewModel()?.connectionMLD?.observeForever(connectionObserver)
    }

    open fun removeObservers() {
        getBluetoothViewModel()?.connectionMLD?.removeObserver(connectionObserver)
    }

}