package com.jieli.ai.glasses.ui.settings.message

import android.bluetooth.BluetoothDevice
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.data.model.device.DeviceSettings
import com.jieli.ai.glasses.tool.config.ConfigKit
import com.jieli.ai.glasses.ui.base.BluetoothViewModel

/**
 * MessageNotificationViewModel
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/24
 * note: 消息通知界面
 */
class MessageNotificationViewModel(val device: BluetoothDevice) : BluetoothViewModel() {

    private val configKit = ConfigKit.getInstance()

    private val _deviceSettingsMLD = MutableLiveData<DeviceSettings>()

    val deviceSettingsMLD: LiveData<DeviceSettings> = _deviceSettingsMLD

    fun syncDeviceSettings() {
        val mac = getMac(device)
        val deviceSettings = configKit.getDeviceSettings(mac)?.cloneObject() ?: DeviceSettings(mac)
        _deviceSettingsMLD.value = deviceSettings
    }


    fun updateDeviceSettings(deviceSettings: DeviceSettings) {
        configKit.saveDeviceSettings(deviceSettings.mac, deviceSettings)
        _deviceSettingsMLD.value = deviceSettings
    }


    @Suppress("UNCHECKED_CAST")
    class Factory(private val device: BluetoothDevice) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MessageNotificationViewModel(device) as T
        }
    }
}