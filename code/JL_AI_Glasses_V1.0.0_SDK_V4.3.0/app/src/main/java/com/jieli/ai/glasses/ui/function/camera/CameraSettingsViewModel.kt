package com.jieli.ai.glasses.ui.function.camera

import android.bluetooth.BluetoothDevice
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.data.model.device.FunctionData
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.bluetooth.bean.av.RecordAudioSettings
import com.jieli.bluetooth.bean.av.RecordVideoSettings
import com.jieli.bluetooth.bean.av.RecordingAudioState
import com.jieli.bluetooth.bean.av.RecordingVideoState
import com.jieli.bluetooth.bean.av.ResourceMessage
import com.jieli.bluetooth.impl.rcsp.av.AudioVideoCtrlImpl
import com.jieli.bluetooth.interfaces.rcsp.av.OnAudioVideoEventCallback

/**
 * CameraSettingsViewModel
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/8/5
 * note: 相机设置功能实现
 */
class CameraSettingsViewModel(val device: BluetoothDevice) : BluetoothViewModel() {

    private val avCtrlImpl = AudioVideoCtrlImpl.getInstance(rcspController.rcspOp, device)

    private val _functionDataMLD = MutableLiveData<FunctionData>()

    private val avEventCallback = object : OnAudioVideoEventCallback {

        override fun onResourceMessageChange(
            device: BluetoothDevice,
            resource: ResourceMessage
        ) {

        }

        override fun onRecordVideoSettingsChange(
            device: BluetoothDevice,
            settings: RecordVideoSettings
        ) {
            _functionDataMLD.value =
                FunctionData(device, OP_READ_VIDEO_RECORDING_SETTINGS, settings)
        }

        override fun onRecordingVideoStateChange(
            device: BluetoothDevice,
            state: RecordingVideoState
        ) {

        }

        override fun onRecordAudioSettingsChange(
            device: BluetoothDevice,
            settings: RecordAudioSettings
        ) {

        }

        override fun onRecordingAudioStateChange(
            device: BluetoothDevice,
            state: RecordingAudioState
        ) {

        }
    }

    val functionDataMLD: LiveData<FunctionData>
        get() = _functionDataMLD

    init {
        avCtrlImpl.addOnAudioVideoEventCallback(avEventCallback)
    }

    override fun destroy() {
        avCtrlImpl.removeOnAudioVideoEventCallback(avEventCallback)
        super.destroy()
    }

    fun getRecordVideoSettings(): RecordVideoSettings? {
        getDeviceInfo(device)?.let { deviceInfo ->
            return deviceInfo.recordVideoSettings
        }
        return null
    }

    fun readRecordVideoSettings() {
        avCtrlImpl.readRecordVideoSettings(
            RcspOpResult<RecordVideoSettings>(
                OP_READ_VIDEO_RECORDING_SETTINGS
            )
        )
    }

    fun setRecordVideoSettings(settings: RecordVideoSettings) {
        avCtrlImpl.setRecordVideoSettings(settings, BooleanResult(OP_SET_VIDEO_RECORDING_SETTINGS))
    }


    @Suppress("UNCHECKED_CAST")
    class Factory(private val device: BluetoothDevice) : ViewModelProvider.Factory {

        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return CameraSettingsViewModel(device) as T
        }
    }
}