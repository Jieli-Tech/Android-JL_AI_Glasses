package com.jieli.ai.glasses.ui.settings.ota

import android.bluetooth.BluetoothDevice
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.jieli.ai.glasses.data.constant.Constants
import com.jieli.ai.glasses.data.model.ota.OtaServiceMessage
import com.jieli.ai.glasses.data.model.ota.ReconnectParam
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.tool.config.ConfigKit
import com.jieli.ai.glasses.tool.ota.OTAManager
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.ai.glasses.util.DeviceUtil
import com.jieli.ai.glasses.util.FileUtil
import com.jieli.bluetooth.utils.JL_Log
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.jl_bt_ota.constant.JL_Constant
import com.jieli.jl_bt_ota.constant.StateCode
import com.jieli.jl_bt_ota.interfaces.IUpgradeCallback
import com.jieli.jl_bt_ota.interfaces.rcsp.OnRcspCallback
import com.jieli.jl_bt_ota.model.base.BaseError
import java.io.File

/**
 * FirmwareOtaViewModel
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/15
 * note: 设备OTA逻辑实现
 */
class FirmwareOtaViewModel(val device: BluetoothDevice) : BluetoothViewModel() {

    companion object {

        private const val TAG = "FirmwareOtaViewModel"

        /* ======================================================= *
         * |||-------------------- OTA状态 ---------------------|||
         * ======================================================= */

        /**
         * 空闲状态
         */
        const val OTA_STATE_IDLE = 0

        /**
         * 发现新版本状态
         */
        const val OTA_STATE_FOUND_NEW_VERSION = 1

        /**
         * 下载文件状态
         */
        const val OTA_STATE_DOWNLOADING = 2

        /**
         * 传输文件状态
         */
        const val OTA_STATE_TRANSMISSING = 3

        /**
         * 回连设备状态
         */
        const val OTA_STATE_RECONNECT = 4

        /**
         * 升级中状态
         */
        const val OTA_STATE_UPGRADING = 5

        /**
         * 升级结束状态
         */
        const val OTA_STATE_STOP = 6


        /**
         * 已经是最新版本
         */
        const val ERR_LATEST_VERSION = -255
    }

    /**
     * OTA功能实现
     */
    private val otaManager = OTAManager(getContext())

    /**
     * 配置工具
     */
    private val configKit = ConfigKit.getInstance()

    /**
     * 初始化状态回调
     */
    private val _initMLD = MutableLiveData<Boolean>()

    /**
     * OTA状态回调
     */
    private val _otaStateMLD =
        MutableLiveData<StateResult<Any>>(StateResult(OP_FIRMWARE_OTA, OTA_STATE_IDLE))

    /**
     * OTA文件保存目录
     *
     * 每次访问重算，不能在建 VM 时定死：存储根/登录态/设备 mac 都可能晚于 VM 构造才就绪，
     * 定死会让 OTA 测试页在整个生命周期里指向空目录。
     */
    val otaFileFolderPath: String
        get() = FileUtil.createFunctionFolder(getContext(), getMac(device), Constants.DIR_OTA)

    var localFilePath: String? = null

    val initMLD: LiveData<Boolean> = _initMLD

    val otaStateMLD: LiveData<StateResult<Any>> = _otaStateMLD

    private val onRcspCallback = object : OnRcspCallback() {

        override fun onRcspInit(device: BluetoothDevice?, isInit: Boolean) {
            _initMLD.postValue(isInit)
        }
    }

    init {
        otaManager.addOnRcspCallback(onRcspCallback)
        if (rcspController.isDeviceConnected(device)) {
            otaManager.otaDevice = device
            otaManager.onBtDeviceConnection(device, StateCode.CONNECTION_OK)
        }
    }

    override fun destroy() {
        cancelOTA()
        otaManager.removeRcspCallback(onRcspCallback)
        otaManager.release()
        super.destroy()
    }

    fun isOtaInit(): Boolean = _initMLD.value ?: false

    fun isTestLocalOta(): Boolean = configKit.isTestLocalOta()

    fun isOTAProgressing(): Boolean {
        val otaState = _otaStateMLD.value ?: return false
        return otaState.state == OTA_STATE_DOWNLOADING || otaState.state == OTA_STATE_TRANSMISSING
                || otaState.state == OTA_STATE_UPGRADING
    }

    fun isOTA(): Boolean = otaManager.isOTA

    fun getOtaState(): StateResult<Any>? = _otaStateMLD.value

    fun getFirmwareVersion(): String = getDeviceInfo(device)?.versionName ?: ""

    fun getFirmwareVersionCode(): Int = getDeviceInfo(device)?.versionCode ?: 0

    fun executeOTA() {
        val otaState = _otaStateMLD.value ?: return
        when (otaState.state) {
            OTA_STATE_IDLE -> {
                //检查升级信息
                checkUpgradeInfo()
            }

            OTA_STATE_FOUND_NEW_VERSION -> {
                //下载升级文件
                if (otaState.data is OtaServiceMessage) {
                    val serviceMsg = otaState.data as OtaServiceMessage
                    downloadUpgradeFile(serviceMsg)
                }
            }
        }
    }

    fun cancelOTA() {
        val otaState = _otaStateMLD.value?.state ?: return
        if (otaState == OTA_STATE_DOWNLOADING) {
            cancelDownloadFile()
        } else if (otaState == OTA_STATE_TRANSMISSING || otaState == OTA_STATE_UPGRADING) {
            if (otaManager.isOTA) {
                otaManager.cancelOTA()
            }
        }
    }

    private fun checkUpgradeInfo() {
        if (isTestLocalOta()) {
            checkLocalOtaFile()
            return
        }
        _otaStateMLD.postValue(
            StateResult(
                OP_FIRMWARE_OTA, OTA_STATE_STOP,
                ERR_LATEST_VERSION, "It's already the latest version."
            )
        )
    }

    /**
     * 本地 OTA 目录是否可用
     *
     * 未登录/未连设备/存储根不可用时目录为空串，此时既不能枚举（`File("")` 是进程工作目录）
     * 也不能让用户选文件（会写到错误的落点）。
     */
    fun isLocalOtaFolderAvailable(): Boolean = otaFileFolderPath.isNotEmpty()

    private fun checkLocalOtaFile() {
        val folderPath = otaFileFolderPath
        val otaFiles = if (folderPath.isEmpty()) {
            JL_Log.w(TAG, "checkLocalOtaFile", "ota folder is empty, skip local file scan")
            emptyList()
        } else {
            FileUtil.listFiles(folderPath)
        }
        if (otaFiles.isEmpty()) {
            _otaStateMLD.postValue(
                StateResult(
                    OP_FIRMWARE_OTA,
                    OTA_STATE_STOP,
                    ErrorCode.SUB_ERR_NOT_FOUND_DATA
                )
            )
            return
        }
        val otaFilePath = localFilePath ?: otaFiles.first().path
        val otaFile = File(otaFilePath)
        val serviceMsg = OtaServiceMessage(
            configKit.getUserUUID(), otaFile.name,
            "0.0.0", otaFile.length(), otaFilePath, otaFile.hashCode().toString(),
            "【本地OTA测试】\n1. 测试OTA功能"
        )
        _otaStateMLD.postValue(
            StateResult(
                OP_FIRMWARE_OTA, OTA_STATE_FOUND_NEW_VERSION,
                ErrorCode.ERR_NONE, data = serviceMsg
            )
        )
    }

    private fun downloadUpgradeFile(serviceMsg: OtaServiceMessage) {
        if (isTestLocalOta()) {
            _otaStateMLD.value = StateResult<Any>(
                OP_FIRMWARE_OTA,
                OTA_STATE_DOWNLOADING,
                ErrorCode.ERR_NONE
            ).apply {
                progress = 100f
            }
            startFirmwareUpgrade(serviceMsg.url)
            return
        }
    }

    private fun cancelDownloadFile() {

    }

    private fun startFirmwareUpgrade(filePath: String) {
        otaManager.bluetoothOption.firmwareFilePath = filePath
        otaManager.startOTA(object : IUpgradeCallback {
            override fun onStartOTA() {

            }

            override fun onNeedReconnect(address: String?, isNewWay: Boolean) {
                _otaStateMLD.postValue(
                    StateResult(
                        OP_FIRMWARE_OTA,
                        OTA_STATE_RECONNECT,
                        ErrorCode.ERR_NONE,
                        data = ReconnectParam(address, isNewWay)
                    )
                )
            }

            override fun onProgress(type: Int, progress: Float) {
                if (type == JL_Constant.TYPE_CHECK_FILE) {
                    _otaStateMLD.value = StateResult<Any>(
                        OP_FIRMWARE_OTA,
                        OTA_STATE_TRANSMISSING, ErrorCode.ERR_NONE
                    ).apply {
                        this.progress = progress
                    }
                } else {
                    _otaStateMLD.value = StateResult<Any>(
                        OP_FIRMWARE_OTA,
                        OTA_STATE_UPGRADING, ErrorCode.ERR_NONE
                    ).apply {
                        this.progress = progress
                    }
                }
            }

            override fun onStopOTA() {
                _otaStateMLD.postValue(
                    StateResult(
                        OP_FIRMWARE_OTA,
                        OTA_STATE_STOP,
                        ErrorCode.ERR_NONE
                    )
                )
            }

            override fun onCancelOTA() {
                _otaStateMLD.postValue(
                    StateResult(
                        OP_FIRMWARE_OTA,
                        OTA_STATE_STOP, ErrorCode.SUB_ERR_OPERATION_CANCEL
                    )
                )
            }

            override fun onError(error: BaseError?) {
                _otaStateMLD.postValue(
                    StateResult(
                        OP_FIRMWARE_OTA, OTA_STATE_STOP, ErrorCode.SUB_ERR_OTA_FAILED,
                        error?.toString()
                    )
                )
            }
        })
    }


    class Factory(private val device: BluetoothDevice) : ViewModelProvider.NewInstanceFactory() {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return FirmwareOtaViewModel(device) as T
        }
    }
}
