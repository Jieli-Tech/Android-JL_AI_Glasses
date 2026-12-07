package com.jieli.ai.glasses.ui.base

import android.bluetooth.BluetoothDevice
import android.content.Context
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.R
import com.jieli.ai.glasses.data.model.device.DeviceConnection
import com.jieli.ai.glasses.data.model.result.OpResult
import com.jieli.bluetooth.annotation.ConnectionState
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.bean.device.DeviceInfo
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.impl.rcsp.RCSPController
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspActionCallback
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspCallback
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.CommonUtil
import com.jieli.bluetooth.utils.JL_Log

/**
 * BluetoothViewModel
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/18
 * note: 蓝牙控制器ViewModel
 */
open class BluetoothViewModel : BaseViewModel() {

    companion object {

        /* ========================================= *
         * 蓝牙功能
         * ========================================= */

        /** 配对设备流程 */
        const val OP_PAIR_DEVICE_FLOW = 0xB000

        /** 搜索设备 */
        const val OP_SCAN_DEVICE = 0xB001

        /** 连接设备 */
        const val OP_CONNECT_DEVICE = 0xB002

        /** 重连历史记录 */
        const val OP_RECONNECT_HISTORY = 0xB003

        /** 移除历史记录 */
        const val OP_REMOVE_HISTORY = 0xB004

        /** 切换设备 */
        const val OP_SWITCH_DEVICE = 0xB005

        /* ========================================= *
         * 设备功能
         * ========================================= */

        /** 同步EQ信息 */
        const val OP_SYNC_EQ_INFO = 0xC001

        /** 设置EQ模式 */
        const val OP_SET_EQ_MODE = 0xC002

        /** 同步音量信息 */
        const val OP_SYNC_VOLUME_INFO = 0xC003

        /** 设置音量 */
        const val OP_SET_VOLUME = 0xC004

        /** 同步电量信息 */
        const val OP_SYNC_BATTERY_INFO = 0xC005

        /** 修改设备名称 */
        const val OP_MODIFY_DEVICE_NAME = 0xC006

        /** 获取存储信息 */
        const val OP_GET_STORAGE_INFO = 0xC007

        /** 恢复出厂设置 */
        const val OP_RESET_DEVICE = 0xC008

        /** 同步USB在线状态 */
        const val OP_SYNC_USB_ONLINE_STATE = 0xC009

        /** 切换设备工作模式 */
        const val OP_SWITCH_DEVICE_MODE = 0xC00A

        /* ========================================= *
         * AI功能
         * ========================================= */

        /** 开启AI录音 */
        const val OP_START_AI_RECORD = 0xD001

        /** 停止AI录音 */
        const val OP_STOP_AI_RECORD = 0xD002

        /** 读取视频录制配置 */
        const val OP_READ_VIDEO_RECORDING_SETTINGS = 0xD003

        /** 设置视频录制配置 */
        const val OP_SET_VIDEO_RECORDING_SETTINGS = 0xD004

        /** 通知资源信息 */
        const val OP_NOTIFY_RESOURCE_MESSAGE = 0xD005

        /** 进入翻译模式 */
        const val OP_ENTER_TRANSLATION_MODE = 0xD006

        /** 退出翻译模式 */
        const val OP_EXIT_TRANSLATION_MODE = 0xD007

        /** 同步翻译模式 */
        const val OP_SYNC_TRANSLATION_MODE = 0xD008

        /** AI翻译 */
        const val OP_AI_TRANSLATION = 0xD009

        /** 设备录音 */
        const val OP_DEVICE_RECORD = 0xD00A

        /** 保存翻译记录 */
        const val OP_SAVE_TRANSLATION_RECORD = 0xD00B

        /** 播放音频 */
        const val OP_PLAY_AUDIO = 0xD00C

        /* ========================================= *
         * OTA功能
         * ========================================= */
        /** 固件OTA */
        const val OP_FIRMWARE_OTA = 0xF001


        /**
         * 打印操作码
         */
        fun printOperation(op: Int): String = when (op) {
            OP_PAIR_DEVICE_FLOW -> "OP_PAIR_DEVICE_FLOW(${formatOpCode(op)})"
            OP_SCAN_DEVICE -> "OP_SCAN_DEVICE(${formatOpCode(op)})"
            OP_CONNECT_DEVICE -> "OP_CONNECT_DEVICE(${formatOpCode(op)})"
            OP_RECONNECT_HISTORY -> "OP_RECONNECT_HISTORY(${formatOpCode(op)})"
            OP_REMOVE_HISTORY -> "OP_REMOVE_HISTORY(${formatOpCode(op)})"
            OP_SWITCH_DEVICE -> "OP_SWITCH_DEVICE(${formatOpCode(op)})"

            OP_SYNC_EQ_INFO -> "OP_SYNC_EQ_INFO(${formatOpCode(op)})"
            OP_SET_EQ_MODE -> "OP_SET_EQ_MODE(${formatOpCode(op)})"
            OP_SYNC_VOLUME_INFO -> "OP_SYNC_VOLUME_INFO(${formatOpCode(op)})"
            OP_SET_VOLUME -> "OP_SET_VOLUME(${formatOpCode(op)})"
            OP_SYNC_BATTERY_INFO -> "OP_SYNC_BATTERY_INFO(${formatOpCode(op)})"
            OP_MODIFY_DEVICE_NAME -> "OP_MODIFY_DEVICE_NAME(${formatOpCode(op)})"
            OP_GET_STORAGE_INFO -> "OP_GET_STORAGE_INFO(${formatOpCode(op)})"
            OP_RESET_DEVICE -> "OP_RESET_DEVICE(${formatOpCode(op)})"
            OP_SYNC_USB_ONLINE_STATE -> "OP_SYNC_USB_ONLINE_STATE(${formatOpCode(op)})"
            OP_SWITCH_DEVICE_MODE -> "OP_SWITCH_DEVICE_MODE(${formatOpCode(op)})"

            OP_START_AI_RECORD -> "OP_START_AI_RECORD(${formatOpCode(op)})"
            OP_STOP_AI_RECORD -> "OP_STOP_AI_RECORD(${formatOpCode(op)})"
            OP_READ_VIDEO_RECORDING_SETTINGS -> "OP_READ_VIDEO_RECORDING_SETTINGS(${formatOpCode(op)})"
            OP_SET_VIDEO_RECORDING_SETTINGS -> "OP_SET_VIDEO_RECORDING_SETTINGS(${formatOpCode(op)})"
            OP_NOTIFY_RESOURCE_MESSAGE -> "OP_NOTIFY_RESOURCE_MESSAGE(${formatOpCode(op)})"
            OP_ENTER_TRANSLATION_MODE -> "OP_ENTER_TRANSLATION_MODE(${formatOpCode(op)})"
            OP_EXIT_TRANSLATION_MODE -> "OP_EXIT_TRANSLATION_MODE(${formatOpCode(op)})"
            OP_SYNC_TRANSLATION_MODE -> "OP_SYNC_TRANSLATION_MODE(${formatOpCode(op)})"
            OP_AI_TRANSLATION -> "OP_AI_TRANSLATION(${formatOpCode(op)})"
            OP_DEVICE_RECORD -> "OP_DEVICE_RECORD(${formatOpCode(op)})"
            OP_SAVE_TRANSLATION_RECORD -> "OP_SAVE_TRANSLATION_RECORD(${formatOpCode(op)})"
            OP_PLAY_AUDIO -> "OP_PLAY_AUDIO(${formatOpCode(op)})"

            OP_FIRMWARE_OTA -> "OP_FIRMWARE_OTA(${formatOpCode(op)})"
            else -> "OP_UNKNOWN(${formatOpCode(op)})"
        }

        /**
         * 获取操作码字符串
         */
        fun getOperationString(
            context: Context = GlassesApplication.application,
            op: Int
        ): String = when (op) {
            OP_PAIR_DEVICE_FLOW -> context.getString(R.string.op_pair_device)
            OP_SCAN_DEVICE -> context.getString(R.string.op_scan_device)
            OP_CONNECT_DEVICE -> context.getString(R.string.op_connect_device)
            OP_RECONNECT_HISTORY -> context.getString(R.string.op_reconnect_history)
            OP_REMOVE_HISTORY -> context.getString(R.string.op_remove_history)
            OP_SWITCH_DEVICE -> context.getString(R.string.op_switch_device)

            OP_SYNC_EQ_INFO -> context.getString(R.string.op_sync_eq_info)
            OP_SET_EQ_MODE -> context.getString(R.string.op_set_eq_mode)
            OP_SYNC_VOLUME_INFO -> context.getString(R.string.op_sync_volume_info)
            OP_SET_VOLUME -> context.getString(R.string.op_set_volume)
            OP_SYNC_BATTERY_INFO -> context.getString(R.string.op_sync_battery_info)
            OP_MODIFY_DEVICE_NAME -> context.getString(R.string.op_modify_device_name)
            OP_GET_STORAGE_INFO -> context.getString(R.string.op_get_storage_info)
            OP_RESET_DEVICE -> context.getString(R.string.op_reset_device)
            OP_SYNC_USB_ONLINE_STATE -> context.getString(R.string.op_sync_usb_online_state)
            OP_SWITCH_DEVICE_MODE -> context.getString(R.string.op_switch_device_mode)

            OP_START_AI_RECORD -> context.getString(R.string.op_start_ai_record)
            OP_STOP_AI_RECORD -> context.getString(R.string.op_stop_ai_record)
            OP_READ_VIDEO_RECORDING_SETTINGS -> context.getString(R.string.op_read_record_video_settings)
            OP_SET_VIDEO_RECORDING_SETTINGS -> context.getString(R.string.op_set_record_video_settings)
            OP_NOTIFY_RESOURCE_MESSAGE -> context.getString(R.string.op_notify_resource_msg)
            OP_ENTER_TRANSLATION_MODE -> context.getString(R.string.op_enter_translation_mode)
            OP_EXIT_TRANSLATION_MODE -> context.getString(R.string.op_exit_translation_mode)
            OP_SYNC_TRANSLATION_MODE -> context.getString(R.string.op_sync_translation_mode)
            OP_AI_TRANSLATION -> context.getString(R.string.op_ai_translation)
            OP_DEVICE_RECORD -> context.getString(R.string.op_device_record)
            OP_SAVE_TRANSLATION_RECORD -> context.getString(R.string.op_save_translation_record)
            OP_PLAY_AUDIO -> context.getString(R.string.op_play_audio)

            OP_FIRMWARE_OTA -> context.getString(R.string.op_firmware_ota)

            else -> "OP_UNKNOWN(${formatOpCode(op)})"
        }

        /**
         * 格式化操作码为十六进制字符串，如 0xB000
         */
        private fun formatOpCode(op: Int): String = CommonUtil.formatString("0x%04X", op)

        fun printOpFailedMsg(context: Context, op: Int, code: Int, message: String?): String {
            return CommonUtil.formatString(
                "[%s] %s,\n%s : %s,\n%s : %s",
                getOperationString(context, op),
                context.getString(R.string.op_failed),
                context.getString(R.string.error_code), CommonUtil.formatInt(code),
                context.getString(R.string.error_msg), message ?: ""
            )
        }

    }

    /**
     * RCSP设备控制器
     */
    val rcspController = RCSPController.getInstance()!!

    /**
     * 设备连接状态
     */
    private val _connectionMLD = MutableLiveData<DeviceConnection>()

    /**
     * 操作结果
     */
    protected val _opResultMLD = MutableLiveData<OpResult<Any>>()

    val connectionMLD: LiveData<DeviceConnection> = _connectionMLD

    val opResultMLD: LiveData<OpResult<Any>> = _opResultMLD

    private val onRcspCallback = object : OnRcspCallback() {

        override fun onConnectStateChange(device: BluetoothDevice?, status: Int) {
            if (null == device) return
            if (status != StateCode.CONNECTION_OK) {
                _connectionMLD.value = DeviceConnection(device, status)
            }
        }

        override fun onRcspInit(device: BluetoothDevice?, code: Int) {
            if (null == device || code != ErrorCode.ERR_NONE) return
            // 「初始化成功」不等于链路还活着：断开与初始化是两条并发路径，初始化回调可能**晚于**
            // 断开事件到达（实测 RcspDataHandler[release] 之后 0~1ms 仍收到 onRcspInit(ERR_NONE)）。
            // 直接置 OK 会把已经掉线的设备显示成"已连接"，几毫秒后断开回调又把它刷回去，
            // 界面在"已连接/断开"之间抖动（见 log_app_20260915095137）。落 UI 前先确认链路仍在。
            if (!isConnected(device)) {
                JL_Log.w(
                    tag, "onRcspInit",
                    "rcsp init ok but device is not connected, ignore. device : ${
                        printfDeviceMsg(
                            device
                        )
                    }"
                )
                return
            }
            _connectionMLD.value = DeviceConnection(device, StateCode.CONNECTION_OK)
        }

        override fun onSwitchConnectedDevice(device: BluetoothDevice?) {
            if (null == device) return
            _connectionMLD.value = DeviceConnection(device, StateCode.CONNECTION_OK)
        }

    }

    init {
        rcspController.registerOnRcspCallback(onRcspCallback)

        getUsingDevice()?.let {
            _connectionMLD.postValue(DeviceConnection(it, StateCode.CONNECTION_OK))
        } ?: getConnectingDevice()?.let {
            _connectionMLD.postValue(DeviceConnection(it, StateCode.CONNECTION_CONNECTING))
        } ?: run {
            _connectionMLD.postValue(DeviceConnection(null, StateCode.CONNECTION_DISCONNECT))
        }
    }

    override fun destroy() {
        rcspController.unregisterOnRcspCallback(onRcspCallback)
        super.destroy()
    }

    fun isMultiDeviceManagerMode(): Boolean = rcspController.bluetoothOption.isUseMultiDevice

    fun isConnected(device: BluetoothDevice? = getUsingDevice()): Boolean {
        if (device == null) return false
        return rcspController.isDeviceConnected(device)
    }

    fun isConnecting(device: BluetoothDevice? = getConnectingDevice()): Boolean {
        if (device == null) return false
        val connectingDev = getConnectingDevice() ?: return false
        return BluetoothUtil.deviceEquals(device, connectingDev)
    }

    fun isUsingDevice(device: BluetoothDevice?): Boolean {
        if (null == device) return false;
        return BluetoothUtil.deviceEquals(device, getUsingDevice());
    }

    @ConnectionState
    fun getConnectState(device: BluetoothDevice?): Int {
        if (null == device) return StateCode.CONNECTION_DISCONNECT
        if (isConnected(device)) return StateCode.CONNECTION_OK
        if (isConnecting(device)) return StateCode.CONNECTION_CONNECTING
        return StateCode.CONNECTION_DISCONNECT
    }

    fun getUsingDevice(): BluetoothDevice? = rcspController.usingDevice

    fun getConnectingDevice(): BluetoothDevice? = rcspController.btOperation.connectingDevice

    fun getDeviceInfo(device: BluetoothDevice? = getUsingDevice()): DeviceInfo? =
        rcspController.getDeviceInfo(device)

    fun getWorkMode(device: BluetoothDevice? = getUsingDevice()): Int =
        rcspController.getWorkMode(device)

    /**
     * 切换设备工作模式
     *
     * @param device   目标设备，默认为当前使用中的设备
     * @param mode     目标模式，取值见 [com.jieli.bluetooth.constant.AttrAndFunCode.SYS_INFO_FUNCTION_BT]
     *                 与 [com.jieli.bluetooth.constant.AttrAndFunCode.SYS_INFO_FUNCTION_PC_SLAVE]
     * @param callback 结果回调，为空时使用默认回调上报到 [opResultMLD]
     */
    fun switchDeviceMode(
        device: BluetoothDevice? = getUsingDevice(),
        mode: Int,
        callback: OnRcspActionCallback<Boolean>? = null
    ) {
        if (device == null || !isConnected(device)) {
            //未连接设备时直接回调错误，避免未连接场景误发切换命令
            (callback ?: BooleanResult(OP_SWITCH_DEVICE_MODE))
                .onError(device, BaseError(ErrorCode.SUB_ERR_REMOTE_DEVICE_DISCONNECT))
            return
        }
        rcspController.switchDeviceMode(device, mode, callback ?: BooleanResult(OP_SWITCH_DEVICE_MODE))
    }

    fun getMac(device: BluetoothDevice? = getUsingDevice()): String {
        getDeviceInfo(device)?.let { deviceInfo ->
            return deviceInfo.edrAddr.ifEmpty { device?.address ?: "" }
        }
        return ""
    }

    protected fun printfDeviceMsg(device: BluetoothDevice?): String =
        BluetoothUtil.printBtDeviceInfo(getContext(), device)

    open inner class BooleanResult(
        op: Int,
        success: ((device: BluetoothDevice?, message: Boolean?) -> Unit)? = null,
        failure: ((device: BluetoothDevice?, error: BaseError?) -> Unit)? = null
    ) : RcspOpResult<Boolean>(op, success, failure)

    open inner class RcspOpResult<T>(
        val op: Int,
        val success: ((device: BluetoothDevice?, message: T?) -> Unit)? = null,
        val failure: ((device: BluetoothDevice?, error: BaseError?) -> Unit)? = null
    ) : OnRcspActionCallback<T> {
        override fun onSuccess(device: BluetoothDevice?, message: T?) {
            success?.invoke(device, message)
            _opResultMLD.value = OpResult(op, ErrorCode.ERR_NONE, "Success", message)
        }

        override fun onError(
            device: BluetoothDevice?,
            error: BaseError?
        ) {
            if (device != null && error != null) {
                JL_Log.e(
                    tag,
                    "opResultMLD",
                    "(onError) ---> device : ${printfDeviceMsg(device)}, op : ${printOperation(op)}, error : $error"
                )
            }
            failure?.invoke(device, error)
            _opResultMLD.value = OpResult(op, error?.subCode ?: -1, error?.message)
        }

    }
}