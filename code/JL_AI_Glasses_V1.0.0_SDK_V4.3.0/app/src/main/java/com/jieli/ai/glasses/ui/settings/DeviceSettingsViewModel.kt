package com.jieli.ai.glasses.ui.settings

import android.bluetooth.BluetoothDevice
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.data.model.result.OpResult
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.tool.device.DeviceDataCleaner
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.ai.glasses.util.DeviceUtil
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.bean.configuration.BaseDeviceCfg
import com.jieli.bluetooth.bean.history.HistoryBluetoothDevice
import com.jieli.bluetooth.bean.settings.v0.StorageInformation
import com.jieli.bluetooth.constant.Command
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.constant.JLChipFlag
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.impl.rcsp.file.FileOpImpl
import com.jieli.bluetooth.interfaces.IActionCallback
import com.jieli.bluetooth.interfaces.rcsp.callback.BTRcspEventCallback
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback
import com.jieli.bluetooth.utils.BluetoothUtil

/**
 * DeviceSettingsViewModel
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/14
 * note: 设备设置逻辑实现
 */
class DeviceSettingsViewModel(val device: BluetoothDevice) : BluetoothViewModel() {

    private val fileOpImpl = FileOpImpl.instance(rcspController.rcspOp)

    private val _historyCtrlMLD = MutableLiveData<StateResult<HistoryBluetoothDevice>>()

    private var storageInfo: StorageInformation? = null

    val historyCtrlMLD: LiveData<StateResult<HistoryBluetoothDevice>>
        get() = _historyCtrlMLD

    private val btCallback = object : BTRcspEventCallback() {

        override fun onHistoryBluetoothDeviceChange(
            op: Int,
            historyDevice: HistoryBluetoothDevice?
        ) {
            if (op != HistoryBluetoothDevice.OP_DELETE) return
            historyDevice?.let {
                if(it.address == device.address || it.mappedAddress == device.address){
                    _historyCtrlMLD.value = StateResult(
                        OP_REMOVE_HISTORY,
                        StateResult.STATE_STOP,
                        ErrorCode.ERR_NONE,
                        data = it
                    )
                }
            }
        }
    }

    init {
        rcspController.addBTRcspEventCallback(btCallback)
    }

    override fun destroy() {
        rcspController.removeBTRcspEventCallback(btCallback)
        super.destroy()
    }

    fun isDeviceConnected(): Boolean = isConnected(device)

    fun getDeviceName(): String {
        var name = ""
        rcspController.getADVInfo(device)?.let {
            name = it.deviceName
        }
        if (name.isEmpty()) {
            var bleDevice = device
            getDeviceInfo(device)?.let { deviceInfo ->
                bleDevice = BluetoothUtil.getRemoteDevice(deviceInfo.bleAddr) ?: device
            }
            name = DeviceUtil.getDeviceName(getContext(), bleDevice)
        }
        return name
    }

    fun getChipName(): String {
        val deviceInfo = getDeviceInfo(device)
        val sdkFlag = JLChipFlag.printSDKType(deviceInfo?.sdkType ?: 0)
        val cfg = rcspController.getDeviceConfiguration(device) ?: return sdkFlag
        if (cfg is BaseDeviceCfg) {
            return cfg.chipInfo?.name ?: sdkFlag
        }
        return sdkFlag
    }

    fun getFirmwareVersion(): String = getDeviceInfo(device)?.versionName ?: "0.0.0"

    fun removeHistory() {
        val history = rcspController.findHistoryBluetoothDevice(device) ?: run {
            _historyCtrlMLD.value = StateResult(
                OP_REMOVE_HISTORY,
                StateResult.STATE_STOP,
                ErrorCode.SUB_ERR_NOT_FOUND_DATA,
                "No history found. address : ${device.address}"
            )
            return
        }
        if (_historyCtrlMLD.value?.state == StateResult.STATE_WORKING) {
            return
        }
        _historyCtrlMLD.value = StateResult(
            OP_REMOVE_HISTORY,
            StateResult.STATE_WORKING,
            ErrorCode.ERR_NONE,
            data = history
        )
        rcspController.removeHistoryBtDevice(history, object :
            IActionCallback<HistoryBluetoothDevice> {
            override fun onSuccess(message: HistoryBluetoothDevice?) {
                _historyCtrlMLD.value = StateResult(
                    OP_REMOVE_HISTORY,
                    StateResult.STATE_STOP,
                    ErrorCode.ERR_NONE,
                    data = message
                )
            }

            override fun onError(error: BaseError?) {
                _historyCtrlMLD.value = StateResult(
                    OP_REMOVE_HISTORY,
                    StateResult.STATE_STOP,
                    error?.subCode ?: ErrorCode.ERR_UNKNOWN,
                    error?.message,
                    data = history
                )
            }
        })
    }


    fun modifyDeviceName(newName: String) {
        rcspController.configDeviceName(device, newName, object : OnRcspActionCallback<Int> {
            override fun onSuccess(
                device: BluetoothDevice?,
                message: Int?
            ) {
                message?.let {
                    if (it == ErrorCode.ERR_NONE) {
                        rcspController.rebootDevice(device, null)
                        _opResultMLD.value = OpResult(OP_MODIFY_DEVICE_NAME, ErrorCode.ERR_NONE)
                    } else {
                        val error =
                            if (it == StateCode.ADV_SETTINGS_ERROR_DEVICE_NAME_LENGTH_OVER_LIMIT) {
                                BaseError(ErrorCode.SUB_ERR_PARAMETER, "Name is invalid.")
                            } else {
                                BaseError.buildResponseBadResult(it, Command.CMD_ADV_SETTINGS)
                            }
                        onError(device, error)
                    }
                }
            }

            override fun onError(
                device: BluetoothDevice?,
                error: BaseError?
            ) {
                error?.let {
                    _opResultMLD.value = OpResult(OP_MODIFY_DEVICE_NAME, it.subCode, it.message)
                }
            }
        })
    }

    fun getStorageInfo(): StorageInformation? = storageInfo

    fun syncStorageInfo() {
        val onlineStorage = fileOpImpl.onlineStorage?.firstOrNull()
        if (null == onlineStorage) {
            _opResultMLD.postValue(
                OpResult(
                    OP_GET_STORAGE_INFO,
                    ErrorCode.SUB_ERR_OP_FAILED,
                    "No online storage."
                )
            )
            return
        }
        if (!BluetoothUtil.deviceEquals(onlineStorage.device, device)) {
            _opResultMLD.postValue(
                OpResult(
                    OP_GET_STORAGE_INFO,
                    ErrorCode.SUB_ERR_PERIPHERAL_NOT_MATCH,
                    "Memory is not the target device."
                )
            )
            return
        }
        fileOpImpl.getStorageInfo(
            onlineStorage,
            RcspOpResult<StorageInformation>(OP_GET_STORAGE_INFO, success = { _, message ->
                storageInfo = message
            })
        )
    }

    fun resetDevice() {
        rcspController.resetDevice(device, BooleanResult(OP_RESET_DEVICE, success = { _, message ->
            removeHistory()
        }))

    }


    class Factory(private val device: BluetoothDevice) : ViewModelProvider.Factory {

        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DeviceSettingsViewModel(device) as T
        }
    }
}
