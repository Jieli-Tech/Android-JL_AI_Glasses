package com.jieli.ai.glasses.ui.widget.dialog.pair

import android.bluetooth.BluetoothDevice
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.jieli.ai.glasses.data.constant.Config
import com.jieli.ai.glasses.data.model.device.ScanDevice
import com.jieli.ai.glasses.data.model.result.StateResult
import com.jieli.ai.glasses.tool.bluetooth.BluetoothHelper
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.bluetooth.bean.BleScanMessage
import com.jieli.bluetooth.bean.base.BaseError
import com.jieli.bluetooth.bean.history.HistoryBluetoothDevice
import com.jieli.bluetooth.constant.BluetoothConstant
import com.jieli.bluetooth.constant.ErrorCode
import com.jieli.bluetooth.constant.JL_DeviceType
import com.jieli.bluetooth.constant.StateCode
import com.jieli.bluetooth.interfaces.IActionCallback
import com.jieli.bluetooth.interfaces.rcsp.callback.BTRcspEventCallback
import com.jieli.bluetooth.utils.BluetoothUtil
import com.jieli.bluetooth.utils.JL_Log

/**
 * PairDeviceViewModel
 *
 * @author zhongzhuocheng
 * email: zhongzhuocheng@zh-jieli.com
 * create: 2026/5/18
 * note: 配对设备逻辑实现
 */
class PairDeviceViewModel : BluetoothViewModel() {

    companion object {
        const val SCAN_TIMEOUT = 30000

        /**
         * 扫描超时看门狗的冗余时长(毫秒)
         *
         * App 侧完全依赖SDK的扫描超时广播来结束搜索，一旦该广播在状态未就绪的窗口期被丢弃，
         * 界面就会永远停在「搜索设备中」。留一段冗余后自行兜底。
         */
        private const val SCAN_TIMEOUT_WATCHDOG_DELAY = 1000

        /**
         * 配对超时看门狗的冗余时长(毫秒)
         *
         * 正常流程由连接状态回调结束配对。异常情况下(SDK 丢弃连接请求、连接回调丢失)不会再有
         * 任何回调，界面会永远停在「配对中」。以SDK的连接总超时为基准留一段冗余后自行兜底。
         */
        private const val PAIRING_TIMEOUT_WATCHDOG_DELAY = BluetoothConstant.CONNECT_TIMEOUT + 5000L

        /**
         * 空闲配对状态
         */
        const val PAIR_STATE_IDLE = 0

        /**
         * 搜索设备状态
         */
        const val PAIR_STATE_SCANNING = 1

        /**
         * 发现设备状态
         */
        const val PAIR_STATE_FOUND_DEVICE = 2

        /**
         * 配对准备状态
         */
        const val PAIR_STATE_PREPARE = 3

        /**
         * 配对设备状态
         */
        const val PAIR_STATE_PAIRING = 4

        /**
         * 配对结束状态
         */
        const val PAIR_STATE_STOP = 5

        /**
         * 打印配对状态
         */
        fun printPairState(state: Int): String {
            return when (state) {
                PAIR_STATE_IDLE -> "PAIR_STATE_IDLE(0)"
                PAIR_STATE_SCANNING -> "PAIR_STATE_SCANNING(1)"
                PAIR_STATE_FOUND_DEVICE -> "PAIR_STATE_FOUND_DEVICE(2)"
                PAIR_STATE_PREPARE -> "PAIR_STATE_PREPARE(3)"
                PAIR_STATE_PAIRING -> "PAIR_STATE_PAIRING(4)"
                PAIR_STATE_STOP -> "PAIR_STATE_STOP(5)"
                else -> "UNKNOWN_STATE($state)"
            }
        }
    }

    val scanDeviceList = mutableListOf<ScanDevice>()

    private val _pairStateMLD = MutableLiveData<StateResult<Any>>()

    val pairStateMLD: LiveData<StateResult<Any>> = _pairStateMLD

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * 本次发起连接的设备
     *
     * SDK 在蓝牙连接成功的那一刻就写入历史记录，而不是等配对流程走完，
     * 配对失败或取消时要靠它把这条多出来的历史清掉。
     */
    private var pairingDevice: BluetoothDevice? = null

    /**
     * 本次配对发起前设备是否已在连接历史中
     *
     * 发起前就有记录，说明上一次配对是成功的，这一次失败/取消不能把已有记录删掉。
     */
    private var pairingHistoryExisted = false

    /**
     * 扫描超时看门狗
     */
    private val scanTimeoutTask = Runnable {
        if (currentPairState().state != PAIR_STATE_SCANNING) return@Runnable
        JL_Log.w(tag, "scanTimeoutTask", "SDK scan timeout is missing, stop scan by watchdog.")
        rcspController.stopScan()
        onScanTimeout()
    }

    /**
     * 配对超时看门狗
     */
    private val pairingTimeoutTask = Runnable {
        if (!isPairing()) return@Runnable
        JL_Log.w(tag, "pairingTimeoutTask", "SDK connection callback is missing, stop pairing by watchdog.")
        onPairingTimeout()
    }

    private val btEventCallback = object : BTRcspEventCallback() {

        override fun onAdapterStatus(bEnabled: Boolean, bHasBle: Boolean) {
            if(!bEnabled){
                scanDeviceList.clear()
                cancelScanTimeout()
                changePairState(
                    StateResult(
                        OP_PAIR_DEVICE_FLOW,
                        PAIR_STATE_STOP,
                        ErrorCode.SUB_ERR_BLUETOOTH_NOT_ENABLE
                    )
                )
            }
        }

        override fun onDiscoveryStatus(bBle: Boolean, bStart: Boolean) {
            if (!isScanning()) return
            if (bStart) {
                scanDeviceList.clear()
                return
            }
            //扫描结束(超时或被停止)：还没搜到设备才需要报「未找到设备」，
            //已经展示出设备列表时保持原状态，让用户继续选择。
            if (currentPairState().state != PAIR_STATE_SCANNING) return
            onScanTimeout()
        }

        override fun onDiscovery(device: BluetoothDevice?, bleScanMessage: BleScanMessage?) {
            if (null == device || !isScanning() || null == bleScanMessage
                || bleScanMessage.rssi < -80 //过滤信号强度弱的设备
                || (!Config.UNFILTERED_DEVICE && bleScanMessage.deviceType != JL_DeviceType.JL_DEVICE_TYPE_AI_GLASSES) //过滤非智能眼镜的设备
            ) {
                return
            }
            val scanDevice = ScanDevice(device, bleScanMessage)
            scanDeviceList.add(scanDevice)
            changePairState(
                StateResult(
                    OP_PAIR_DEVICE_FLOW, PAIR_STATE_FOUND_DEVICE,
                    ErrorCode.ERR_NONE, data = scanDevice
                )
            )
            if (scanDeviceList.size == 1) {
                changePairState(
                    StateResult(
                        OP_PAIR_DEVICE_FLOW, PAIR_STATE_PREPARE,
                        ErrorCode.ERR_NONE, data = scanDeviceList
                    )
                )
            }
        }

    }

    init {
        rcspController.addBTRcspEventCallback(btEventCallback)
        _pairStateMLD.value = StateResult(OP_PAIR_DEVICE_FLOW, PAIR_STATE_IDLE)
        releaseConnectingDevice()
    }

    override fun destroy() {
        cancelScanTimeout()
        rcspController.removeBTRcspEventCallback(btEventCallback)
        stop()
        super.destroy()
    }

    fun currentPairState(): StateResult<Any> =
        _pairStateMLD.value ?: StateResult(OP_PAIR_DEVICE_FLOW, PAIR_STATE_IDLE)


    fun isWorking(): Boolean {
        val state = currentPairState()
        return state.state != PAIR_STATE_IDLE && state.state != PAIR_STATE_STOP
    }

    fun isScanning(): Boolean {
        val state = currentPairState()
        return state.state == PAIR_STATE_SCANNING || state.state == PAIR_STATE_FOUND_DEVICE || state.state == PAIR_STATE_PREPARE
    }

    fun isPairing(): Boolean {
        val state = currentPairState()
        return state.state == PAIR_STATE_PAIRING
    }

    fun execute(scanDevice: ScanDevice? = null) {
        val state = currentPairState()
        when (state.state) {
            PAIR_STATE_STOP,
            PAIR_STATE_IDLE -> {
                scanDeviceList.clear()
                changePairState(StateResult(OP_PAIR_DEVICE_FLOW, PAIR_STATE_SCANNING))
                val ret = rcspController.startBleScan(SCAN_TIMEOUT)
                if (ret) {
                    startScanTimeout()
                } else {
                    changePairState(
                        StateResult(
                            OP_PAIR_DEVICE_FLOW,
                            PAIR_STATE_STOP,
                            ErrorCode.SUB_ERR_OP_FAILED,
                            "Device search failed."
                        )
                    )
                }
            }

            PAIR_STATE_FOUND_DEVICE, PAIR_STATE_PREPARE -> {
                cancelScanTimeout()
                rcspController.stopScan()
                releaseConnectingDevice()
                state.data = scanDevice
                //先记下配对前的历史基线：连接成功时SDK会立刻写历史，失败/取消要据此回滚
                pairingDevice = scanDevice?.device
                pairingHistoryExisted =
                    null != scanDevice?.let { rcspController.findHistoryBluetoothDevice(it.device) }
                val ret: Boolean = if (null != scanDevice) {
                    BluetoothHelper.connectScanDevice(rcspController, scanDevice) {
                        if (it.data !is BluetoothDevice) return@connectScanDevice
                        val connection = it.state
                        val device = it.data as BluetoothDevice
                        val state = currentPairState()
                        if (state.state != PAIR_STATE_PAIRING && state.state != PAIR_STATE_PREPARE) return@connectScanDevice
                        if (state.data !is ScanDevice) return@connectScanDevice
                        val scanDevice = state.data as ScanDevice
                        if (BluetoothUtil.deviceEquals(device, scanDevice.connectingDevice)
                            && connection != StateCode.CONNECTION_CONNECTING
                        ) {
                            scanDevice.connectedDevice =
                                if (connection == StateCode.CONNECTION_OK) device else null
                            scanDevice.connectingDevice = null
                            changePairState(
                                StateResult(
                                    OP_PAIR_DEVICE_FLOW,
                                    PAIR_STATE_STOP,
                                    if (it.state == StateCode.CONNECTION_OK) ErrorCode.ERR_NONE else ErrorCode.SUB_ERR_BLE_CONNECT_FAILED,
                                    data = scanDevice
                                )
                            )
                        }
                    }
                } else {
                    false
                }

                changePairState(
                    StateResult(
                        OP_PAIR_DEVICE_FLOW,
                        if (ret) PAIR_STATE_PAIRING else PAIR_STATE_STOP,
                        if (ret) ErrorCode.ERR_NONE else ErrorCode.SUB_ERR_BLE_CONNECT_FAILED,
                        data = scanDevice
                    )
                )
                if (ret) startPairingTimeout()
            }
        }
    }

    fun stop() {
        if (!isWorking()) return
        val state = currentPairState()
        JL_Log.d(tag, "stop", "current state : ${printPairState(state.state)}")
        cancelScanTimeout()
        changePairState(
            StateResult(
                OP_PAIR_DEVICE_FLOW,
                PAIR_STATE_STOP,
                ErrorCode.SUB_ERR_OPERATION_CANCEL
            )
        )
        state.state.let { pairSate ->
            if (pairSate == PAIR_STATE_SCANNING || pairSate == PAIR_STATE_FOUND_DEVICE) {
                rcspController.stopScan()
            } else if (state.state == PAIR_STATE_PAIRING) {
                val data = state.data ?: return
                if (data is ScanDevice) {
                    data.connectingDevice?.let {
                        rcspController.disconnectDevice(it)
                    }
                }
            }
        }
    }

    /**
     * 释放正在连接中的设备
     *
     * SDK 同一时刻只允许一个设备处于连接中，连接中的设备会让本次配对请求被静默丢弃
     * (返回SUB_ERR_DEVICE_CONNECTING且不产生任何回调)，界面就会永远停在「配对中」。
     * 后台回连在「正在连接」阶段会摘掉自己的超时消息，此时 isReconnecting() 返回 false，
     * 所以不能只判断 isReconnecting，必须在发起连接前先抢占连接名额、再停回连。
     */
    private fun releaseConnectingDevice() {
        val btOperation = rcspController.btOperation
        btOperation.connectingDevice?.let {
            JL_Log.d(tag, "releaseConnectingDevice", "abort connecting device : ${printfDeviceMsg(it)}")
            btOperation.disconnectBtDevice(it)
        }
        btOperation.stopReconnect()
        //停止回连后 SDK 只会给发起方回调一个 ERR_NONE 的「取消」，不会产生断开事件；
        //这里补日志，便于现场把「界面卡在连接中」和本次抢占对上时间点
        JL_Log.d(tag, "releaseConnectingDevice", "stop reconnect for pairing.")
    }

    private fun startScanTimeout() {
        cancelScanTimeout()
        mainHandler.postDelayed(scanTimeoutTask, (SCAN_TIMEOUT + SCAN_TIMEOUT_WATCHDOG_DELAY).toLong())
    }

    private fun cancelScanTimeout() {
        mainHandler.removeCallbacks(scanTimeoutTask)
    }

    private fun onScanTimeout() {
        if (currentPairState().state != PAIR_STATE_SCANNING) return
        cancelScanTimeout()
        JL_Log.w(tag, "onScanTimeout", "scan timeout, no device found.")
        changePairState(
            StateResult(
                OP_PAIR_DEVICE_FLOW,
                PAIR_STATE_STOP,
                ErrorCode.SUB_ERR_NOT_FOUND_DATA
            )
        )
    }

    private fun startPairingTimeout() {
        cancelPairingTimeout()
        mainHandler.postDelayed(pairingTimeoutTask, PAIRING_TIMEOUT_WATCHDOG_DELAY)
    }

    private fun cancelPairingTimeout() {
        mainHandler.removeCallbacks(pairingTimeoutTask)
    }

    private fun onPairingTimeout() {
        if (!isPairing()) return
        val state = currentPairState()
        val data = state.data
        if (data is ScanDevice) {
            data.connectingDevice?.let { rcspController.disconnectDevice(it) }
        }
        changePairState(
            StateResult(
                OP_PAIR_DEVICE_FLOW,
                PAIR_STATE_STOP,
                ErrorCode.SUB_ERR_CONNECT_TIMEOUT,
                data = data
            )
        )
    }

    /**
     * 清理配对失败/取消后残留的连接历史
     *
     * SDK 在蓝牙连接成功(CONNECTION_OK)的那一刻就写入历史记录，此时配对流程还没走完；
     * 用户取消或连接失败后这条记录会留在主页设备列表里，看起来像是配对成功了。
     * 只删本次配对新增的记录：配对前已存在的记录属于上一次成功配对，不能动。
     */
    private fun clearUnpairedHistory() {
        val device = pairingDevice ?: return
        pairingDevice = null
        if (pairingHistoryExisted) return
        val history = rcspController.findHistoryBluetoothDevice(device) ?: return
        JL_Log.d(tag, "clearUnpairedHistory", "remove history : $history")
        rcspController.removeHistoryBtDevice(history, object :
            IActionCallback<HistoryBluetoothDevice> {
            override fun onSuccess(message: HistoryBluetoothDevice?) {
                JL_Log.d(tag, "clearUnpairedHistory", "remove success : $message")
            }

            override fun onError(error: BaseError?) {
                JL_Log.w(tag, "clearUnpairedHistory", "remove failed, error : $error")
            }
        })
    }

    private fun changePairState(state: StateResult<Any>) {
        val currentState = currentPairState()
        JL_Log.d(
            tag,
            "changePairState",
            "current state : ${printPairState(currentState.state)}, new state : ${
                printPairState(state.state)
            },\n" +
                    "state : $state"
        )
        if (currentState.state == state.state && state.state != PAIR_STATE_FOUND_DEVICE) return
        if (state.state == PAIR_STATE_STOP) {
            if (state.isSuccess()) {
                pairingDevice = null //配对成功，历史记录保留
            } else {
                clearUnpairedHistory()
            }
        }
        if (state.state != PAIR_STATE_PAIRING) cancelPairingTimeout()
        _pairStateMLD.value = state
    }


}