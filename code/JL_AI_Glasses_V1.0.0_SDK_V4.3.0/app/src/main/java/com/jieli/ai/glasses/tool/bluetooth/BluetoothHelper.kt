package com.jieli.ai.glasses.tool.bluetooth

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import androidx.core.util.Consumer
import com.jieli.ai.glasses.GlassesApplication
import com.jieli.ai.glasses.data.model.device.ScanDevice
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.util.DeviceUtil
import com.jieli.ai.glasses.util.HarmonyUtils
import com.jieli.bluetooth.annotation.ConnectWay
import com.jieli.bluetooth.bean.BleScanMessage
import com.jieli.bluetooth.constant.BluetoothConstant
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.constant.JL_DeviceType
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.impl.rcsp.RCSPController
import com.jieli.bluetooth.interfaces.bluetooth.BluetoothCallbackImpl
import com.jieli.bluetooth.interfaces.rcsp.callback.BTRcspEventCallback
import com.jieli.bluetooth.tool.DeviceAddrManager
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.JL_Log

/**
 * BluetoothHelper
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/18
 * note: 蓝牙辅助类
 */
object BluetoothHelper {

    private const val TAG = "BluetoothHelper"

    const val OP_CONNECT_CLASSIC_DEVICE = 0x1001

    const val OP_CONNECT_COMMUNICATION_PROTOCOL = 0x1002

    private var connectDeviceParam: ScanDevice? = null

    /**
     * 连接设备
     *
     * @param rcspController RCSP控制器
     * @param scanDevice 扫描到的设备
     * @param callback 状态回调
     * @return 操作结果
     */
    fun connectScanDevice(
        rcspController: RCSPController,
        scanDevice: ScanDevice,
        callback: Consumer<StateResult<BluetoothDevice>>? = null
    ): Boolean {
        val device = scanDevice.device
        val bleScanMessage = scanDevice.bleScanMessage
        var way = -1
        val context: Context = getContext()
        var targetDevice = device
        val isHarmonyOSNext: Boolean = HarmonyUtils.isHarmonyOSNext //是否纯血鸿蒙系统，可能不准确
        val isHarmonyOS: Boolean = HarmonyUtils.isHarmonyOs //是否鸿蒙系统
        val isAndroid9System = Build.VERSION.SDK_INT <= Build.VERSION_CODES.P //是否Android 9以下系统
        JL_Log.d(
            TAG, "connectScanDevice",
            "device : ${printBluetoothDevice(targetDevice)}, isHarmonyOSNext : $isHarmonyOSNext," +
                    " isAndroid9System : $isAndroid9System, isHarmonyOS : $isHarmonyOS\n $bleScanMessage"
        )
        bleScanMessage?.let {
            val devType = it.deviceType
            val isMandatoryUseBLE =
                devType == JL_DeviceType.JL_DEVICE_TYPE_CHARGING_BIN || rcspController.bluetoothOption.isMandatoryUseBLE
            if (isMandatoryUseBLE) {
                way = BluetoothConstant.PROTOCOL_TYPE_BLE
            } else {
                way = it.connectWay
                val isSupportBrEdr =
                    it.edrStatus != StateCode.TWS_HEADSET_STATUS_NOT_SUPPORTED_BR_EDR
                if (isSupportBrEdr) {
                    if (devType == JL_DeviceType.JL_DEVICE_TYPE_TWS_HEADSET_V1) { //TWS耳机
                        if (connectClassicDeviceByTws(rcspController, scanDevice, callback)) {
                            return true
                        }
                    } else if (devType == JL_DeviceType.JL_DEVICE_TYPE_SOUND_CARD) { //声卡设备，强制连接BLE
                        way = BluetoothConstant.PROTOCOL_TYPE_BLE
                    }
                }
            }
            if (it.isSupportLeAudio && it.isReuseLeAudioAddress && it.isLeAudioConnected) {
                way = BluetoothConstant.PROTOCOL_TYPE_BLE
                val leAudioDevice = BluetoothUtil.getRemoteDevice(it.edrAddr)
                if (null != leAudioDevice) {
                    targetDevice = leAudioDevice
                }
            }

            if (way == BluetoothConstant.PROTOCOL_TYPE_GATT_OVER_BR_EDR && (isHarmonyOSNext || isAndroid9System)) {
                //目前纯血鸿蒙暂不支持Gatt Over BR/EDR, 所以改成SPP方式连接
                //客户反馈国产安卓系统Android 9.0以下GATT Over EDR连接失败
                way = BluetoothConstant.PROTOCOL_TYPE_SPP
            }

            if (way == BluetoothConstant.PROTOCOL_TYPE_SPP || way == BluetoothConstant.PROTOCOL_TYPE_GATT_OVER_BR_EDR) {
                val classicDevice = BluetoothUtil.getRemoteDevice(it.edrAddr)
                JL_Log.d(
                    TAG,
                    "connectScanDevice",
                    "classicDevice : ${printBluetoothDevice(classicDevice)}"
                )
                if (null == classicDevice) {
                    way = BluetoothConstant.PROTOCOL_TYPE_BLE
                } else {
                    targetDevice = classicDevice
                }
            }
            JL_Log.d(
                TAG,
                "connectScanDevice",
                "targetDevice : ${printBluetoothDevice(targetDevice)}, way : ${
                    BluetoothConstant.printProtocolType(way)
                }"
            )
        } ?: {
            if (DeviceUtil.isClassicBluetoothConnected(context, targetDevice)) { //系统已连接
                //具有私有AE00协议，判断连接Gatt Over BR/EDR
                if (BluetoothUtil.deviceHasProfile(
                        context,
                        targetDevice,
                        BluetoothConstant.UUID_JIE_LI_SPP
                    )
                    && !isHarmonyOSNext //目前纯血鸿蒙暂不支持Gatt Over BR/EDR, 所以改成SPP方式连接
                    && !isAndroid9System //客户反馈国产安卓系统Android 9.0以下GATT Over EDR连接失败
                ) {
                    way = BluetoothConstant.PROTOCOL_TYPE_GATT_OVER_BR_EDR
                } else if (BluetoothUtil.deviceHasProfile(
                        context,
                        targetDevice,
                        BluetoothConstant.UUID_SPP
                    )
                ) {
                    //具有标准SPP通道，优先连接SPP
                    way = BluetoothConstant.PROTOCOL_TYPE_SPP
                }
            }
        }

        if (rcspController.isDeviceConnected(targetDevice)) { //设备已连接
            callback?.accept(
                StateResult(
                    OP_CONNECT_COMMUNICATION_PROTOCOL,
                    StateCode.CONNECTION_OK,
                    ErrorCode.ERR_NONE,
                    data = targetDevice
                )
            )
            return true
        }
        scanDevice.apply {
            connectWay = way
            connectingDevice = targetDevice
        }
        return tryToConnectDevice(rcspController, scanDevice, callback)
    }

    /**
     * 连接设备
     *
     * @param rcspController RCSP控制器
     * @param device 设备
     * @param connectWay 连接方式
     * @param callback 回调
     */
    fun connectDevice(
        rcspController: RCSPController,
        device: BluetoothDevice,
        @ConnectWay connectWay: Int = BluetoothConstant.PROTOCOL_TYPE_BLE,
        callback: Consumer<StateResult<BluetoothDevice>>? = null
    ): Boolean {
        return connectScanDevice(rcspController, ScanDevice(device, null).apply {
            this.connectWay = connectWay
        }, callback)
    }

    fun printBluetoothDevice(device: BluetoothDevice?): String {
        return BluetoothUtil.printBtDeviceInfo(GlassesApplication.application, device)
    }

    private fun getContext(): Context {
        return GlassesApplication.application
    }

    private fun connectClassicDeviceByTws(
        rcspController: RCSPController,
        scanDevice: ScanDevice,
        callback: Consumer<StateResult<BluetoothDevice>>? = null
    ): Boolean {
        val context = getContext()
        scanDevice.bleScanMessage?.let {
            //复用 LE Audio 地址
            if (it.isSupportLeAudio && it.isReuseLeAudioAddress && it.isLeAudioConnected) {
                return false
            }
            val action = it.action
            if (action != StateCode.TWS_HEADSET_STATUS_DISCONNECTED && action != StateCode.TWS_HEADSET_STATUS_DIMISS) {
                return false
            }
            val btOperation = rcspController.btOperation ?: return false
            val edrDevice = BluetoothUtil.getRemoteDevice(it.edrAddr)
            val isClassicBluetoothConnected =
                DeviceUtil.isClassicBluetoothConnected(context, edrDevice)
            if (isClassicBluetoothConnected) return false
            if (connectDeviceParam != null) { //正在连接
                JL_Log.i(
                    TAG,
                    "connectClassicDeviceByTws",
                    "(Connect BR/EDR) Device is connecting. $connectDeviceParam"
                )
//                return false
            }
            val bluetoothCallback: BluetoothCallbackImpl =
                object : BluetoothCallbackImpl() {
                    override fun onBrEdrConnection(
                        device: BluetoothDevice?,
                        status: Int
                    ) {
                        connectDeviceParam?.let { param ->
                            //是否正在连接的设备
                            if (!BluetoothUtil.deviceEquals(device, param.connectingDevice)) return
                            JL_Log.d(
                                TAG,
                                "connectClassicDeviceByTws",
                                "(onBrEdrConnection) ---> device : ${printBluetoothDevice(device)}," +
                                        " status : ${BluetoothUtil.printBtConnection(status)}"
                            )
                            if (status == BluetoothProfile.STATE_CONNECTING) return
                            val isConnected = status == BluetoothProfile.STATE_CONNECTED
                            connectDeviceParam = null
                            btOperation.unregisterBluetoothCallback(this)
                            var ret = false
                            if (isConnected) {
                                scanDevice.bleScanMessage.setAction(StateCode.TWS_HEADSET_STATUS_CONNECTED)
                                ret = connectScanDevice(rcspController, scanDevice, callback)
                            }
                            if (!ret) {
                                callback?.accept(
                                    StateResult(
                                        OP_CONNECT_CLASSIC_DEVICE,
                                        StateCode.CONNECTION_DISCONNECT,
                                        ErrorCode.SUB_ERR_A2DP_CONNECT_FAILED,
                                        data = device
                                    )
                                )
                            }
                        }
                    }
                }
            btOperation.registerBluetoothCallback(bluetoothCallback)
            connectDeviceParam = scanDevice.apply {
                connectingDevice = edrDevice
                connectWay = BluetoothConstant.PROTOCOL_TYPE_CLASSIC
            }
            callback?.accept(
                StateResult(
                    OP_CONNECT_CLASSIC_DEVICE,
                    StateCode.CONNECTION_CONNECTING,
                    ErrorCode.ERR_NONE, data = edrDevice
                )
            )
            if (btOperation.startConnectByBreProfiles(edrDevice) != ErrorCode.ERR_NONE) {
                connectDeviceParam = null
                btOperation.unregisterBluetoothCallback(
                    bluetoothCallback
                )
                //连接经典蓝牙失败
                callback?.accept(
                    StateResult(
                        OP_CONNECT_CLASSIC_DEVICE,
                        StateCode.CONNECTION_DISCONNECT,
                        ErrorCode.SUB_ERR_A2DP_CONNECT_FAILED,
                        data = edrDevice
                    )
                )
            }
            return true
        }
        return false
    }

    private fun tryToConnectDevice(
        rcspController: RCSPController,
        scanDevice: ScanDevice,
        callback: Consumer<StateResult<BluetoothDevice>>? = null
    ): Boolean {
        connectDeviceParam?.let { //正在连接
            JL_Log.i(TAG, "tryToConnectDevice", "Device is connecting. $it")
        }
        val btRcspEventCallback: BTRcspEventCallback = object : BTRcspEventCallback() {
            override fun onConnection(device: BluetoothDevice?, status: Int) {
                if (null == device || status == StateCode.CONNECTION_CONNECTING) return
                connectDeviceParam?.let {
                    if (!BluetoothUtil.deviceEquals(device, it.connectingDevice)) return
                    val bleScanMessage = scanDevice.bleScanMessage
                    var isChangeWay = false
                    if (status == StateCode.CONNECTION_OK) {
                        callback?.accept(
                            StateResult(
                                OP_CONNECT_COMMUNICATION_PROTOCOL,
                                StateCode.CONNECTION_OK,
                                ErrorCode.ERR_NONE,
                                data = device
                            )
                        )
                        bleScanMessage?.let { advMessage -> //更新广播包信息
                            DeviceAddrManager.getInstance().updateHistoryBtDeviceInfo(
                                device, advMessage.version, advMessage.deviceType
                            )
                        }
                    } else if (status == StateCode.CONNECTION_DISCONNECT || status == StateCode.CONNECTION_FAILED) {
                        callback?.accept(
                            StateResult(
                                OP_CONNECT_COMMUNICATION_PROTOCOL,
                                StateCode.CONNECTION_DISCONNECT,
                                if (status == StateCode.CONNECTION_FAILED) ErrorCode.SUB_ERR_BLE_CONNECT_FAILED else ErrorCode.ERR_NONE,
                                data = device
                            )
                        )
                        //连接失败 而且是 Gatt Over BR/EDR方式，就切换到 SPP方式连接
                        if (it.connectWay == BluetoothConstant.PROTOCOL_TYPE_GATT_OVER_BR_EDR) {
                            bleScanMessage?.connectWay = BluetoothConstant.PROTOCOL_TYPE_SPP
                            isChangeWay = true
                        }
                    }
                    rcspController.removeBTRcspEventCallback(this)
                    connectDeviceParam = null
                    if (isChangeWay) {
                        connectScanDevice(
                            rcspController,
                            scanDevice,
                            callback
                        )
                    }
                }
            }
        }
        rcspController.addBTRcspEventCallback(btRcspEventCallback)
        val way = scanDevice.connectWay
        scanDevice.connectingDevice?.let { device ->
            connectDeviceParam = scanDevice
            callback?.accept(
                StateResult(
                    OP_CONNECT_COMMUNICATION_PROTOCOL,
                    StateCode.CONNECTION_CONNECTING,
                    ErrorCode.ERR_NONE,
                    data = device
                )
            )
            val ret = if (way == -1) {
                rcspController.connectDevice(device)
            } else {
                rcspController.connectDevice(device, way)
            }
            if (ret != ErrorCode.ERR_NONE) {
                //SUB_ERR_DEVICE_CONNECTING 不能当成功：SDK 同一时刻只允许一个设备处于连接中，
                //此时本次连接根本不会发起，也不会有任何连接回调，上层会永远等不到结果。
                JL_Log.w(
                    TAG,
                    "tryToConnectDevice",
                    "connect failed. device : ${BluetoothUtil.printBtDeviceInfo(device)}, " +
                            "ret : $ret, ${ErrorCode.code2Msg(ret)}"
                )
                btRcspEventCallback.onConnection(device, StateCode.CONNECTION_FAILED)
                return false
            }
            return true
        }
        return false
    }
}