package com.jieli.ai.glasses.tool.ota

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.content.Context
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.impl.rcsp.RCSPController
import com.jieli.bluetooth.interfaces.bluetooth.BluetoothCallbackImpl
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspCallback
import com.jieli.bluetooth.tool.DeviceAddrManager
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.jl_bt_ota.constant.BluetoothConstant
import com.jieli.jl_bt_ota.impl.BluetoothOTAManager
import com.jieli.jl_bt_ota.interfaces.IUpgradeCallback
import com.jieli.jl_bt_ota.interfaces.rcsp.ICmdSnGenerator
import com.jieli.jl_bt_ota.model.BluetoothOTAConfigure
import com.jieli.jl_bt_ota.model.base.BaseError
import com.jieli.jl_bt_ota.model.ble.BleConnectParam
import com.jieli.jl_bt_ota.util.JL_Log
import java.util.UUID

/**
 * OTAManager
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/7/16 9:24
 * note: OTA功能实现
 */
class OTAManager(context: Context) : BluetoothOTAManager(context) {

    companion object {

        /**
         * 是否有一次 OTA 正在进行
         *
         * OTA 期间正常 RCSP 命令本来就可能超时（设备在升级/重启），链路看门狗（[RcspLinkGuard]）
         * 必须让路，不能自动断开重连去打断升级。OTAManager 是跟着升级页创建的实例，拿不到全局状态，
         * 所以只能放进程级标志；升级页销毁时 [release] 会兜底清掉。
         */
        @Volatile
        var isRunning: Boolean = false
            private set
    }

    /**
     * RCSP设备控制器
     */
    private val rcspController = RCSPController.getInstance()

    /**
     * 设备地址管理
     *//*
    private val deviceAddrManager = DeviceAddrManager.getInstance()

    *//**
     * 重连设备信息
     *//*
    private val reconnectDeviceInfo = ReconnectDeviceInfo()*/

    /**
     * 目标升级设备
     */
    var otaDevice: BluetoothDevice? = null

    /**
     * RCSP状态回调
     */
    private val rcspCallback = object : OnRcspCallback() {

        override fun onRcspInit(device: BluetoothDevice?, code: Int) {
            if (code == ErrorCode.ERR_NONE) {
                if (otaDevice == null) {
                    otaDevice = device
                }
                onBtDeviceConnection(device, com.jieli.jl_bt_ota.constant.StateCode.CONNECTION_OK)
            }
        }

        override fun onConnectStateChange(device: BluetoothDevice?, status: Int) {
            if (BluetoothUtil.deviceEquals(
                    device,
                    otaDevice
                ) && status != StateCode.CONNECTION_OK
            ) {
                if (status != StateCode.CONNECTION_CONNECTING) {
                    otaDevice = null
                }
                onBtDeviceConnection(device, convertConnection(status))
            }
        }
    }

    /**
     * 蓝牙事件回调
     */
    private val bluetoothEventCallback = object : BluetoothCallbackImpl() {

        override fun onBleDataNotification(
            device: BluetoothDevice?,
            serviceUuid: UUID?,
            characteristicsUuid: UUID?,
            data: ByteArray?
        ) {
            if (BluetoothUtil.deviceEquals(device, otaDevice)) {
                onReceiveDeviceData(device, data)
            }
        }

        override fun onSppDataNotification(device: BluetoothDevice?, data: ByteArray?) {
            if (BluetoothUtil.deviceEquals(device, otaDevice)) {
                onReceiveDeviceData(device, data)
            }
        }
    }


    init {
        rcspController.registerOnRcspCallback(rcspCallback)
        rcspController.btOperation.registerBluetoothCallback(bluetoothEventCallback)
        configureOTA()
    }

    override fun getConnectedDevice(): BluetoothDevice? = otaDevice

    override fun getConnectedBluetoothGatt(): BluetoothGatt? =
        rcspController.btOperation.getDeviceGatt(connectedDevice)

    // 旧版本单备份实现，仅供参考
    // 新版本使用自动回连BLE，不会调用该方法
    override fun connectBluetoothDevice(device: BluetoothDevice?) {
        JL_Log.d(TAG, "connectBluetoothDevice", "$device")
//        val address = device?.address ?: return
//        reconnectDeviceInfo.reconnectBleAddress = address
//        if (reconnectDeviceInfo.isNewReconnectWay) { //记录回连设备地址
//            deviceAddrManager.updateHistoryOtaAddress(reconnectDeviceInfo.targetAddress, address)
//        }
//        deviceAddrManager.saveSkipHistoryDevice(address)
//        rcspController.connectDevice(
//            device, com.jieli.bluetooth.constant.BluetoothConstant.PROTOCOL_TYPE_BLE)
    }

    override fun disconnectBluetoothDevice(device: BluetoothDevice?) {
        JL_Log.d(TAG, "disconnectBluetoothDevice", "$device")
        rcspController.disconnectDevice(device)
    }

    override fun sendDataToDevice(
        device: BluetoothDevice?,
        data: ByteArray?
    ): Boolean = rcspController.sendDataToDevice(device, data)


    override fun release() {
        isRunning = false
        rcspController.unregisterOnRcspCallback(rcspCallback)
        rcspController.btOperation.unregisterBluetoothCallback(bluetoothEventCallback)
        super.release()
    }

    override fun startOTA(callback: IUpgradeCallback?) {
        isRunning = true
        super.startOTA(object : IUpgradeCallback {
            override fun onStartOTA() {
//                reconnectDeviceInfo.reset()
                callback?.onStartOTA()
            }

            override fun onNeedReconnect(address: String?, isNewWay: Boolean) {
                /*otaDevice?.let {
                    reconnectDeviceInfo.apply {
                        targetAddress = it.address
                        srcBleAddress = address
                        isNewReconnectWay = isNewWay
                    }
                }*/
                if (!bluetoothOption.isUseReconnect && bluetoothOption.bleConnectParam != null) {
                    //自动回连
                    if (!bluetoothOption.isUseAuthDevice) {
                        bluetoothOption.isUseAuthDevice = true
                    }
                }
                callback?.onNeedReconnect(address, isNewWay)
            }

            override fun onProgress(type: Int, progress: Float) {
                callback?.onProgress(type, progress)
            }

            override fun onStopOTA() {
                handleStopOta()
                callback?.onStopOTA()
            }

            override fun onCancelOTA() {
                handleStopOta()
                callback?.onCancelOTA()
            }

            override fun onError(error: BaseError?) {
                handleStopOta()
                callback?.onError(error)
            }
        })
    }

    private fun convertConnection(status: Int): Int {
        return when (status) {
            StateCode.CONNECTION_OK, StateCode.CONNECTION_CONNECTED -> com.jieli.jl_bt_ota.constant.StateCode.CONNECTION_OK
            StateCode.CONNECTION_CONNECTING -> com.jieli.jl_bt_ota.constant.StateCode.CONNECTION_CONNECTING
            else -> com.jieli.jl_bt_ota.constant.StateCode.CONNECTION_DISCONNECT
        }
    }

    private fun configureOTA() {
        val device = rcspController.usingDevice
        val otaCfg = BluetoothOTAConfigure.createDefault().apply {
            val connectWay = if (rcspController.btOperation.isConnectedDevice(device)) {
                if (rcspController.btOperation.isConnectedSppDevice(device)) {
                    BluetoothConstant.PROTOCOL_TYPE_SPP
                } else {
                    BluetoothConstant.PROTOCOL_TYPE_BLE
                }
            } else {
                BluetoothConstant.PROTOCOL_TYPE_BLE
            }
            priority = connectWay
            isUseReconnect = false //不使用自定义回连策略
            isUseAuthDevice = false //因为杰理之家SDK已经设备认证过了，不需要重复设备认证
            //低延时模式，功耗高，只允许前台使用，但是扫描效果最好
            bleScanMode = com.jieli.bluetooth.constant.BluetoothConstant.SCAN_MODE_LOW_LATENCY
            //多个杰理库统一SN的计算方式
            snGenerator =
                ICmdSnGenerator { rcspController.bluetoothOption.cmdSnGenerator.getRcspCmdSeq(device) }
            //设置库内自动回连BLE参数
            bleConnectParam = BleConnectParam()
        }
        configure(otaCfg)
    }

    private fun handleStopOta() {
        isRunning = false
//        if (reconnectDeviceInfo.isNewReconnectWay) {
//            deviceAddrManager.updateHistoryOtaAddress(reconnectDeviceInfo.targetAddress, "")
//        }
//        reconnectDeviceInfo.reset()
        if (bluetoothOption.isUseAuthDevice) {
            bluetoothOption.isUseAuthDevice = false
        }
    }

    /*private class ReconnectDeviceInfo(
        *//**
         * 目标设备地址
         *//*
        var targetAddress: String? = null,
        *//**
         * 源设备BLE地址
         *//*
        var srcBleAddress: String? = null,
        *//**
         * 回连设备BLE地址
         *//*
        var reconnectBleAddress: String? = null,
        *//**
         * 是否使用新回连方式
         *//*
        var isNewReconnectWay: Boolean = false
    ) {

        fun reset() {
            targetAddress = null
            srcBleAddress = null
            reconnectBleAddress = null
            isNewReconnectWay = false
        }
    }*/
}