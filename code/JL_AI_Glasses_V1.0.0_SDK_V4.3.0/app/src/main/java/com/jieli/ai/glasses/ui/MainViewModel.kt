package com.jieli.ai.glasses.ui

import android.bluetooth.BluetoothDevice
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.Observer
import com.jieli.ai.glasses.data.model.device.DeviceConnection
import com.jieli.ai.glasses.tool.usb.UsbManager
import com.jieli.ai.glasses.ui.base.BluetoothViewModel
import com.jieli.bluetooth.constant.AttrAndFunCode
import com.jieli.bluetooth.interfaces.rcsp.callback.OnRcspEventListener
import com.jieli.bluetooth.utils.JL_Log

/**
 * MainViewModel
 *
 * @desc 主页面设备模式协调：
 *       1. OTG 插入导致设备切到 PC 从机模式时，下发「跳转相册页」的命令；
 *       2. 相册页进出时切换设备的 PC 从机 / 蓝牙模式。
 */
class MainViewModel : BluetoothViewModel() {

    companion object {
        /**
         * 主动切换模式后的抑制窗口。
         *
         * 设备模式变化经异步回调投递，主动切回蓝牙后若 OTG 仍在位，设备固件可能又切回 PC 从机模式，
         * 该回显会误触发自动跳转，把用户强行拽回相册页。窗口期内忽略 PC 从机模式的跳转请求。
         */
        private const val SUPPRESS_JUMP_WINDOW_MS = 3_000L

        /**
         * 等「切到 PC 从机模式」回显的超时
         *
         * 设备正常回显在 400ms 内（实测下发到回显 386ms），5s 已经足够宽松。
         */
        private const val PC_SLAVE_SWITCH_TIMEOUT_MS = 5_000L

        /**
         * 切换没有生效后的抑制窗口
         *
         * 设备对这条命令一律回「成功」，能不能切过去只能看有没有模式回显。超时仍无回显说明此刻
         * 切不过去（OTG 已拔 / 设备端 USB 异常），用户在相册页反复进出不该把同一条命令一遍遍发下去。
         */
        private const val PC_SLAVE_SWITCH_SUPPRESS_MS = 10_000L
    }

    /**
     * 跳转相册页的命令（true 表示需要跳转）
     */
    private val _gotoGalleryMLD = MutableLiveData<Boolean>()
    val gotoGalleryMLD: LiveData<Boolean> = _gotoGalleryMLD

    /**
     * 抑制自动跳转的截止时间戳（{@link SystemClock#elapsedRealtime()}）
     */
    private var suppressJumpUntil = 0L

    /**
     * 已下发「切 PC 从机」、正在等设备回显模式变化
     */
    private var pendingPcSlaveSwitch = false

    /**
     * 「切换没有生效」的抑制截止时间戳（{@link SystemClock#elapsedRealtime()}）
     */
    private var pcSlaveSwitchSuppressUntil = 0L

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * PC 从机在线状态的读取收敛到 [UsbManager]：它才是这套状态机的所有者
     */
    private val usbManager: UsbManager by lazy { UsbManager.getInstance(getContext()) }

    private val onRcspEventListener = object : OnRcspEventListener() {

        override fun onDeviceModeChange(device: BluetoothDevice?, mode: Int) {
            super.onDeviceModeChange(device, mode)
            if (!isUsingDevice(device)) return //只认当前使用中的设备，避免 TWS 对端设备串号
            if (mode != AttrAndFunCode.SYS_INFO_FUNCTION_PC_SLAVE.toInt()) return
            //模式回显到了，说明上一次「切 PC 从机」真的落地，闸门放回
            clearPcSlaveSwitchGate()
            JL_Log.i(tag, "onDeviceModeChange", "device enter PC slave mode, request goto gallery.")
            requestGotoGallery("onDeviceModeChange")
        }
    }

    /**
     * 连接成功（RCSP 初始化成功）后的监听
     *
     * 设备可能在 App 启动前就已处于 PC 从机模式（如 App 重启、设备重新回连），
     * 这种情况下不会再有 onDeviceModeChange 回调，需要主动查询一次当前模式。
     */
    private val connectionObserver = Observer<DeviceConnection> { connection ->
        if (!connection.isConnected()) return@Observer
        val device = connection.device ?: return@Observer
        if (!isUsingDevice(device)) return@Observer
        val workMode = getWorkMode(device)
        JL_Log.i(tag, "connectionObserver", "device : $device, workMode : $workMode")
        if (workMode != AttrAndFunCode.SYS_INFO_FUNCTION_PC_SLAVE.toInt()) return@Observer
        requestGotoGallery("connectionObserver")
    }

    /**
     * 「切 PC 从机」迟迟等不到模式回显
     *
     * 设备对切换命令一律回成功，却可能什么都没做（OTG 已拔 / 设备端 USB 异常），此时再发也没有
     * 意义：关掉闸门一段时间，别让用户反复进出相册页把同一条命令一遍遍发下去。
     */
    private val switchTimeoutRunnable = Runnable {
        if (!pendingPcSlaveSwitch) return@Runnable
        pendingPcSlaveSwitch = false
        pcSlaveSwitchSuppressUntil = SystemClock.elapsedRealtime() + PC_SLAVE_SWITCH_SUPPRESS_MS
        JL_Log.w(
            tag, "switchTimeoutRunnable",
            "no PC slave mode echo in ${PC_SLAVE_SWITCH_TIMEOUT_MS}ms," +
                    " suppress switch for ${PC_SLAVE_SWITCH_SUPPRESS_MS}ms."
        )
    }

    init {
        rcspController.registerOnRcspEventListener(onRcspEventListener)
        connectionMLD.observeForever(connectionObserver)
    }

    override fun onCleared() {
        connectionMLD.removeObserver(connectionObserver)
        rcspController.unregisterOnRcspEventListener(onRcspEventListener)
        mainHandler.removeCallbacks(switchTimeoutRunnable)
        super.onCleared()
    }

    /**
     * 消费一次跳转命令，避免 LiveData 粘性导致页面重建后重复跳转
     */
    fun onGotoGalleryConsumed() {
        _gotoGalleryMLD.value = false
    }

    /**
     * 请求跳转到相册页（统一出口）
     *
     * 主动切回蓝牙模式后的抑制窗口内忽略请求，避免被设备回显的 PC 从机模式再次拉回相册页。
     *
     * @param from 调用来源，仅用于日志定位
     */
    private fun requestGotoGallery(from: String) {
        if (SystemClock.elapsedRealtime() < suppressJumpUntil) {
            JL_Log.d(tag, from, "ignore PC slave jump by suppress window.")
            return
        }
        _gotoGalleryMLD.value = true
    }

    /**
     * 放回「切 PC 从机」的闸门
     *
     * 两种情形：设备已处于 PC 从机模式（切换真的落地），或命令根本没发出去（未连接等）。
     */
    private fun clearPcSlaveSwitchGate() {
        mainHandler.removeCallbacks(switchTimeoutRunnable)
        pendingPcSlaveSwitch = false
        pcSlaveSwitchSuppressUntil = 0L
    }

    /**
     * 进入相册页：设备端 USB 主机在位（OTG 插着）时，把设备切换到 PC 从机模式
     *
     * 在线状态**必须实时核实**，不能读设备信息里的缓存：设备在蓝牙模式下不回报离线（实测退出
     * PC 从机模式后仍上报 online=1），缓存会一直停在 true。曾经就是拿这个陈旧值当门禁，OTG 已拔
     * 时每进一次相册页就白发一条切换命令，而设备只会回成功、什么都不做。
     */
    fun onGalleryTabEntered() {
        val device = getUsingDevice() ?: return
        if (!isConnected(device)) return
        if (getWorkMode(device) == AttrAndFunCode.SYS_INFO_FUNCTION_PC_SLAVE.toInt()) {
            return //已处于 PC 从机模式，无需重复切换
        }
        usbManager.checkPcSlaveHostOnline { online ->
            if (!online) {
                JL_Log.i(tag, "onGalleryTabEntered", "USB host is offline, skip switch.")
                return@checkPcSlaveHostOnline
            }
            switchToPcSlave(device)
        }
    }

    /**
     * 离开相册页（切到其它底部 Tab）：切回蓝牙模式
     */
    fun onGalleryTabLeft() {
        val device = getUsingDevice() ?: return
        if (!isConnected(device)) return
        if (getWorkMode(device) == AttrAndFunCode.SYS_INFO_FUNCTION_BT.toInt()) {
            return //已处于蓝牙模式，无需重复切换
        }
        //仅在真正发起切换时才开抑制窗口，否则会白白掩盖此时可能发生的 OTG 插入跳转
        suppressJumpUntil = SystemClock.elapsedRealtime() + SUPPRESS_JUMP_WINDOW_MS
        JL_Log.i(tag, "onGalleryTabLeft", "switch device to BT mode.")
        switchDeviceMode(device, AttrAndFunCode.SYS_INFO_FUNCTION_BT.toInt())
    }

    /**
     * 切换到 PC 从机模式
     *
     * 带闸门：上一次下发还在等回显、或上一次切换被判定没生效（超时无回显）时都不再重复下发。
     * 设备对这条命令一律回 success，模式回显才是唯一的成功判据，所以闸门只能挂在回显上。
     */
    private fun switchToPcSlave(device: BluetoothDevice?) {
        if (pendingPcSlaveSwitch) {
            JL_Log.i(tag, "switchToPcSlave", "previous switch is still pending, ignore.")
            return
        }
        if (SystemClock.elapsedRealtime() < pcSlaveSwitchSuppressUntil) {
            JL_Log.i(tag, "switchToPcSlave", "switch is suppressed, ignore.")
            return
        }
        JL_Log.i(tag, "switchToPcSlave", "switch device to PC slave mode.")
        pendingPcSlaveSwitch = true
        mainHandler.postDelayed(switchTimeoutRunnable, PC_SLAVE_SWITCH_TIMEOUT_MS)
        switchDeviceMode(
            device,
            AttrAndFunCode.SYS_INFO_FUNCTION_PC_SLAVE.toInt(),
            BooleanResult(OP_SWITCH_DEVICE_MODE, failure = { _, error ->
                //命令没发出去（未连接等）：闸门立刻放回，不用白等一个超时
                JL_Log.e(tag, "switchToPcSlave", "fail to send switch command: $error")
                clearPcSlaveSwitchGate()
            })
        )
    }
}
