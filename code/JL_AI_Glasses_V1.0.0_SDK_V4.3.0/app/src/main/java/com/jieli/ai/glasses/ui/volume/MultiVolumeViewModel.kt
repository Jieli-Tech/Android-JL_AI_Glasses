package com.jieli.ai.glasses.ui.volume

import android.bluetooth.BluetoothDevice
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.bluetooth.bean.device.voice.VolumeInfo
import com.jieli.bluetooth.interfaces.rcsp.callback.BTRcspEventCallback
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.JL_Log

/**
 * MultiVolumeViewModel
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/8
 * note: 调整多通道音量逻辑实现
 */
class MultiVolumeViewModel(private val device: BluetoothDevice) : BluetoothViewModel() {

    private val _volumeInfoMLD = MutableLiveData<VolumeInfo>()

    private val btCallback = object : BTRcspEventCallback() {

        override fun onVolumeChange(device: BluetoothDevice?, volume: VolumeInfo?) {
            if (BluetoothUtil.deviceEquals(this@MultiVolumeViewModel.device, device)) {
                volume?.let { info ->
                    _volumeInfoMLD.value = info
                }
            }
        }
    }

    val volumeInfoMLD: LiveData<VolumeInfo> = _volumeInfoMLD


    init {
        rcspController.addBTRcspEventCallback(btCallback)
    }

    override fun destroy() {
        rcspController.removeBTRcspEventCallback(btCallback)
        super.destroy()
    }

    fun isSupportSyncVolume(): Boolean {
        getDeviceInfo(device)?.let { deviceInfo ->
            return deviceInfo.isSupportVolumeSync
        }
        return false
    }

    fun isSupportMultiVolume(): Boolean {
        return rcspController.isSupportMultiVolume(device)
    }

    fun getMaxVolume(): Int {
        return rcspController.getMaxVolume(device)
    }

    fun syncVolumeInfo() {
        rcspController.getCurrentVolume(device, BooleanResult(OP_SYNC_VOLUME_INFO))
    }

    fun adjustMultiVolume(volume: VolumeInfo) {
        JL_Log.d(tag, "adjustMultiVolume", "set volume : $volume")
        rcspController.adjustMultiVolume(device, volume, BooleanResult(OP_SET_VOLUME))
    }

    @Suppress("UNCHECKED_CAST")
    class Factory(private val device: BluetoothDevice) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MultiVolumeViewModel(device) as T
        }
    }
}
